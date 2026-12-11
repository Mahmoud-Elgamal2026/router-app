package com.elgamal.wifimanager.router

import com.elgamal.wifimanager.core.Hashing
import com.elgamal.wifimanager.core.Mac
import com.elgamal.wifimanager.core.Xml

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
class ZteH188aAdapter(address: String, private val experimentalWrites: Boolean) : RouterAdapter {
    override val kind = RouterKind.ZTE_H188A
    override val log = AttemptLog()
    val http = RouterHttp(address, log)
    private var sessionToken: String? = null
    private var mode: Mode = Mode.UNKNOWN
    override var loggedIn = false
        private set

    enum class Mode { UNKNOWN, LUA, GCH, BROWSER }

    override val capabilities: Set<Capability>
        get() = buildSet {
            add(Capability.DEVICES); add(Capability.WIFI_READ); add(Capability.WAN_INFO); add(Capability.FIRMWARE_INFO)
            add(Capability.PAGE_ASSISTANT); add(Capability.REBOOT); add(Capability.FACTORY_RESET)
            if (experimentalWrites) { add(Capability.WIFI_WRITE); add(Capability.CHANNEL_WRITE); add(Capability.GUEST); add(Capability.BLOCK); add(Capability.PAUSE) }
            // Per-device speed priority and per-device usage are not offered by the H188A firmware as far as public sources show.
        }

    override suspend fun login(username: String, password: String) {
        log.clear()
        log.add("router address", true, http.base)
        val first = http.get("/")
        log.add("open login page", first.ok, "HTTP ${first.code}")
        if (!first.ok && first.code != 401) throw RouterException(FailReason.HTTP_ERROR, "HTTP ${first.code}")

        val errors = ArrayList<RouterException>()
        for (strategy in listOf(::loginLua, ::loginGch)) {
            try {
                strategy(username, password, first.body)
                loggedIn = true
                log.add("logged in", true, mode.name)
                return
            } catch (e: RouterException) {
                if (e.reason in setOf(FailReason.WRONG_PASSWORD, FailReason.LOCKED, FailReason.OTHER_USER, FailReason.UNREACHABLE)) throw e
                errors.add(e)
            }
        }
        throw RouterException(FailReason.UNKNOWN_FIRMWARE, errors.joinToString(" / ") { it.message ?: "" })
    }

    /** Newer ZTE "Lua" web UI: login token is hashed with SHA-256 together with the password. */
    private suspend fun loginLua(user: String, pass: String, firstPage: String) {
        val entry = http.get("/?_type=loginData&_tag=login_entry")
        log.add("lua: login_entry", entry.ok, "HTTP ${entry.code} ${entry.body.take(120)}")
        if (!entry.ok || !entry.body.contains("sess_token")) throw RouterException(FailReason.UNKNOWN_FIRMWARE, "no login_entry")
        val sess = Regex("\"sess_token\"\\s*:\\s*\"([^\"]+)\"").find(entry.body)?.groupValues?.get(1)
        lockSeconds(entry.body)?.let { if (it > 0) throw RouterException(FailReason.LOCKED, null, it) }

        val tokRes = http.get("/?_type=loginData&_tag=login_token&_=${System.currentTimeMillis()}")
        val token = Xml.firstTag(tokRes.body, "ajax_response_xml_root") ?: tokRes.body.trim().takeIf { it.length in 4..64 && !it.contains("<") }
        log.add("lua: login_token", token != null, "HTTP ${tokRes.code}")
        if (token == null) throw RouterException(FailReason.UNKNOWN_FIRMWARE, "no login_token")

        val form = linkedMapOf(
            "Username" to user,
            "Password" to Hashing.sha256Hex(pass + token),
            "action" to "login",
            "_sessionTOKEN" to (sess ?: "")
        )
        val res = http.postForm("/?_type=loginData&_tag=login_entry", form)
        log.add("lua: send login", res.ok, "HTTP ${res.code} ${res.body.take(160)}")
        val body = res.body
        when {
            body.contains("e_exceed_max_user_preempt", true) || body.contains("preempt", true) ->
                throw RouterException(FailReason.OTHER_USER)
            lockSeconds(body)?.let { it > 0 } == true -> throw RouterException(FailReason.LOCKED, null, lockSeconds(body))
            body.contains("loginErrMsg", true) && !body.contains("\"loginErrMsg\":\"\"") ->
                throw RouterException(FailReason.WRONG_PASSWORD, Regex("\"loginErrMsg\"\\s*:\\s*\"([^\"]*)\"").find(body)?.groupValues?.get(1))
        }
        sessionToken = Regex("\"sess_token\"\\s*:\\s*\"([^\"]+)\"").find(body)?.groupValues?.get(1) ?: sess
        mode = Mode.LUA
        // Confirm the session works.
        val check = http.get("/?_type=menuView&_tag=localNetStatus&Menu3Location=0")
        val okSession = check.ok && !check.body.contains("SessionTimeout") && !check.body.contains("login_entry")
        log.add("lua: check session", okSession, "HTTP ${check.code}")
        if (!okSession) throw RouterException(FailReason.WRONG_PASSWORD, "session not accepted")
    }

    /** Older ".gch" web UI: hidden Frm_Logintoken fields, random number + SHA-256. */
    private suspend fun loginGch(user: String, pass: String, firstPage: String) {
        val page = if (firstPage.contains("Frm_Logintoken")) firstPage else http.get("/").body
        val logintoken = Regex("Frm_Logintoken\"\\)\\.value\\s*=\\s*\"([^\"]*)\"").find(page)?.groupValues?.get(1)
            ?: Regex("name=\"Frm_Logintoken\"[^>]*value=\"([^\"]*)\"").find(page)?.groupValues?.get(1)
        log.add("gch: login form", logintoken != null)
        if (logintoken == null) throw RouterException(FailReason.UNKNOWN_FIRMWARE, "no Frm_Logintoken")
        val check = Regex("Frm_Loginchecktoken\"\\)\\.value\\s*=\\s*\"([^\"]*)\"").find(page)?.groupValues?.get(1) ?: ""
        val rand = Hashing.randomDigits(8)
        val form = linkedMapOf(
            "action" to "login",
            "Username" to user,
            "Password" to Hashing.sha256Hex(pass + rand),
            "Frm_Logintoken" to logintoken,
            "UserRandomNum" to rand,
            "Frm_Loginchecktoken" to check
        )
        val res = http.postForm("/", form)
        log.add("gch: send login", res.ok, "HTTP ${res.code}")
        if (res.body.contains("Frm_Logintoken")) {
            // Some firmware wants the plain password instead of the hash.
            val plain = HashMap(form).apply { put("Password", pass) }
            val res2 = http.postForm("/", plain)
            log.add("gch: send login (plain)", res2.ok, "HTTP ${res2.code}")
            if (res2.body.contains("Frm_Logintoken")) {
                if (res2.body.contains("lock", true)) throw RouterException(FailReason.LOCKED)
                throw RouterException(FailReason.WRONG_PASSWORD)
            }
        }
        val tpl = http.get("/template.gch")
        sessionToken = Regex("session_token\\s*=\\s*\"([^\"]+)\"").find(tpl.body)?.groupValues?.get(1)
        mode = Mode.GCH
    }

    /** The user signed in on the real router page inside the app; borrow that session. */
    suspend fun useBrowserSession(): Boolean {
        if (!http.importWebViewCookies()) return false
        val check = http.get("/?_type=menuView&_tag=localNetStatus&Menu3Location=0")
        val ok = check.ok && !check.body.contains("SessionTimeout") && !check.body.contains("login_entry")
        log.add("browser session check", ok, "HTTP ${check.code}")
        if (ok) { loggedIn = true; mode = Mode.BROWSER }
        return ok
    }

    private fun lockSeconds(body: String): Int? =
        Regex("\"lockingTime\"\\s*:\\s*\"?(\\d+)").find(body)?.groupValues?.get(1)?.toIntOrNull()

    private suspend fun menuData(view: String, tag: String): String {
        http.get("/?_type=menuView&_tag=$view&Menu3Location=0")
        val r = http.get("/?_type=menuData&_tag=$tag&_=${System.currentTimeMillis()}")
        val err = Xml.zteError(r.body)
        log.add("read $tag", r.ok && err == null, "HTTP ${r.code}${err?.let { " $it" } ?: ""}")
        if (err != null && err.contains("SessionTimeout", true)) { loggedIn = false; throw RouterException(FailReason.SESSION_EXPIRED) }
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
        for ((tag, conn) in listOf("accessdev_ssiddev_lua.lua" to Conn.WIFI, "accessdev_landevs_lua.lua" to Conn.LAN)) {
            val body = try { menuData("localNetStatus", tag) } catch (e: RouterException) {
                if (e.reason == FailReason.SESSION_EXPIRED) throw e else continue
            }
            val objs = Xml.parseZteObjects(body)
            objs["OBJ_WLANAP_ID"]?.forEach { ap ->
                val id = ap["_InstID"] ?: return@forEach
                ap["ESSID"]?.let { ssidNames[id] = it }
            }
            val devs = objs["OBJ_ACCESSDEV_ID"] ?: objs.entries.firstOrNull { it.key.contains("ACCESSDEV") }?.value ?: emptyList()
            for (d in devs) {
                val mac = Mac.normalize(d["MACAddress"] ?: d["MacAddr"] ?: continue) ?: continue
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
                    ip = d["IPAddress"] ?: d["IPAddr"],
                    name = (d["HostName"] ?: d["DevName"])?.takeIf { it.isNotBlank() && it != "--" },
                    conn = c,
                    active = d["Active"]?.let { it == "1" || it.equals("true", true) } ?: true,
                    rxBytes = rx, txBytes = tx,
                    ssid = d["WLANAPInst"]?.let { ssidNames[it] }
                )
            }
        }
        if (out.isEmpty()) log.add("devices", false, "no device list found on this firmware")
        return out.values.toList()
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
        if (!experimentalWrites) unsupported()
        apply("macFilter", "firewall_macfilter_lua.lua", linkedMapOf(
            "IF_ACTION" to if (blocked) "Apply" else "Delete",
            "_InstID" to "-1",
            "MACAddress" to mac.uppercase(),
            "Name" to (name ?: "blocked"),
            "Enable" to "1",
            "_sessionTOKEN" to (sessionToken ?: "")
        ))
    }

    private suspend fun apply(view: String, tag: String, form: Map<String, String>) {
        http.get("/?_type=menuView&_tag=$view&Menu3Location=0")
        val r = http.postForm("/?_type=menuData&_tag=$tag", form)
        val err = Xml.zteError(r.body)
        log.add("write $tag", r.ok && (err == null || err == "SUCC"), "HTTP ${r.code}${err?.let { " $it" } ?: ""}")
        if (!r.ok) throw RouterException(FailReason.HTTP_ERROR, "HTTP ${r.code}")
        if (err != null && err != "SUCC" && err.isNotBlank()) {
            if (err.contains("SessionTimeout", true)) { loggedIn = false; throw RouterException(FailReason.SESSION_EXPIRED) }
            throw RouterException(FailReason.HTTP_ERROR, err)
        }
        Regex("<_sessionTOKEN>([^<]+)</_sessionTOKEN>").find(r.body)?.groupValues?.get(1)?.let { sessionToken = it }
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
        try { http.postForm("/?_type=loginData&_tag=logout_entry", mapOf("IF_LogOff" to "1", "_sessionTOKEN" to (sessionToken ?: ""))) } catch (_: Exception) {}
        loggedIn = false
        http.clearCookies()
    }

    override suspend fun dumpPages(): Map<String, String> {
        val pages = linkedMapOf<String, String>()
        pages["/"] = try { http.get("/").body } catch (e: Exception) { "ERROR ${e.message}" }
        if (!loggedIn) return pages
        val tags = listOf(
            "localNetStatus" to "accessdev_ssiddev_lua.lua", "localNetStatus" to "accessdev_landevs_lua.lua",
            "wlanBasic" to "wlan_wlansssidconf_lua.lua", "wlanAdvanced" to "wlan_wlanbasicadconf_lua.lua",
            "statusMgr" to "devmgr_statusmgr_lua.lua", "wanStatus" to "internet_wanstatus_lua.lua",
            "macFilter" to "firewall_macfilter_lua.lua"
        )
        for ((v, t) in tags) pages[t] = try { menuData(v, t) } catch (e: Exception) { "ERROR ${e.message}" }
        return pages
    }
}
