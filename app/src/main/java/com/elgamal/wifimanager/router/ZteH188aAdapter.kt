package com.elgamal.wifimanager.router

import com.elgamal.wifimanager.core.Hashing
import com.elgamal.wifimanager.core.Mac
import com.elgamal.wifimanager.core.Xml
import com.elgamal.wifimanager.core.ZteLogin
import com.elgamal.wifimanager.core.ZteSign
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * ZTE ZXHN H188A (Telecom Egypt / WE) and close relatives (H188A, H288A, F6600 family).
 *
 * Built from public descriptions of the ZTE web UI. ZTE changes the page names between firmware
 * versions, so every step is logged and every failure says why. Nothing here bypasses the login:
 * only the password the user types (from the sticker under the router) is used.
 *
 * Writes (SSID, password, guest, block) default to the "page assistant", which fills the router's own
 * page inside the app so the user sees exactly what changes. The native write below is experimental.
 */
private val MAC_KEYS = listOf("MACAddress", "MacAddr", "MACAddr", "MAC", "Mac")
/** Where a MAC filter rule keeps the device address: older pages use MACAddress, newer ("v3") ones SrcMacAddr. */
private val RULE_MAC_KEYS = listOf("MACAddress", "SrcMacAddr", "SrcMACAddress", "MacAddr", "MACAddr")
private fun ruleMac(e: Map<String, String>): String? = RULE_MAC_KEYS.firstNotNullOfOrNull { e[it]?.takeIf { v -> v.isNotBlank() } }
private fun ruleMacKey(e: Map<String, String>): String? = RULE_MAC_KEYS.firstOrNull { e.containsKey(it) }

/** Kinds of settings pages the optimizer reads. */
private val TUNE_WANTED = Regex("(?i)wlan|wifi|wps|bandsteer|upnp|remote|wanmgr|acl|svcctrl|dns|dhcp|lan_|firewall|security|channel")

/** The provider's own remote management (TR-069 / CWMP / ACS) is never read for changes or written. */
private val NEVER_TOUCH = Regex("(?i)tr069|tr-069|cwmp|acs")

/** Pages «كل إعدادات الراوتر» never lists: restart, reset, firmware upgrade and backup files. */
private val NEVER_SHOW = Regex("(?i)restart|restore|reboot|factory|upgrade|firmware|backup|cfgfile|reset")

/** View page names used by this family of ZTE routers; the app opens each and reads which data pages it uses. */
private val KNOWN_VIEWS = listOf(
    "homePage", "localNetStatus", "statusMgr", "accountMgr", "wlanBasic", "wlanAdvanced", "wlanSecurity", "wlanSsid",
    "wlanSSID", "wlanChannel", "wlanWPS", "wlanWps", "wps", "wlanBandSteering", "bandSteering", "wlanMacFilter",
    "wlanAccessControl", "wlanAcl", "wlanACL", "macAcl", "MACFilter", "macFilterConf", "firewallMacFilter", "filterMac", "macFilter", "accessControl", "parentCtrl", "parentalCtrl", "firewall", "filterCriteria",
    "upnp", "dns", "dnsMgr", "lanMgr", "lanMgrIpv4", "lanIpv4", "dhcpServer", "lanConfig", "remoteMgr", "serviceCtrl",
    "portForward", "dmz", "ddns", "alg", "wanStatus", "internetStatus", "ethWanStatus", "dslWanStatus", "wlanGuest",
    "wlanSchedule", "timeMgr", "sysMgr", "devMgr", "loginTimeoutMgr", "networkDiag"
)

/** One router page at a time for the whole app (screens, polling and background checks share the session). */
private val PAGE_LOCK = Mutex()

class ZteH188aAdapter(address: String, private val experimentalWrites: Boolean) : RouterAdapter {
    override val kind = RouterKind.ZTE_H188A
    override val log = AttemptLog()
    val http = RouterHttp(address, log)
    private var sessionToken: String? = null
    /** The router's public key for the Check header (newer firmware refuses unsigned changes with HTTP 400). */
    @Volatile private var signKey: String? = null
    @Volatile private var signKeyLooked = false
    /** How the last change was signed, shown with a refusal: the router's own key, ZTE's usual key, or not at all. */
    @Volatile private var lastSign = ""
    @Volatile private var pageTry = ""
    private var mode: Mode = Mode.UNKNOWN
    override var loggedIn = false
    /** Goes up on sign-out; a sign-in check that started before it can't mark us signed in afterwards. */
    @Volatile private var epoch = 0
        private set

    enum class Mode { UNKNOWN, LUA, GCH, BROWSER }

    override val capabilities: Set<Capability>
        get() = buildSet {
            add(Capability.DEVICES); add(Capability.WIFI_READ); add(Capability.WAN_INFO); add(Capability.FIRMWARE_INFO)
            add(Capability.PAGE_ASSISTANT); add(Capability.REBOOT); add(Capability.FACTORY_RESET)
            // blocking a device is one entry in the router's MAC filter list and is undone by deleting it;
            // offered unless the router turned out to have no MAC filter page this account can use
            if (blockSupportState != false) { add(Capability.BLOCK); add(Capability.PAUSE) }
            if (experimentalWrites) { add(Capability.WIFI_WRITE); add(Capability.CHANNEL_WRITE); add(Capability.GUEST) }
            // Per-device speed priority and per-device usage are not offered by the H188A firmware as far as public sources show.
        }

    /**
     * Set by the user's "try another way" tap: the next login uses the other request order, the plain-password
     * form on old pages, and trims stray spaces. Every variant is still one router login per button press.
     */
    var alternate = false

    // the headers that worked up to 1.1.33 (the Accept header added in 1.1.34 came back with HTTP 400 on changes)
    private val ajax get() = mapOf("X-Requested-With" to "XMLHttpRequest", "Origin" to http.base.trimEnd('/'))

    override suspend fun login(username: String, password: String) {
        val started = epoch
        log.clear()
        val pass = if (alternate) password.trim() else password
        log.add("router address", true, http.base)
        log.add("username", true, username)
        if (pass != password) log.add("password had spaces at the ends; trimmed", true)
        if (password.isNotEmpty() && password != password.trim() && !alternate) log.add("password has spaces at the start or end", false)
        val first = http.get("/")
        log.add("open login page", first.ok, "HTTP ${first.code}")
        if (!first.ok && first.code != 401) throw RouterException(FailReason.HTTP_ERROR, "HTTP ${first.code}")

        // Do what the router's own login page does: old ".gch" pages carry Frm_Logintoken, newer Lua pages call loginData.
        val gchPage = first.body.contains("Frm_Logintoken")
        val strategies = if (gchPage) listOf(::loginGch, ::loginLua) else listOf(::loginLua, ::loginGch)
        log.add("login page type", true, if (gchPage) "gch" else "lua")

        val errors = ArrayList<RouterException>()
        for (strategy in strategies) {
            try {
                strategy(username, pass, first.body)
                if (started != epoch) throw RouterException(FailReason.CANCELLED)
                loggedIn = true; resetDiscovery()
                log.add("logged in", true, mode.name)
                return
            } catch (e: RouterException) {
                if (e.reason in setOf(FailReason.WRONG_PASSWORD, FailReason.LOCKED, FailReason.OTHER_USER, FailReason.UNREACHABLE,
                        FailReason.LOGIN_NOT_CONFIRMED, FailReason.TLS_ERROR, FailReason.CANCELLED)) throw e
                errors.add(e)
            }
        }
        throw RouterException(FailReason.UNKNOWN_FIRMWARE, errors.joinToString(" / ") { it.detail ?: it.reason.name })
    }

    /** Newer ZTE "Lua" web UI: the password is hashed with SHA-256 together with a one-time login token. */
    private suspend fun loginLua(user: String, pass: String, firstPage: String) {
        suspend fun readEntry(): ZteLogin.Entry {
            val entry = http.get("/?_type=loginData&_tag=login_entry", ajax)
            log.add("lua: login_entry", entry.ok, "HTTP ${entry.code} ${entry.body.take(120)}")
            val e = if (entry.ok) ZteLogin.parseEntry(entry.body) else null
            if (e == null) throw RouterException(FailReason.UNKNOWN_FIRMWARE, "no login_entry")
            e.lockSeconds?.let { if (it > 0) throw RouterException(FailReason.LOCKED, null, it) }
            if (e.encrypted) log.add("lua: page uses an encrypted login", false, "not supported yet")
            return e
        }
        suspend fun readToken(): String {
            val tokRes = http.get("/?_type=loginData&_tag=login_token&_=${System.currentTimeMillis()}", ajax)
            val token = Xml.firstTag(tokRes.body, "ajax_response_xml_root")?.trim()?.ifBlank { null }
                ?: tokRes.body.trim().takeIf { it.length in 4..64 && !it.contains("<") }
            log.add("lua: login_token", token != null, "HTTP ${tokRes.code}")
            return token ?: throw RouterException(FailReason.UNKNOWN_FIRMWARE, "no login_token")
        }
        // The router's page reads login_entry when it opens and the token when Login is pressed; "another way" swaps them.
        val entry: ZteLogin.Entry
        val token: String
        if (!alternate) { entry = readEntry(); token = readToken() } else { token = readToken(); entry = readEntry() }
        if (entry.encrypted) throw RouterException(FailReason.UNKNOWN_FIRMWARE, "encrypted login")

        val form = linkedMapOf(
            "Username" to user,
            "Password" to Hashing.sha256Hex(pass + token),
            "action" to "login",
            "_sessionTOKEN" to (entry.sessToken ?: "")
        )
        val res = http.postForm("/?_type=loginData&_tag=login_entry", form, ajax)
        log.add("lua: send login", res.ok, "HTTP ${res.code} ${res.body.take(160)}")
        if (!res.ok) throw RouterException(FailReason.HTTP_ERROR, "HTTP ${res.code}")
        val reply = ZteLogin.parseReply(res.body)
        log.add("lua: router reply", reply is ZteLogin.Reply.Ok, reply.javaClass.simpleName)
        when (reply) {
            is ZteLogin.Reply.OtherUser -> throw RouterException(FailReason.OTHER_USER)
            is ZteLogin.Reply.Locked -> throw RouterException(FailReason.LOCKED, null, reply.seconds)
            is ZteLogin.Reply.Wrong -> throw RouterException(FailReason.WRONG_PASSWORD, reply.message)
            is ZteLogin.Reply.Ok -> sessionToken = reply.sessToken ?: entry.sessToken
            ZteLogin.Reply.Unknown -> {}
        }
        mode = Mode.LUA
        // Like the browser: load the main page after login, then make sure a settings page really opens.
        http.get("/").body.let { b -> ZteSign.findKey(b)?.let { signKey = it } }
        if (!confirmLua()) {
            if (reply is ZteLogin.Reply.Ok) throw RouterException(FailReason.LOGIN_NOT_CONFIRMED, "router accepted the login but pages did not open")
            throw RouterException(FailReason.UNKNOWN_FIRMWARE, "unknown login reply")
        }
    }

    private suspend fun confirmLua(): Boolean {
        val (view, data) = PAGE_LOCK.withLock {
            val v = http.get("/?_type=menuView&_tag=statusMgr&Menu3Location=0", ajax)
            ZteLogin.sessionToken(v.body)?.let { sessionToken = it }
            val d = http.get("/?_type=menuData&_tag=devmgr_statusmgr_lua.lua&_=${System.currentTimeMillis()}", ajax)
            ZteLogin.sessionToken(d.body)?.let { sessionToken = it }
            v to d
        }
        val ok = ZteLogin.isDataReply(data.body) ||
            (ZteLogin.isSignedInPage(view.code, view.body) && !ZteLogin.sessionTimedOut(data.body) && !ZteLogin.looksLikeLoginPage(data.body))
        log.add("lua: check session", ok, "view HTTP ${view.code}, data HTTP ${data.code}${Xml.zteError(data.body)?.let { " $it" } ?: ""}")
        return ok
    }

    /** Older ".gch" web UI: hidden Frm_Logintoken fields, random number + SHA-256 (or the plain password). */
    private suspend fun loginGch(user: String, pass: String, firstPage: String) {
        fun tokens(page: String): Pair<String?, String> {
            val lt = Regex("Frm_Logintoken\"\\)\\.value\\s*=\\s*\"([^\"]*)\"").find(page)?.groupValues?.get(1)
                ?: Regex("name=\"Frm_Logintoken\"[^>]*value=\"([^\"]*)\"").find(page)?.groupValues?.get(1)
                ?: Regex("id=\"Frm_Logintoken\"[^>]*value=\"([^\"]*)\"").find(page)?.groupValues?.get(1)
            val ct = Regex("Frm_Loginchecktoken\"\\)\\.value\\s*=\\s*\"([^\"]*)\"").find(page)?.groupValues?.get(1)
                ?: Regex("name=\"Frm_Loginchecktoken\"[^>]*value=\"([^\"]*)\"").find(page)?.groupValues?.get(1) ?: ""
            return lt to ct
        }
        val page = if (firstPage.contains("Frm_Logintoken")) firstPage else http.get("/").body
        val (logintoken, check) = tokens(page)
        log.add("gch: login form", logintoken != null)
        if (logintoken == null) throw RouterException(FailReason.UNKNOWN_FIRMWARE, "no Frm_Logintoken")
        // The page's own script decides between the hashed and the plain password.
        val pageHashes = page.contains("sha256", true) || page.contains("UserRandomNum")
        val hashed = if (alternate) !pageHashes else pageHashes
        val rand = Hashing.randomDigits(8)
        val form = linkedMapOf("frashnum" to "", "action" to "login", "Username" to user,
            "Password" to if (hashed) Hashing.sha256Hex(pass + rand) else pass,
            "Frm_Logintoken" to logintoken, "UserRandomNum" to rand, "Frm_Loginchecktoken" to check)
        val res = http.postForm("/", form)
        log.add(if (hashed) "gch: send login (hashed)" else "gch: send login (plain)", res.ok, "HTTP ${res.code}")
        if (res.body.contains("Frm_Logintoken")) {
            if (res.body.contains("lock", true)) throw RouterException(FailReason.LOCKED)
            throw RouterException(FailReason.WRONG_PASSWORD)
        }
        val tpl = http.get("/template.gch")
        val ok = tpl.ok && !tpl.body.contains("Frm_Logintoken") && !ZteLogin.looksLikeLoginPage(tpl.body)
        log.add("gch: check session", ok, "HTTP ${tpl.code}")
        if (!ok) throw RouterException(FailReason.LOGIN_NOT_CONFIRMED, "gch pages did not open")
        sessionToken = Regex("session_token\\s*=\\s*\"([^\"]+)\"").find(tpl.body)?.groupValues?.get(1)
        mode = Mode.GCH
    }

    /** The user signed in on the real router page inside the app; borrow that session. */
    suspend fun useBrowserSession(): Boolean {
        val started = epoch
        log.clear()
        if (!http.importWebViewCookies()) return false
        http.get("/").body.let { b -> ZteSign.findKey(b)?.let { signKey = it } }
        var ok = confirmLua()
        if (!ok) {
            val tpl = http.get("/template.gch")
            ok = tpl.ok && !tpl.body.contains("Frm_Logintoken") && !ZteLogin.looksLikeLoginPage(tpl.body) && tpl.body.isNotBlank()
            log.add("browser session check (gch)", ok, "HTTP ${tpl.code}")
        }
        log.add("browser session", ok)
        if (ok && started != epoch) { log.add("signed out meanwhile", false); return false }
        if (ok) { loggedIn = true; mode = Mode.BROWSER; resetDiscovery() }
        return ok
    }

    private suspend fun menuData(view0: String, tag: String, retry: Boolean = true): String {
        // Use the view page this router's own UI opens before this data page, when the app has seen it.
        val view = PageMap.viewFor(tag) ?: view0
        // The router remembers only the last view page opened, so a view and its data page must go out together,
        // with no other screen of the app opening another view in between (that is what gave SessionTimeout).
        val r = PAGE_LOCK.withLock {
            http.get("/?_type=menuView&_tag=$view&Menu3Location=0", ajax).let { v -> ZteLogin.sessionToken(v.body)?.let { sessionToken = it } }
            http.get("/?_type=menuData&_tag=$tag&_=${System.currentTimeMillis()}", ajax)
        }
        val err = Xml.zteError(r.body)
        log.add("read $tag", r.ok && err == null, "HTTP ${r.code}${err?.let { " $it" } ?: ""}")
        if (err != null && err.contains("SessionTimeout", true)) {
            // One SessionTimeout is often just another request getting in between: read the page once more.
            if (retry) {
                delay(400)
                log.add("read again", true, tag)
                return menuData(view, tag, retry = false)
            }
            // Twice in a row: the session is over only if the status page says so too; otherwise fail just this page.
            if (runCatching { confirmLua() }.getOrDefault(false)) throw RouterException(FailReason.HTTP_ERROR, "$tag: SessionTimeout")
            loggedIn = false; throw RouterException(FailReason.SESSION_EXPIRED)
        }
        if (!r.ok) throw RouterException(FailReason.HTTP_ERROR, "HTTP ${r.code}")
        return r.body
    }

    private fun requireLogin() { if (!loggedIn) throw RouterException(FailReason.SESSION_EXPIRED) }

    override suspend fun info(): RouterInfo {
        requireLogin()
        val body = try { menuData("statusMgr", "devmgr_statusmgr_lua.lua") } catch (e: RouterException) {
            if (e.reason == FailReason.SESSION_EXPIRED) throw e else ""
        }
        val objs = Xml.parseZteObjects(body)
        val all = objs.values.flatten().fold(HashMap<String, String>()) { acc, m -> acc.putAll(m); acc }
        val model = all["ModelName"] ?: all["DeviceName"] ?: Regex("ZXHN\\s*[A-Z0-9]+").find(body)?.value
        val fw = all["SoftwareVer"] ?: all["SoftwareVersion"] ?: all["SWVer"]
        val hw = all["HardwareVer"] ?: all["HardwareVersion"]
        return RouterInfo(model, fw, hw)
    }

    override suspend fun devices(): List<RouterDevice> {
        requireLogin()
        val out = LinkedHashMap<String, RouterDevice>()
        val ssidNames = HashMap<String, String>()
        val main = listOf("localNetStatus" to "accessdev_ssiddev_lua.lua", "localNetStatus" to "accessdev_landevs_lua.lua")
        for ((view, tag) in main) {
            val body = try { menuData(view, tag) } catch (e: RouterException) {
                if (e.reason == FailReason.SESSION_EXPIRED) throw e else continue
            }
            parseDevices(body, if (tag.contains("landev")) Conn.LAN else Conn.WIFI, ssidNames, out)
        }
        if (out.isEmpty()) {
            // The usual device pages gave nothing: wait a moment and try once more, then any page this
            // router's own UI uses that lists devices.
            delay(700)
            for ((view, tag) in main) readQuiet(PageMap.viewFor(tag) ?: view, tag)?.let {
                parseDevices(it, if (tag.contains("landev")) Conn.LAN else Conn.WIFI, ssidNames, out)
            }
        }
        if (out.isEmpty()) {
            val re = Regex("(?i)accessdev|landev|wlan_status|homepage|hostinfo|dhcp|devinfo|clientlist")
            val others = PageMap.all().filter { (v, t) -> v.isNotEmpty() && re.containsMatchIn(t) && !NEVER_TOUCH.containsMatchIn(t) && main.none { it.second == t } }
            for ((view, tag) in others.distinctBy { it.second }.take(8)) readQuiet(view, tag)?.let {
                parseDevices(it, if (Regex("(?i)lan|eth").containsMatchIn(tag)) Conn.LAN else Conn.WIFI, ssidNames, out)
            }
        }
        if (out.isEmpty()) log.add("devices", false, "no device list found on this firmware")
        return out.values.toList()
    }

    private fun parseDevices(body: String, conn: Conn, ssidNames: HashMap<String, String>, out: LinkedHashMap<String, RouterDevice>) {
        val objs = Xml.parseZteObjects(body)
        objs["OBJ_WLANAP_ID"]?.forEach { ap ->
            val id = ap["_InstID"] ?: return@forEach
            ap["ESSID"]?.let { ssidNames[id] = it }
        }
        val devs = objs["OBJ_ACCESSDEV_ID"] ?: objs.entries.firstOrNull { it.key.contains("ACCESSDEV") }?.value
            ?: objs.values.flatten().filter { m -> MAC_KEYS.any { m[it] != null } && (m["IPAddress"] ?: m["IPAddr"] ?: m["IP"]) != null }
        for (d in devs) {
            val mac = Mac.normalize(MAC_KEYS.firstNotNullOfOrNull { d[it] } ?: continue) ?: continue
            if (out.containsKey(mac)) continue
            val band = (d["AliasName"] ?: d["WLANName"] ?: d["Interface"] ?: "").lowercase()
            val c = when {
                conn == Conn.LAN -> Conn.LAN
                band.contains("5g") || band.contains("ssid5") || band.contains("wlan5") -> Conn.WIFI_5
                band.contains("2.4") || band.contains("ssid1") -> Conn.WIFI_24
                else -> Conn.WIFI
            }
            val rx = (d["RxBytes"] ?: d["BytesReceived"])?.toLongOrNull()
            val tx = (d["TxBytes"] ?: d["BytesSent"])?.toLongOrNull()
            out[mac] = RouterDevice(
                mac = mac,
                ip = d["IPAddress"] ?: d["IPAddr"] ?: d["IP"],
                name = (d["HostName"] ?: d["DevName"] ?: d["Name"])?.takeIf { it.isNotBlank() && it != "--" },
                conn = c,
                active = d["Active"]?.let { it == "1" || it.equals("true", true) } ?: true,
                rxBytes = rx, txBytes = tx,
                ssid = d["WLANAPInst"]?.let { ssidNames[it] }
            )
        }
    }

    override suspend fun wifi(): List<WifiConfig> {
        requireLogin()
        val list = ArrayList<WifiConfig>()
        val body = menuData("wlanBasic", "wlan_wlansssidconf_lua.lua")
        val objs = Xml.parseZteObjects(body)
        val aps = objs["OBJ_WLANAP_ID"] ?: emptyList()
        val keys = (objs["OBJ_WLANWPAPSK_ID"] ?: objs["OBJ_WLANWPA_ID"] ?: emptyList())
        val settings = objs["OBJ_WLANSETTING_ID"] ?: emptyList()
        aps.forEachIndexed { i, ap ->
            val id = ap["_InstID"] ?: "ssid${i + 1}"
            val key = keys.firstOrNull { it["_InstID"]?.startsWith(id) == true } ?: keys.getOrNull(i)
            val freq = ap["WLANViewName"] ?: ap["Band"] ?: ""
            val band = if (freq.contains("5")) "5 GHz" else "2.4 GHz"
            val st = settings.firstOrNull { band.startsWith(if (it["Band"]?.contains("5") == true) "5" else "2") }
            list.add(
                WifiConfig(
                    id = id,
                    band = band,
                    ssid = ap["ESSID"] ?: "",
                    password = key?.get("KeyPassphrase") ?: key?.get("PreSharedKey"),
                    hidden = ap["ESSIDHideEnable"]?.let { it == "1" },
                    channel = st?.get("Channel")?.toIntOrNull(),
                    security = ap["BeaconType"] ?: ap["EncryptionType"],
                    enabled = ap["Enable"]?.let { it == "1" },
                    isGuest = i >= 1 && aps.size > 2 && (i == 1 || i == 5) // SSID2 / SSID6 are guest slots on many ZTE units
                )
            )
        }
        if (list.isEmpty()) log.add("wifi", false, "no Wi-Fi settings found on this firmware")
        return list
    }

    /** Experimental native write: posts the same fields the router page posts. Off unless the user enables it. */
    override suspend fun setWifi(id: String, ssid: String?, password: String?, hidden: Boolean?, channel: Int?, enabled: Boolean?) {
        requireLogin()
        if (!experimentalWrites) unsupported()
        if (ssid != null || hidden != null || enabled != null) {
            val f = linkedMapOf("IF_ACTION" to "Apply", "_InstID" to id, "_sessionTOKEN" to (sessionToken ?: ""))
            ssid?.let { f["ESSID"] = it }
            hidden?.let { f["ESSIDHideEnable"] = if (it) "1" else "0" }
            enabled?.let { f["Enable"] = if (it) "1" else "0" }
            apply("wlanBasic", "wlan_wlansssidconf_lua.lua", f)
        }
        if (password != null) {
            require(password.length >= 8) { "min 8" }
            apply("wlanBasic", "wlan_wlansssidconf_lua.lua", linkedMapOf(
                "IF_ACTION" to "Apply", "_InstID" to id, "KeyPassphrase" to password, "_sessionTOKEN" to (sessionToken ?: "")
            ))
        }
        if (channel != null) {
            apply("wlanAdvanced", "wlan_wlanbasicadconf_lua.lua", linkedMapOf(
                "IF_ACTION" to "Apply", "Channel" to channel.toString(), "_sessionTOKEN" to (sessionToken ?: "")
            ))
        }
    }

    override suspend fun setBlocked(mac: String, name: String?, blocked: Boolean) {
        requireLogin()
        val first = macFilterPage() ?: throw RouterException(FailReason.NOT_SUPPORTED)
        val m = Mac.normalize(mac)
        // The page the app found first, then any other MAC filter page this router's own UI uses.
        val pages = (listOf(first) + otherMacFilterPages(first)).distinct()
        var last: RouterException? = null
        for ((view, tag) in pages) {
            try {
                blockOn(view, tag, m, mac, name, blocked)
                if (macPage != view to tag) { macPage = view to tag; log.add("block page", true, "switched to $tag") }
                if (blocked) filterSwitchOn(view)
                return
            } catch (e: RouterException) {
                if (e.reason == FailReason.SESSION_EXPIRED) throw e
                last = e
                log.add("block", false, "$tag: ${e.detail ?: e.reason}")
            }
        }
        throw last ?: RouterException(FailReason.HTTP_ERROR)
    }

    /** One try on one page, and one more after a short wait when the router answers SessionTimeout to a live session. */
    private suspend fun blockOn(view: String, tag: String, m: String?, mac: String, name: String?, blocked: Boolean) {
        suspend fun entries() = readQuiet(view, tag)?.let { b -> Xml.parseZteObjects(b).values.flatten().filter { ruleMacKey(it) != null } } ?: emptyList()
        suspend fun once() {
            if (!blocked) {
                val mine = entries().filter { Mac.normalize(ruleMac(it)) == m }
                if (mine.isEmpty()) { log.add("unblock", true, "not in the block list"); return }
                for (e in mine) apply(view, tag, linkedMapOf(
                    "IF_ACTION" to "Delete", "_InstID" to (e["_InstID"] ?: continue), "_sessionTOKEN" to (sessionToken ?: "")))
                return
            }
            val list = entries()
            if (list.any { Mac.normalize(ruleMac(it)) == m }) return
            // write the MAC the way this router already shows MACs in its own list
            val shown = list.firstNotNullOfOrNull { ruleMac(it) }
            // the box this router's rules keep the address in (SrcMacAddr on newer pages)
            val macKey = list.firstNotNullOfOrNull { ruleMacKey(it) } ?: pageMacKey(view) ?: "MACAddress"
            val macText = if (shown != null && shown == shown.lowercase() && shown != shown.uppercase()) mac.lowercase() else mac.uppercase()
            fun form(extra: Map<String, String>, macV: String = macText): LinkedHashMap<String, String> {
                val f = linkedMapOf("IF_ACTION" to "Apply", "_InstID" to "-1")
                extra.forEach { (k, v) -> if (!k.startsWith("_") && k !in RULE_MAC_KEYS && k !in setOf("Name", "Enable", "IF_ACTION")) f[k] = v }
                f[macKey] = macV; f["Name"] = blockName(name)
                // newer (SrcMacAddr) rules have no Enable box and want these with a new rule
                if (macKey.startsWith("Src")) { f.putIfAbsent("DstMacAddr", ""); f.putIfAbsent("Protocol", "ALL"); f.putIfAbsent("Type", "Route") }
                if (!macKey.startsWith("Src") || list.any { it.containsKey("Enable") }) f["Enable"] = "1"
                f["_sessionTOKEN"] = sessionToken ?: ""
                return f
            }
            // a rule already on this page shows which other values the router wants with a new one
            val copied = list.firstOrNull()?.filterKeys { !it.startsWith("_") } ?: emptyMap()
            val otherCase = if (macText == mac.uppercase()) mac.lowercase() else mac.uppercase()
            val tries = ArrayList<String>()
            tries.add("copied")
            if (copied.keys.any { it !in RULE_MAC_KEYS && it !in setOf("Name", "Enable") }) tries.add("minimal")
            if (otherCase != macText) tries.add("case")
            tries.add("page")
            val fails = ArrayList<String>()
            var firstErr: RouterException? = null
            for (kind in tries) {
                val (what, f) = when (kind) {
                    "copied" -> "block" to form(copied)
                    "minimal" -> "block again (only the MAC, name, on)" to form(emptyMap())
                    "case" -> "block again (MAC in ${if (otherCase == mac.lowercase()) "small" else "capital"} letters)" to form(emptyMap(), otherCase)
                    // the router wants more values than these: send every box the router's own page has, with its defaults
                    else -> "block again (page boxes)" to pageDefaults(view).filterKeys { !it.startsWith("_") }.let { more -> if (more.isEmpty()) LinkedHashMap() else form(copied + more) }
                }
                if (f.isEmpty()) continue
                if (fails.isNotEmpty()) log.add(what, true, f.keys.filter { !it.startsWith("_") }.joinToString().take(120))
                try { apply(view, tag, f); return } catch (e: RouterException) {
                    if (e.reason == FailReason.SESSION_EXPIRED) throw e
                    if (firstErr == null) firstErr = e
                    // a refused page (SessionTimeout on a live session) won't take another form either
                    if (e.detail?.endsWith("refused") == true) throw e
                    (e.detail ?: e.reason.name).let { if (it !in fails) fails.add(it) }
                }
            }
            throw RouterException(firstErr?.reason ?: FailReason.HTTP_ERROR, fails.joinToString(" / "))
        }
        try { once() } catch (e: RouterException) {
            if (e.reason == FailReason.SESSION_EXPIRED || e.detail?.endsWith("refused") != true) throw e
            kotlinx.coroutines.delay(1500)
            once()
        }
    }

    /**
     * Newer pages keep one switch for the whole MAC filter (MacFilterEnable, MacFilterTarget=Discard): while it is off the
     * router keeps the block rules but blocks no one. Turned on only when the filter blocks the listed devices; when it is
     * set to let only the listed devices in, turning it on would cut everyone else, so the app leaves it and says so.
     */
    private suspend fun filterSwitchOn(blockView: String) {
        val re = Regex("(?i)filterglobal|filter_global|macfilterglobal")
        // the pages this router's own UI uses, and the switch page newer firmware keeps beside the block list (read only)
        val pages = PageMap.all().filter { (v, t) -> v.isNotEmpty() && re.containsMatchIn(t) && !NEVER_TOUCH.containsMatchIn(t) } +
            listOf(blockView to "firewall_filterglobal_lua.lua")
        for ((v, t) in pages.distinctBy { it.second }) {
            fun sw(body: String?) = body?.let { Xml.parseZteObjects(it).values.flatten().firstOrNull { o -> o.containsKey("MacFilterEnable") } }
            val obj = sw(readQuiet(v, t)) ?: continue
            val target = obj["MacFilterTarget"].orEmpty()
            if (obj["MacFilterEnable"] == "1") { log.add("filter switch", true, "on ($target)"); return }
            if (target.isNotEmpty() && !target.equals("Discard", true)) {
                log.add("filter switch", false, "off, set to let only listed devices in ($target); left as it is")
                throw RouterException(FailReason.HTTP_ERROR, "فلتر الأجهزة في الراوتر مقفول ومضبوط إنه يسمح للأجهزة اللي في القايمة بس، فما شغّلتوش عشان ما يفصلش باقي الأجهزة")
            }
            val f = linkedMapOf("IF_ACTION" to "Apply")
            obj["_InstID"]?.let { f["_InstID"] = it }
            f["MacFilterEnable"] = "1"
            if (target.isEmpty() && obj.containsKey("MacFilterTarget")) f["MacFilterTarget"] = "Discard"
            f["_sessionTOKEN"] = sessionToken ?: ""
            apply(v, t, f)
            val on = sw(readQuiet(v, t))?.get("MacFilterEnable") == "1"
            log.add("filter switch on", on, t)
            if (!on) throw RouterException(FailReason.HTTP_ERROR, "الجهاز اتضاف لقايمة الحظر بس الراوتر ما شغّلش فلتر الأجهزة")
            return
        }
    }

    /** Router names allow only plain letters and numbers on some firmware. */
    private fun blockName(name: String?): String =
        (name ?: "").filter { it.isLetterOrDigit() && it.code < 128 }.take(16).ifBlank { "Blocked" }

    /** The MAC box on the router's own block page, when the list is still empty and shows no rule to copy. */
    private suspend fun pageMacKey(view: String): String? = pageDefaults(view).keys.let { ks ->
        RULE_MAC_KEYS.firstOrNull { it in ks } ?: ks.firstOrNull { it.contains("mac", true) && !it.startsWith("Dst", true) }
    }

    /** Each box on the router's own page for [view] and the value it starts with (what the page itself would send). */
    private suspend fun pageDefaults(view: String): Map<String, String> {
        val body = runCatching { PAGE_LOCK.withLock { http.get("/?_type=menuView&_tag=$view&Menu3Location=0", ajax) } }.getOrNull()?.takeIf { it.ok }?.body ?: return emptyMap()
        val out = LinkedHashMap<String, String>()
        for (mt in Regex("(?is)<(input|select)\\b([^>]*)>").findAll(body)) {
            val attrs = mt.groupValues[2]
            fun attr(n: String) = Regex("(?i)\\b$n\\s*=\\s*[\"']([^\"']*)[\"']").find(attrs)?.groupValues?.get(1)
            val type = attr("type")?.lowercase() ?: "text"
            if (type in setOf("button", "submit", "password", "reset", "file", "image")) continue
            val raw = attr("name") ?: attr("id") ?: continue
            val key = raw.removePrefix("Frm_").removePrefix("frm_")
            if (!Regex("[A-Za-z][A-Za-z0-9]{1,40}").matches(key) || key.startsWith("Btn", true) || passwordLike(key)) continue
            if (key in out) continue
            val v = if (mt.groupValues[1].equals("select", true)) {
                val rest = body.substring(mt.range.last + 1).substringBefore("</select>")
                (Regex("(?is)<option[^>]*selected[^>]*value\\s*=\\s*[\"']([^\"']*)").find(rest) ?: Regex("(?is)<option[^>]*value\\s*=\\s*[\"']([^\"']*)").find(rest))?.groupValues?.get(1)
            } else if (type == "checkbox" || type == "radio") {
                if (Regex("(?i)\\bchecked\\b").containsMatchIn(attrs)) attr("value") ?: "1" else if (type == "checkbox") "0" else null
            } else attr("value")
            if (v != null) out[key] = v
        }
        return out
    }

    private fun passwordLike(k: String) = Regex("(?i)pass|psk|key|secret|pwd").containsMatchIn(k)

    private suspend fun otherMacFilterPages(skip: Pair<String, String>): List<Pair<String, String>> {
        val re = Regex("(?i)macfilter|mac_filter|filtermac|wlanmac|accesscontrol|accessctrl|wlan_?acl|macacl|aclconf")
        return PageMap.all().filter { (v, t) -> v.isNotEmpty() && re.containsMatchIn(t) && !NEVER_TOUCH.containsMatchIn(t) && (v to t) != skip }
            .distinctBy { it.second }.filter { (v, t) -> readQuiet(v, t) != null }
    }

    private suspend fun macFilterEntries(): List<Map<String, String>> {
        val (view, tag) = macFilterPage() ?: return emptyList()
        val body = readQuiet(view, tag) ?: return emptyList()
        return Xml.parseZteObjects(body).values.flatten().filter { ruleMacKey(it) != null }
    }

    override suspend fun blockedMacs(): Set<String> {
        requireLogin()
        return try { macFilterEntries().filter { it["Enable"] != "0" }.mapNotNull { Mac.normalize(ruleMac(it)) }.toSet() }
        catch (e: RouterException) { if (e.reason == FailReason.SESSION_EXPIRED) throw e; emptySet() }
    }

    /**
     * The router's signing key: on the page just read, else (looked for once) on the main page or a script it loads.
     * Second value: whether other pages were read, so the settings page has to be opened again before writing.
     */
    private suspend fun signingKey(pageBody: String): Pair<String?, Boolean> {
        signKey?.let { return it to false }
        ZteSign.findKey(pageBody)?.let { signKey = it; log.add("router key", true, "on the page"); return it to false }
        if (signKeyLooked) return null to false
        signKeyLooked = true
        val root = runCatching { http.get("/").body }.getOrDefault("")
        ZteSign.findKey(root)?.let { signKey = it; log.add("router key", true, "on the main page"); return it to true }
        val scripts = Regex("(?i)<script[^>]+src\\s*=\\s*[\"']([^\"'?#]+\\.js)[^\"']*[\"']").findAll(root)
            .map { it.groupValues[1] }.filter { !it.contains("://") && !it.startsWith("//") }.distinct().take(12).toList()
        for (src in scripts) {
            val js = runCatching { http.get(if (src.startsWith("/")) src else "/$src") }.getOrNull()?.takeIf { it.ok }?.body ?: continue
            ZteSign.findKey(js)?.let { signKey = it; log.add("router key", true, "in $src"); return it to true }
        }
        log.add("router key", false, "none on the main page or its ${scripts.size} scripts; using ZTE's usual key")
        return null to true
    }

    private suspend fun postOnce(view: String, tag: String, form: Map<String, String>): RouterHttp.Res = PAGE_LOCK.withLock {
        val viewUrl = "/?_type=menuView&_tag=$view&Menu3Location=0"
        val v = http.get(viewUrl, ajax)
        val (key, readOthers) = signingKey(v.body)
        // the router keeps only the last page open, so open this one again after looking elsewhere for the key
        val page = if (readOthers) http.get(viewUrl, ajax) else v
        val t = ZteLogin.sessionToken(page.body)
        if (t != null) sessionToken = t else log.add("page key for $view", false, "HTTP ${page.code}, no key on the page${if (ZteLogin.looksLikeLoginPage(page.body)) " (sign-in page)" else ""}")
        val f = form.toMutableMap().apply { if (containsKey("_sessionTOKEN")) put("_sessionTOKEN", sessionToken ?: "") }
        // Byte for byte what the router's own page sends (encodeURIComponent, _sessionTOKEN last), signed like the page
        // signs it: without the Check header newer firmware answers "400 Bad Request, bad syntax" to every change.
        val body = ZteSign.body(f)
        // the router's own key when its pages show it, otherwise the key every ZTE page carries
        val useKey = key ?: ZteSign.builtInKey
        val check = runCatching { ZteSign.check(useKey, body) }.onFailure { log.add("sign change", false, it.message) }.getOrNull()
        val headers = ajax + ("Connection" to "close") + (if (check != null) mapOf("Check" to check) else emptyMap())
        lastSign = when { check == null -> "unsigned"; key != null -> "router key"; else -> "ZTE key" }
        log.add("write $tag", true, "signed with $lastSign")
        runCatching { http.client.connectionPool.evictAll() }
        val r = http.postRaw("/?_type=menuData&_tag=$tag", body, "application/x-www-form-urlencoded; charset=UTF-8", headers)
        if (r.code != 400 || check != null) return@withLock r
        log.add("write $tag (unsigned)", false, "HTTP 400, fields: ${f.keys.joinToString()} (${body.length} bytes)")
        // the app's earlier way, as a second try
        runCatching { http.client.connectionPool.evictAll() }
        http.postForm("/?_type=menuData&_tag=$tag", f, ajax + ("Connection" to "close"))
    }

    /** The start of the router's answer, so the attempts report shows why it said no (keys and tokens removed). */
    private fun answerText(body: String): String =
        Redactor.redactText(body).replace(Regex("<script(?s).*?</script>"), " ").replace(Regex("<[^>]+>"), " ")
            .replace(Regex("\\s+"), " ").trim().take(160)

    /** Not a sure yes: an error, a sign-in page instead of an answer, or no answer at all from the router. */
    private fun refusedAnswer(r: RouterHttp.Res): Boolean = !r.ok || ZteLogin.looksLikeLoginPage(r.body) || !routerSaidOk(r.body)

    /** The router's own "done": <IF_ERRORSTR>SUCC, or an empty error with <IF_ERRORID>0.
     *  (Xml.zteError gives null for SUCC, so it can't tell a yes from no answer; 1.1.35-1.1.37 sent a done change again.) */
    private fun routerSaidOk(body: String): Boolean {
        val s = Regex("<IF_ERRORSTR>\\s*([^<]*?)\\s*</IF_ERRORSTR>").find(body)?.groupValues?.get(1)
        val id = Regex("<IF_ERRORID>\\s*([^<]*?)\\s*</IF_ERRORID>").find(body)?.groupValues?.get(1)
        return s.equals("SUCC", true) || (s.isNullOrEmpty() && id == "0")
    }

    /** For tests against a stand-in router: signed in, with the block page already known. */
    internal fun testSignedIn(view: String, tag: String, token: String) {
        loggedIn = true; sessionToken = token; macPage = view to tag; blockSupportState = true
    }

    private suspend fun apply(view0: String, tag: String, form: Map<String, String>) {
        val view = PageMap.viewFor(tag) ?: view0
        pageTry = ""
        var r = postOnce(view, tag, form)
        // Refused: the change may need the token of another page that shows this data, or the router's own page code.
        if (refusedAnswer(r)) {
            log.add("write $tag", false, "HTTP ${r.code} ${Xml.zteError(r.body) ?: answerText(r.body)}".trim())
            val others = (listOf(view0) + PageMap.all().filter { it.second == tag }.map { it.first }).filter { it.isNotEmpty() && it != view }.distinct()
            for (v in others) { val r2 = postOnce(v, tag, form); if (!refusedAnswer(r2)) { r = r2; log.add("write $tag (page $v)", true); break } }
        }
        if (refusedAnswer(r)) WebPoster.impl?.let { web ->
            val ans = runCatching { web(http.base, view, tag, form) }.getOrNull()
            val code = ans?.substringBefore('|')?.toIntOrNull()
            val body = ans?.substringAfter('|', "") ?: ""
            val pageOk = code != null && code in 200..299 && routerSaidOk(body)
            log.add("write $tag (router page)", pageOk, if (ans == null) "page didn't run" else "HTTP $code ${Xml.zteError(body) ?: answerText(body)}".trim())
            if (pageOk) return
            // shown with the refusal, so one picture of it says whether the router's own page signed the change
            pageTry = if (ans == null) "page: didn't run" else "page: HTTP $code ${Regex("^\\[([^]]+)]").find(body)?.groupValues?.get(1) ?: ""}".trim()
        }
        val err = Xml.zteError(r.body)
        log.add("write $tag", r.ok && (err == null || err == "SUCC"), "HTTP ${r.code}${err?.let { " $it" } ?: if (!r.ok) " " + answerText(r.body) else ""}")
        if (!r.ok) throw RouterException(FailReason.HTTP_ERROR, "HTTP ${r.code} ${answerText(r.body).take(60)} [$lastSign${if (pageTry.isNotEmpty()) "; $pageTry" else ""}]".trim())
        if (ZteLogin.looksLikeLoginPage(r.body)) { loggedIn = false; throw RouterException(FailReason.SESSION_EXPIRED) }
        if (err != null && err != "SUCC" && err.isNotBlank()) {
            if (err.contains("SessionTimeout", true)) {
                // This router answers SessionTimeout for a page it doesn't let this account use, too;
                // only call the session over if a plain status read says so.
                if (runCatching { confirmLua() }.getOrDefault(false)) throw RouterException(FailReason.HTTP_ERROR, "$tag: refused")
                loggedIn = false; throw RouterException(FailReason.SESSION_EXPIRED)
            }
            throw RouterException(FailReason.HTTP_ERROR, err)
        }
        Regex("<_sessionTOKEN>([^<]+)</_sessionTOKEN>").find(r.body)?.groupValues?.get(1)?.let { sessionToken = it }
    }

    override suspend fun tunePages(): List<TunePage> {
        requireLogin()
        runCatching { discoverPages() }.onFailure { if (it is RouterException && it.reason == FailReason.SESSION_EXPIRED) throw it }
        val out = ArrayList<TunePage>()
        // Only pages this router's own UI uses (seen in the router page or found inside its view pages),
        // so the app never asks for a page the router doesn't have.
        val learned = PageMap.all().filter { (v, t) -> v.isNotEmpty() && TUNE_WANTED.containsMatchIn(t) && !NEVER_TOUCH.containsMatchIn(t) }
        var failed = 0
        for ((view, tag) in learned.distinctBy { it.second }) {
            val body = readQuiet(view, tag)
            if (body == null) { failed++; continue }
            val objs = Xml.parseZteObjects(body)
            if (objs.isNotEmpty()) out.add(TunePage(view, tag, objs))
        }
        if (out.isEmpty() && failed > 0 && !runCatching { confirmLua() }.getOrDefault(false)) { loggedIn = false; throw RouterException(FailReason.SESSION_EXPIRED) }
        return out
    }

    // ---- every page of the router, for «كل إعدادات الراوتر» (reading only; a change happens only on the user's tap) ----
    private val formCache = HashMap<String, Map<String, FormBox>>()

    override suspend fun allSettings(): List<SettingsPage> {
        requireLogin()
        runCatching { discoverPages() }.onFailure { if (it is RouterException && it.reason == FailReason.SESSION_EXPIRED) throw it }
        val out = ArrayList<SettingsPage>()
        var failed = 0
        for ((view, tag) in PageMap.all().filter { (v, t) -> v.isNotEmpty() && !NEVER_TOUCH.containsMatchIn(t) && !NEVER_SHOW.containsMatchIn(t) }.distinctBy { it.second }) {
            val p = readSettingsPage(view, tag)
            if (p == null) { failed++; continue }
            if (p.objects.values.any { it.isNotEmpty() }) out.add(p)
        }
        if (out.isEmpty() && failed > 0 && !runCatching { confirmLua() }.getOrDefault(false)) { loggedIn = false; throw RouterException(FailReason.SESSION_EXPIRED) }
        log.add("all settings", true, "${out.size} pages")
        return out
    }

    override suspend fun readSettingsPage(view: String, tag: String): SettingsPage? {
        val body = readQuiet(view, tag) ?: return null
        val objs = Xml.parseZteObjects(body)
        return SettingsPage(view, tag, objs, formCache.getOrPut(view) { pageForm(view) })
    }

    /** The boxes on the router's own page for [view]: kind, and for a list the values and names the router offers. */
    private suspend fun pageForm(view: String): Map<String, FormBox> {
        val body = runCatching { PAGE_LOCK.withLock { http.get("/?_type=menuView&_tag=$view&Menu3Location=0", ajax) } }.getOrNull()?.takeIf { it.ok }?.body ?: return emptyMap()
        val out = LinkedHashMap<String, FormBox>()
        for (mt in Regex("(?is)<(input|select|textarea)\\b([^>]*)>").findAll(body)) {
            val attrs = mt.groupValues[2]
            fun attr(n: String) = Regex("(?i)\\b$n\\s*=\\s*[\"']([^\"']*)[\"']").find(attrs)?.groupValues?.get(1)
            val el = mt.groupValues[1].lowercase()
            val type = if (el == "input") attr("type")?.lowercase() ?: "text" else el
            if (type in setOf("button", "submit", "reset", "file", "image", "hidden")) continue
            val raw = attr("name") ?: attr("id") ?: continue
            val key = raw.removePrefix("Frm_").removePrefix("frm_")
            if (!Regex("[A-Za-z][A-Za-z0-9]{1,40}").matches(key) || key.startsWith("Btn", true)) continue
            val opts = if (el == "select") {
                val rest = body.substring(mt.range.last + 1).substringBefore("</select>")
                Regex("(?is)<option([^>]*)>(.*?)</option>").findAll(rest).mapNotNull { o ->
                    val v = Regex("(?i)\\bvalue\\s*=\\s*[\"']([^\"']*)[\"']").find(o.groupValues[1])?.groupValues?.get(1) ?: return@mapNotNull null
                    v to o.groupValues[2].replace(Regex("<[^>]+>"), "").replace("&nbsp;", " ").trim().ifEmpty { v }
                }.distinctBy { it.first }.toList()
            } else if (type == "radio") {
                (out[key]?.options ?: emptyList()) + listOfNotNull(attr("value")?.let { it to it })
            } else emptyList()
            out[key] = FormBox(if (type == "password" || passwordLike(key)) "password" else type, opts.distinctBy { it.first })
        }
        return out
    }

    /** One view + data read, like the router's own page does. Returns null (and changes nothing) if the router refuses it. */
    private suspend fun readQuiet(view: String, tag: String): String? {
        val r = runCatching {
            PAGE_LOCK.withLock {
                http.get("/?_type=menuView&_tag=$view&Menu3Location=0", ajax).let { v -> ZteLogin.sessionToken(v.body)?.let { sessionToken = it } }
                http.get("/?_type=menuData&_tag=$tag&_=${System.currentTimeMillis()}", ajax)
            }
        }.getOrNull() ?: return null
        val err = Xml.zteError(r.body)
        if (!r.ok || (err != null && err != "SUCC") || ZteLogin.looksLikeLoginPage(r.body)) return null
        return r.body
    }

    // ---- finding the router's own pages by itself ----
    @Volatile private var discoveredAt = 0L
    @Volatile private var blockSupportState: Boolean? = null
    private var macPage: Pair<String, String>? = null
    override val blockSupport: Boolean? get() = blockSupportState
    private fun resetDiscovery() { discoveredAt = 0L; blockSupportState = null; macPage = null; signKey = null; signKeyLooked = false }

    override suspend fun discoverPages(): Int {
        requireLogin()
        if (mode == Mode.GCH) return 0
        val now = System.currentTimeMillis()
        if (now - discoveredAt < 10 * 60_000) return 0
        discoveredAt = now
        val luaRe = Regex("([A-Za-z0-9]+(?:_[A-Za-z0-9]+)*_(?:lua|m)\\.lua)")
        val viewTagRe = Regex("_tag=([A-Za-z][A-Za-z0-9]{2,40})(?![A-Za-z0-9_.])")
        val attrRe = Regex("(?i)(?:menupage|menuview|menutag|data-tag|data-page|data-menu|pageid|menuid)\\s*[:=]\\s*[\"']([A-Za-z][A-Za-z0-9]{2,40})[\"']")
        val scriptRe = Regex("(?i)<script[^>]+src\\s*=\\s*[\"']([^\"'#?]+\\.js)")
        val views = LinkedHashSet<String>()
        val scriptsSeen = HashSet<String>()
        fun viewsIn(b: String) {
            (viewTagRe.findAll(b) + attrRe.findAll(b)).map { it.groupValues[1] }
                .filter { !it.startsWith("login", true) && !it.startsWith("logout", true) && !it.endsWith("lua") }
                .forEach { views += it }
        }
        fun scriptsIn(b: String): List<String> = scriptRe.findAll(b).map { it.groupValues[1] }
            .filter { !it.contains("//") && !it.contains("..") && !it.startsWith("http", true) }
            .map { "/" + it.trimStart('/') }.distinct().toList()
        suspend fun text(path: String): String? = runCatching { PAGE_LOCK.withLock { http.get(path, ajax) } }.getOrNull()
            ?.takeIf { it.ok }?.body?.take(800_000)

        val home = text("/") ?: ""
        viewsIn(home)
        for (src in scriptsIn(home).take(20)) if (scriptsSeen.add(src)) text(src)?.let { viewsIn(it) }
        views += PageMap.all().map { it.first }.filter { it.isNotEmpty() }
        views += KNOWN_VIEWS
        var opened = 0; var found = 0
        for (v in views) {
            if (opened >= 90) break
            val body = text("/?_type=menuView&_tag=$v&Menu3Location=0") ?: continue
            opened++
            if (body.isBlank() || ZteLogin.looksLikeLoginPage(body) || ZteLogin.sessionTimedOut(body)) continue
            val tags = LinkedHashSet<String>()
            luaRe.findAll(body).forEach { tags += it.groupValues[1] }
            for (src in scriptsIn(body).take(8)) if (scriptsSeen.add(src)) text(src)?.let { js -> luaRe.findAll(js).forEach { tags += it.groupValues[1] } }
            for (t in tags) if (PageMap.viewFor(t) == null) { PageMap.put(t, v); found++ }
        }
        log.add("find router pages", true, "$opened views, $found new pages")
        return found
    }

    /** The router's page for blocked devices (MAC filter), if this router and account have one. */
    private suspend fun macFilterPage(): Pair<String, String>? {
        if (blockSupportState != null) return macPage
        runCatching { discoverPages() }.onFailure { if (it is RouterException && it.reason == FailReason.SESSION_EXPIRED) throw it }
        val re = Regex("(?i)macfilter|mac_filter|filtermac|wlanmac|accesscontrol|accessctrl|wlan_?acl|macacl|aclconf")
        val cands = PageMap.all().filter { (v, t) -> v.isNotEmpty() && re.containsMatchIn(t) && !NEVER_TOUCH.containsMatchIn(t) }
        for ((v, t) in cands) {
            if (readQuiet(v, t) != null) {
                macPage = v to t; blockSupportState = true
                log.add("block page", true, t)
                return macPage
            }
        }
        if (!runCatching { confirmLua() }.getOrDefault(false)) { loggedIn = false; throw RouterException(FailReason.SESSION_EXPIRED) }
        blockSupportState = false
        log.add("block page", false, "this router doesn't offer a MAC filter page to the app")
        return null
    }

    override suspend fun writeFields(changes: List<Pair<TuneField, String>>) {
        requireLogin()
        if (changes.any { NEVER_TOUCH.containsMatchIn(it.first.tag) }) throw RouterException(FailReason.NOT_SUPPORTED)
        // one form per object instance; first only the values being changed, and if the router kept the old values,
        // once more with the whole object the way the router's own page sends it
        changes.groupBy { Triple(it.first.view, it.first.tag, it.first.instId) }.forEach { (k, list) ->
            val f = linkedMapOf("IF_ACTION" to "Apply")
            k.third?.let { f["_InstID"] = it }
            list.forEach { (field, value) -> f[field.name] = value }
            // a fixed channel only sticks when the page's own "auto channel" switch is off, so turn it off with it
            val extra = autoChannelOff(k.first, k.second, k.third, list)
            f.putAll(extra)
            f["_sessionTOKEN"] = sessionToken ?: ""
            val firstTry = runCatching { apply(k.first, k.second, f) }
            firstTry.exceptionOrNull()?.let { if (it is RouterException && it.reason == FailReason.SESSION_EXPIRED) throw it }
            val obj = readQuiet(k.first, k.second)?.let { body ->
                Xml.parseZteObjects(body).values.flatten().firstOrNull { o ->
                    (k.third == null || o["_InstID"] == k.third) && list.all { o.containsKey(it.first.name) }
                }
            }
            if (obj != null && list.all { (field, value) -> obj[field.name] == value }) return@forEach
            if (obj == null) { firstTry.getOrThrow(); return@forEach }
            val full = linkedMapOf("IF_ACTION" to "Apply")
            k.third?.let { full["_InstID"] = it }
            obj.forEach { (name, value) -> if (!name.startsWith("_")) full[name] = value }
            list.forEach { (field, value) -> full[field.name] = value }
            full.putAll(extra)
            full["_sessionTOKEN"] = sessionToken ?: ""
            log.add("write again (whole page)", true, k.second)
            apply(k.first, k.second, full)
        }
    }

    private val autoChannelKey = Regex("(?i)auto_?channel(_?enabled?)?|channel_?auto|autochan(nel)?mode|channelmode")

    /** The page's "auto channel" switch set to manual, when a channel number other than 0 (auto) is being written. */
    private suspend fun autoChannelOff(view: String, tag: String, instId: String?, list: List<Pair<TuneField, String>>): Map<String, String> {
        val ch = list.firstOrNull { it.first.name.equals("Channel", true) }?.second?.toIntOrNull() ?: return emptyMap()
        if (ch == 0) return emptyMap()
        val obj = readQuiet(view, tag)?.let { body ->
            Xml.parseZteObjects(body).values.flatten().firstOrNull { o -> (instId == null || o["_InstID"] == instId) && o.containsKey("Channel") }
        } ?: return emptyMap()
        val out = HashMap<String, String>()
        obj.keys.filter { autoChannelKey.matches(it) }.forEach { key ->
            when (obj[key]?.lowercase()) {
                "1" -> out[key] = "0"
                "true" -> out[key] = "false"
                "auto" -> out[key] = if (obj[key] == "Auto") "Manual" else "manual"
            }
        }
        if (out.isNotEmpty()) log.add("channel: auto off", true, out.keys.joinToString())
        return out
    }

    override suspend fun wan(): WanInfo {
        requireLogin()
        for (tag in listOf("internet_wanstatus_lua.lua", "wan_internetstatus_lua.lua", "status_internet_lua.lua")) {
            val body = try { menuData("wanStatus", tag) } catch (e: RouterException) {
                if (e.reason == FailReason.SESSION_EXPIRED) throw e else continue
            }
            val objs = Xml.parseZteObjects(body)
            val m = objs.values.flatten().firstOrNull { it.containsKey("IPAddress") || it.containsKey("ExternalIPAddress") } ?: continue
            return WanInfo(
                ip = m["IPAddress"] ?: m["ExternalIPAddress"],
                status = m["ConnStatus"] ?: m["ConnectionStatus"],
                type = m["WANCName"] ?: m["ConnType"] ?: m["TransType"],
                uptimeSec = m["UpTime"]?.toLongOrNull(),
                dns = listOfNotNull(m["DNS1"], m["DNS2"]).joinToString(", ").ifBlank { null }
            )
        }
        throw RouterException(FailReason.NOT_SUPPORTED)
    }

    override suspend fun reboot() {
        requireLogin()
        val r = http.postForm("/?_type=menuData&_tag=devmgr_restartmgr_lua.lua", mapOf(
            "IF_ACTION" to "Restart", "Btn_restart" to "", "_sessionTOKEN" to (sessionToken ?: "")
        ))
        log.add("reboot", r.ok, "HTTP ${r.code}")
        if (!r.ok) throw RouterException(FailReason.HTTP_ERROR, "HTTP ${r.code}")
    }

    override suspend fun factoryReset() {
        requireLogin()
        val r = http.postForm("/?_type=menuData&_tag=devmgr_restartmgr_lua.lua", mapOf(
            "IF_ACTION" to "Restore", "Btn_restore" to "", "_sessionTOKEN" to (sessionToken ?: "")
        ))
        log.add("factory reset", r.ok, "HTTP ${r.code}")
        if (!r.ok) throw RouterException(FailReason.HTTP_ERROR, "HTTP ${r.code}")
    }

    override suspend fun logout() {
        epoch++
        loggedIn = false
        try { http.postForm("/?_type=loginData&_tag=logout_entry", mapOf("IF_LogOff" to "1", "_sessionTOKEN" to (sessionToken ?: ""))) } catch (_: Exception) {}
        loggedIn = false
        http.clearCookies()
    }

    override suspend fun keepAlive(): Boolean {
        if (!loggedIn) return false
        val ok = runCatching {
            if (mode == Mode.GCH) http.get("/template.gch", ajax).let { it.ok && !ZteLogin.looksLikeLoginPage(it.body) } else confirmLua()
        }.getOrDefault(true) // a network hiccup isn't a sign-out
        if (!ok) loggedIn = false
        return ok
    }

    override suspend fun dumpPages(): Map<String, String> {
        val pages = linkedMapOf<String, String>()
        pages["/"] = try { http.get("/").body } catch (e: Exception) { "ERROR ${e.message}" }
        if (!loggedIn) return pages
        val tags = listOf(
            "localNetStatus" to "accessdev_ssiddev_lua.lua", "localNetStatus" to "accessdev_landevs_lua.lua",
            "wlanBasic" to "wlan_wlansssidconf_lua.lua", "wlanAdvanced" to "wlan_wlanbasicadconf_lua.lua",
            "statusMgr" to "devmgr_statusmgr_lua.lua", "wanStatus" to "internet_wanstatus_lua.lua"
        )
        for ((v, t) in tags) pages[t] = try { menuData(v, t) } catch (e: Exception) { "ERROR ${e.message}" }
        // the block page: what the router keeps there and the router's own form for it
        val mp = runCatching { macFilterPage() }.getOrNull()
        if (mp != null) {
            val (v, t) = mp
            pages[t] = try { menuData(v, t) } catch (e: Exception) { "ERROR ${e.message}" }
            pages["view_$v.html"] = try { PAGE_LOCK.withLock { http.get("/?_type=menuView&_tag=$v&Menu3Location=0", ajax).body } } catch (e: Exception) { "ERROR ${e.message}" }
        }
        return pages
    }
}
