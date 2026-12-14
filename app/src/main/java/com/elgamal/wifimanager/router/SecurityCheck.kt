package com.elgamal.wifimanager.router

import com.elgamal.wifimanager.core.AccessPoint
import com.elgamal.wifimanager.core.Band
import com.elgamal.wifimanager.core.ChannelAnalyzer

/**
 * Router security check. Firmware issues come from a list bundled with the app (no live feed),
 * so the app says when the list was last updated.
 */
object SecurityCheck {
    const val LIST_UPDATED = "2026-12-11"

    data class KnownIssue(
        val id: String,
        val modelPattern: Regex,
        val firmwarePattern: Regex?,
        val severity: String,
        val titleAr: String,
        val titleEn: String,
        val adviceAr: String,
        val adviceEn: String,
        val published: String
    )

    val issues = listOf(
        KnownIssue(
            id = "CVE-2026-34472",
            modelPattern = Regex("H188A", RegexOption.IGNORE_CASE),
            firmwarePattern = Regex("V6\\.0\\.10P2_TE|V6\\.0\\.10P3N3_TE", RegexOption.IGNORE_CASE),
            severity = "High (7.1)",
            titleAr = "ثغرة معروفة: أي جهاز على شبكتك يقدر يقرأ كلمة سر الواي فاي وكلمة سر الراوتر وبيانات الإنترنت من غير تسجيل دخول.",
            titleEn = "Known flaw: any device on your network can read the Wi-Fi password, router admin password and internet login without signing in.",
            adviceAr = "اطلب من خدمة عملاء WE تحديث برنامج الراوتر، وغيّر كلمة سر صفحة الراوتر وكلمة سر الواي فاي، وما تديش كلمة سر الواي فاي لحد مش واثق فيه (استخدم شبكة الضيوف).",
            adviceEn = "Ask WE support for a firmware update, change the router page and Wi-Fi passwords, and give guests the guest network instead of your main password.",
            published = "2026-03-30"
        )
    )

    enum class FindingId { KNOWN_ISSUE, OPEN_NETWORK, WEP, TKIP, WEAK_PASSWORD, WPS_ON, DEFAULT_SSID, FIRMWARE_UNKNOWN, NO_ISSUES_FOUND }

    data class Finding(val id: FindingId, val severe: Boolean, val issue: KnownIssue? = null, val detail: String? = null)

    fun matchFirmware(model: String?, firmware: String?): List<KnownIssue> = issues.filter { i ->
        model != null && i.modelPattern.containsMatchIn(model) && (i.firmwarePattern == null || (firmware != null && i.firmwarePattern.containsMatchIn(firmware)))
    }

    /** Model matches but firmware is unknown: the user should check. */
    fun possibleForModel(model: String?): List<KnownIssue> = issues.filter { model != null && it.modelPattern.containsMatchIn(model) }
}

/** One router value the optimizer read: where it lives, so it can be written back the same way. */
data class TuneField(val view: String, val tag: String, val obj: String, val instId: String?, val name: String, val value: String) {
    fun sameSpot(o: TuneField) = view == o.view && tag == o.tag && obj == o.obj && instId == o.instId && name == o.name
}

enum class TuneKey { CHANNEL_24, CHANNEL_5, WIDTH_24, WIDTH_5, SECURITY, ENCRYPTION, WPS, TX_POWER_24, TX_POWER_5, BAND_STEERING, UPNP, REMOTE_ACCESS, FIRMWARE, DNS, ADMIN_PASSWORD }

/** OK = already fine, CHANGE = the app can change it, INFO = only advice, UNSUPPORTED = this firmware doesn't show it */
enum class TuneStatus { OK, CHANGE, INFO, UNSUPPORTED }

data class TuneItem(
    val key: TuneKey,
    val current: String?,
    val suggested: String? = null,
    val field: TuneField? = null,
    val status: TuneStatus,
    /** network name for per-SSID items, congestion % for channels */
    val label: String? = null,
    /** ticked by default (UPnP isn't, because games may need it) */
    val preselect: Boolean = true,
    /** a second value that is set together with [field], like the second DNS server */
    val alt: TuneField? = null,
    /** values the router accepts here (channels this router lists, or the safe 5 GHz ones), when known */
    val allowed: List<String>? = null
) {
    val id get() = key.name + (label?.let { ":$it" } ?: "") + (field?.instId?.let { "@$it" } ?: "")
}

/** A router page as read: view + tag + its objects (object id -> instances). */
data class TunePage(val view: String, val tag: String, val objects: Map<String, List<Map<String, String>>>)

/** Compares router settings with good practice and the channels in use nearby. Never touches passwords. */
object RouterTuner {
    private val DFS = 52..144
    private val passwordLike = Regex("(?i)pass|psk|key|secret|pwd")

    fun fields(pages: List<TunePage>): List<TuneField> = pages.flatMap { p ->
        p.objects.flatMap { (obj, list) -> list.flatMap { inst ->
            inst.filterKeys { !passwordLike.containsMatchIn(it) }.map { (k, v) -> TuneField(p.view, p.tag, obj, inst["_InstID"], k, v) }
        } }
    }

    /** Which band an instance is about, from the fields routers use for it. */
    fun bandOf(inst: Map<String, String>): Band? {
        for (k in listOf("Band", "WLANViewName", "OperatingFrequencyBand", "Frequency", "FrequencyBand", "RadioType")) {
            val v = inst[k]?.replace(" ", "")?.uppercase() ?: continue
            if (v.contains("2.4") || v.contains("2G") || v == "2") return Band.GHZ_2_4
            if (v.contains("5G") || v == "5" || v.contains("11A")) return Band.GHZ_5
        }
        return null
    }

    private fun field(p: TunePage, obj: String, inst: Map<String, String>, name: String) = TuneField(p.view, p.tag, obj, inst["_InstID"], name, inst[name] ?: "")

    private fun findKey(inst: Map<String, String>, re: Regex) = inst.keys.firstOrNull { re.matches(it) }

    fun suggest(
        pages: List<TunePage>,
        model: String?, firmware: String?, wanDns: String?,
        scan: List<AccessPoint>, mySsid: String?,
        adminPasswordWeak: Boolean?
    ): List<TuneItem> {
        val out = ArrayList<TuneItem>()
        // --- per-band radio settings ---
        val radios = ArrayList<Triple<TunePage, String, Map<String, String>>>()
        pages.forEach { p -> p.objects.forEach { (obj, list) -> list.forEach { inst -> if (bandOf(inst) != null && "Channel" in inst) radios.add(Triple(p, obj, inst)) } } }
        for (band in listOf(Band.GHZ_2_4, Band.GHZ_5)) {
            val r = radios.firstOrNull { bandOf(it.third) == band }
            val is5 = band == Band.GHZ_5
            if (r == null) {
                out.add(TuneItem(if (is5) TuneKey.CHANNEL_5 else TuneKey.CHANNEL_24, null, status = TuneStatus.UNSUPPORTED))
                continue
            }
            val (p, obj, inst) = r
            out.add(channelItem(band, field(p, obj, inst, "Channel"), scan, mySsid, allowedChannels(inst, band)))
            val wk = findKey(inst, Regex("(?i)bandwidth|channelwidth|ht_?bw|bw"))
            out.add(if (wk == null) TuneItem(if (is5) TuneKey.WIDTH_5 else TuneKey.WIDTH_24, null, status = TuneStatus.UNSUPPORTED)
                else widthItem(band, field(p, obj, inst, wk), scan, mySsid))
            val tk = findKey(inst, Regex("(?i)txpower|transmitpower(level)?|tx_power"))
            out.add(if (tk == null) TuneItem(if (is5) TuneKey.TX_POWER_5 else TuneKey.TX_POWER_24, null, status = TuneStatus.UNSUPPORTED)
                else powerItem(band, field(p, obj, inst, tk)))
        }

        // --- security of each network that is switched on ---
        var sawSsid = false
        val ssidNames = ArrayList<String>()
        // The same network can show on several router pages (a settings page and a status page): list it once, from
        // the settings page, because a status page only shows the value and ignores a change sent to it.
        val seenNet = HashSet<String>()
        val nameCount = HashMap<String, Int>()
        val statusPage = Regex("(?i)status|info|overview|summary")
        pages.sortedBy { if (statusPage.containsMatchIn(it.tag)) 1 else 0 }.forEach { p -> p.objects.forEach { (obj, list) -> list.forEach { inst ->
            val name = inst["ESSID"] ?: inst["SSID"] ?: return@forEach
            if (inst["Enable"] == "0") return@forEach
            if (!seenNet.add(name + "@" + (inst["_InstID"] ?: obj))) return@forEach
            sawSsid = true
            // Two networks with the same name (usually 2.4 and 5 GHz): number the second so they don't look repeated.
            val n = (nameCount[name] ?: 0) + 1; nameCount[name] = n
            val ssid = if (n == 1) name else "$name · $n"
            ssidNames.add(name)
            inst["BeaconType"]?.let { b -> out.add(securityItem(field(p, obj, inst, "BeaconType"), ssid)) }
            findKey(inst, Regex("(?i)(wpa|ieee11i|wpa2)?encryptionmodes?|encrypt(ion)?(type|mode)"))?.let { k ->
                out.add(encryptionItem(field(p, obj, inst, k), ssid))
            }
        } } }
        if (!sawSsid) out.add(TuneItem(TuneKey.SECURITY, null, status = TuneStatus.UNSUPPORTED))

        // --- WPS ---
        val wps = pages.firstNotNullOfOrNull { p -> p.objects.entries.firstNotNullOfOrNull { (obj, list) ->
            list.firstNotNullOfOrNull { inst ->
                val k = findKey(inst, Regex("(?i)wps_?enable")) ?: (if (obj.contains("WPS", true)) findKey(inst, Regex("(?i)enable")) else null)
                k?.let { field(p, obj, inst, it) }
            } } }
        out.add(when {
            wps == null -> TuneItem(TuneKey.WPS, null, status = TuneStatus.UNSUPPORTED)
            wps.value == "1" -> TuneItem(TuneKey.WPS, "1", "0", wps, TuneStatus.CHANGE)
            else -> TuneItem(TuneKey.WPS, wps.value, field = wps, status = TuneStatus.OK)
        })

        // --- band steering: only worth it when both bands share one name ---
        val bs = fields(pages).firstOrNull { Regex("(?i).*(bandsteer|bndstrg|smartconnect).*").matches(it.name) && (it.value == "0" || it.value == "1") }
        val sameName = ssidNames.groupingBy { it }.eachCount().any { it.value >= 2 }
        out.add(when {
            bs == null -> TuneItem(TuneKey.BAND_STEERING, null, status = TuneStatus.UNSUPPORTED)
            bs.value == "0" && sameName -> TuneItem(TuneKey.BAND_STEERING, "0", "1", bs, TuneStatus.CHANGE)
            else -> TuneItem(TuneKey.BAND_STEERING, bs.value, field = bs, status = TuneStatus.OK)
        })

        // --- UPnP ---
        val up = pages.firstNotNullOfOrNull { p -> p.objects.entries.firstNotNullOfOrNull { (obj, list) ->
            list.firstNotNullOfOrNull { inst ->
                val k = findKey(inst, Regex("(?i)upnp_?enable")) ?: (if (obj.contains("UPNP", true)) findKey(inst, Regex("(?i)enable")) else null)
                k?.let { field(p, obj, inst, it) }
            } } }
        out.add(when {
            up == null -> TuneItem(TuneKey.UPNP, null, status = TuneStatus.UNSUPPORTED)
            up.value == "1" -> TuneItem(TuneKey.UPNP, "1", "0", up, TuneStatus.CHANGE, preselect = false)
            else -> TuneItem(TuneKey.UPNP, up.value, field = up, status = TuneStatus.OK)
        })

        // --- router page reachable from the internet (never the provider's own management, TR-069/CWMP) ---
        val remote = fields(pages).filter {
            Regex("(?i).*(wan.*(http|https|telnet|ssh|web)|remote.*(access|manage|mgmt|web)|(http|telnet|ssh|web).*wan).*(enable)?.*").matches(it.name) &&
                !Regex("(?i).*(cwmp|acs|tr069|tr-069|port).*").matches(it.name) && (it.value == "0" || it.value == "1")
        }
        val on = remote.filter { it.value == "1" }
        out.add(when {
            remote.isEmpty() -> TuneItem(TuneKey.REMOTE_ACCESS, null, status = TuneStatus.UNSUPPORTED)
            on.isEmpty() -> TuneItem(TuneKey.REMOTE_ACCESS, "0", status = TuneStatus.OK)
            else -> on.first().let { TuneItem(TuneKey.REMOTE_ACCESS, "1", "0", it, TuneStatus.CHANGE, label = it.name) }
        })
        on.drop(1).forEach { out.add(TuneItem(TuneKey.REMOTE_ACCESS, "1", "0", it, TuneStatus.CHANGE, label = it.name)) }

        // --- advice only ---
        val knownIssue = SecurityCheck.matchFirmware(model, firmware).isNotEmpty()
        out.add(TuneItem(TuneKey.FIRMWARE, firmware, status = if (knownIssue) TuneStatus.INFO else if (firmware == null) TuneStatus.UNSUPPORTED else TuneStatus.OK))
        // DNS handed to your devices by the router's DHCP server, when that page shows it
        val all = fields(pages)
        val dns1 = all.firstOrNull { Regex("(?i)(dnsserver1|dns1|primarydns(server)?|dnsserver_?1|landns1)").matches(it.name) }
            ?: all.firstOrNull { Regex("(?i)dnsservers?").matches(it.name) && it.value.contains(",") }
        val dns2 = dns1?.let { d -> all.firstOrNull { Regex("(?i)(dnsserver2|dns2|secondarydns(server)?|dnsserver_?2|landns2)").matches(it.name) && it.tag == d.tag && it.instId == d.instId } }
        out.add(when {
            dns1 != null -> TuneItem(TuneKey.DNS, listOfNotNull(dns1.value.ifBlank { null }, dns2?.value?.ifBlank { null }).joinToString(", ").ifBlank { wanDns }, field = dns1, alt = dns2, status = TuneStatus.OK)
            wanDns == null -> TuneItem(TuneKey.DNS, null, status = TuneStatus.UNSUPPORTED)
            else -> TuneItem(TuneKey.DNS, wanDns, status = TuneStatus.INFO)
        })
        out.add(TuneItem(TuneKey.ADMIN_PASSWORD, null, status = when (adminPasswordWeak) { true -> TuneStatus.INFO; false -> TuneStatus.OK; null -> TuneStatus.UNSUPPORTED }))
        return out
    }

    /** Channel the phone sees our own network on, for when the router says "auto" (0). */
    private fun liveChannel(scan: List<AccessPoint>, mySsid: String?, band: Band) =
        scan.filter { it.ssid == mySsid && it.band == band }.maxByOrNull { it.rssi }?.channel

    /** 5 GHz channels outside 36-48 are not allowed in every country (Egypt allows none above 64), and a router
     *  quietly keeps its old channel when sent one its country doesn't allow. So use the channels the router itself
     *  lists, and when it lists none, only 36-48, which every country allows. */
    fun allowedChannels(inst: Map<String, String>, band: Band): List<Int> {
        val listKey = inst.keys.firstOrNull { Regex("(?i)possiblechannels?|channellist|availablechannels?|allowedchannels?|supportchannels?|channelsupport|validchannels?").matches(it) }
        val listed = listKey?.let { k -> Regex("\\d+").findAll(inst[k] ?: "").mapNotNull { it.value.toIntOrNull() }.filter { it > 0 }.distinct().toList() }.orEmpty()
        return if (band == Band.GHZ_5) {
            val safe = (if (listed.isNotEmpty()) listed else listOf(36, 40, 44, 48)).filter { it !in DFS }
            safe.ifEmpty { listOf(36, 40, 44, 48) }
        } else listed.ifEmpty { (1..13).toList() }
    }

    fun channelItem(band: Band, f: TuneField, scan: List<AccessPoint>, mySsid: String?, allowed: List<Int> = emptyList()): TuneItem {
        val key = if (band == Band.GHZ_5) TuneKey.CHANNEL_5 else TuneKey.CHANNEL_24
        val ok = allowed.map { it.toString() }.ifEmpty { null }
        val cur = f.value.toIntOrNull() ?: return TuneItem(key, f.value, field = f, status = TuneStatus.INFO, allowed = ok)
        val effective = if (cur == 0) liveChannel(scan, mySsid, band) else cur
        if (scan.none { it.band == band && it.ssid != mySsid }) return TuneItem(key, f.value, field = f, status = TuneStatus.OK, allowed = ok)
        val rep = ChannelAnalyzer.analyze(scan, mySsid, band, effective)
        // on 5 GHz stay off radar (DFS) channels: some phones and TVs don't see them and the router may jump away;
        // and only suggest channels the router can take
        val pool = rep.scores.filter { (band != Band.GHZ_5 || it.channel !in DFS) && (allowed.isEmpty() || it.channel in allowed) }
        val best = pool.minByOrNull { it.score } ?: return TuneItem(key, f.value, field = f, status = TuneStatus.OK, allowed = ok)
        val curScore = effective?.let { e -> rep.scores.firstOrNull { it.channel == e }?.score }
        val gain = curScore?.let { ChannelAnalyzer.congestionPercent(it) - ChannelAnalyzer.congestionPercent(best.score) } ?: 0
        val label = curScore?.let { ChannelAnalyzer.congestionPercent(it).toString() }
        return if (effective != null && best.channel != effective && gain >= 20)
            TuneItem(key, f.value, best.channel.toString(), f, TuneStatus.CHANGE, label = label, allowed = ok)
        else TuneItem(key, f.value, field = f, status = TuneStatus.OK, label = label, allowed = ok)
    }

    fun widthItem(band: Band, f: TuneField, scan: List<AccessPoint>, mySsid: String?): TuneItem {
        val key = if (band == Band.GHZ_5) TuneKey.WIDTH_5 else TuneKey.WIDTH_24
        val v = f.value
        // only values written in MHz can be rewritten safely; number codes differ between firmwares
        val mhz = Regex("(\\d+)\\s*M").find(v)?.groupValues?.get(1)?.toIntOrNull()
        val auto = v.contains("auto", true) || v.contains("/")
        if (mhz == null && !auto) return TuneItem(key, v, field = f, status = if (v.isBlank()) TuneStatus.UNSUPPORTED else TuneStatus.INFO)
        val unit = if (Regex("\\d+MHz").containsMatchIn(v)) "MHz" else if (v.contains("M ")) " MHz" else "MHz"
        return if (band == Band.GHZ_2_4) {
            // 40 MHz on 2.4 GHz overlaps almost every neighbour; 20 MHz is steadier in a building
            val crowded = scan.count { it.band == Band.GHZ_2_4 && it.ssid != mySsid } >= 3
            if (crowded && (auto || (mhz ?: 0) > 20)) TuneItem(key, v, "20$unit", f, TuneStatus.CHANGE) else TuneItem(key, v, field = f, status = TuneStatus.OK)
        } else {
            if (!auto && (mhz ?: 0) in 1..40) TuneItem(key, v, "80$unit", f, TuneStatus.CHANGE) else TuneItem(key, v, field = f, status = TuneStatus.OK)
        }
    }

    fun powerItem(band: Band, f: TuneField): TuneItem {
        val key = if (band == Band.GHZ_5) TuneKey.TX_POWER_5 else TuneKey.TX_POWER_24
        val v = f.value
        val n = v.trim().removeSuffix("%").toIntOrNull()
        return when {
            n != null && n in 1..99 -> TuneItem(key, v, "100", f, TuneStatus.CHANGE)
            n != null -> TuneItem(key, v, field = f, status = TuneStatus.OK)
            v.equals("low", true) || v.equals("medium", true) -> TuneItem(key, v, if (v[0].isUpperCase()) "High" else "high", f, TuneStatus.CHANGE)
            else -> TuneItem(key, v, field = f, status = if (v.equals("high", true)) TuneStatus.OK else TuneStatus.INFO)
        }
    }

    fun securityItem(f: TuneField, ssid: String): TuneItem = when (f.value) {
        // open or WEP: needs a new password, which only the user sets
        "None", "Basic" -> TuneItem(TuneKey.SECURITY, f.value, field = f, status = TuneStatus.INFO, label = ssid)
        "WPA", "WPAand11i" -> TuneItem(TuneKey.SECURITY, f.value, "11i", f, TuneStatus.CHANGE, label = ssid)
        else -> TuneItem(TuneKey.SECURITY, f.value, field = f, status = TuneStatus.OK, label = ssid)
    }

    fun encryptionItem(f: TuneField, ssid: String): TuneItem {
        val v = f.value
        if (!v.contains("TKIP", true)) return TuneItem(TuneKey.ENCRYPTION, v, field = f, status = TuneStatus.OK, label = ssid)
        val aes = when {
            v.contains("Encryption") -> "AESEncryption"
            v.contains("+") || v.contains("TKIPAES", true) -> "AES"
            else -> v.replace(Regex("(?i)tkip(and|\\+|/)?"), "").ifBlank { "AES" }
        }
        return TuneItem(TuneKey.ENCRYPTION, v, aes, f, TuneStatus.CHANGE, label = ssid)
    }

    /** After writing: true when the router now holds the new value. */
    fun confirmed(after: List<TunePage>, f: TuneField, value: String) = fields(after).any { it.sameSpot(f) && it.value == value }
}
