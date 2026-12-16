package com.elgamal.wifimanager.router

enum class Capability {
    DEVICES, WIFI_READ, WIFI_WRITE, GUEST, BLOCK, PAUSE, QOS, DEVICE_USAGE,
    WAN_INFO, REBOOT, FACTORY_RESET, CHANNEL_WRITE, FIRMWARE_INFO, PAGE_ASSISTANT
}

enum class Conn { WIFI_24, WIFI_5, WIFI, LAN, UNKNOWN }

data class RouterDevice(
    val mac: String,
    val ip: String?,
    val name: String?,
    val conn: Conn = Conn.UNKNOWN,
    val active: Boolean = true,
    val rxBytes: Long? = null,
    val txBytes: Long? = null,
    val blocked: Boolean? = null,
    val ssid: String? = null
)

data class WifiConfig(
    val id: String,
    val band: String,
    val ssid: String,
    val password: String?,
    val hidden: Boolean?,
    val channel: Int?,
    val security: String?,
    val enabled: Boolean?,
    val isGuest: Boolean = false
)

data class WanInfo(val ip: String?, val status: String?, val type: String?, val uptimeSec: Long?, val dns: String?, val rxBytes: Long? = null, val txBytes: Long? = null)

data class RouterInfo(val model: String?, val firmware: String?, val hardware: String?)

enum class FailReason { WRONG_PASSWORD, LOCKED, OTHER_USER, UNREACHABLE, UNKNOWN_FIRMWARE, SESSION_EXPIRED, NOT_SUPPORTED, HTTP_ERROR, CANCELLED, LOGIN_NOT_CONFIRMED, TLS_ERROR }

class RouterException(val reason: FailReason, val detail: String? = null, val lockSeconds: Int? = null) :
    Exception("$reason${detail?.let { ": $it" } ?: ""}")

/** Every step of a login or request, so the user can copy a clear report when something fails. */
class AttemptLog {
    data class Entry(val time: Long, val step: String, val ok: Boolean, val detail: String?)

    private val list = ArrayList<Entry>()
    val entries: List<Entry> get() = synchronized(list) { list.toList() }

    fun add(step: String, ok: Boolean, detail: String? = null) {
        synchronized(list) {
            list.add(Entry(System.currentTimeMillis(), step, ok, detail?.let { Redactor.redactText(it).take(300) }))
            if (list.size > 300) list.removeAt(0)
        }
    }

    fun clear() = synchronized(list) { list.clear() }

    fun report(header: String): String {
        val f = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US)
        return buildString {
            appendLine(header)
            entries.forEach { e -> appendLine("${f.format(java.util.Date(e.time))} ${if (e.ok) "OK " else "ERR"} ${e.step}${e.detail?.let { " | $it" } ?: ""}") }
        }
    }
}

/** Common interface for every router family. Anything not overridden reports NOT_SUPPORTED. */
interface RouterAdapter {
    val kind: RouterKind
    val capabilities: Set<Capability>
    val log: AttemptLog
    val loggedIn: Boolean

    suspend fun login(username: String, password: String)
    suspend fun logout() {}
    /** A light read that keeps the router from closing an idle session. True if the session is still open. */
    suspend fun keepAlive(): Boolean = loggedIn
    suspend fun info(): RouterInfo = RouterInfo(null, null, null)
    suspend fun devices(): List<RouterDevice> = unsupported()
    suspend fun wifi(): List<WifiConfig> = unsupported()
    suspend fun setWifi(id: String, ssid: String?, password: String?, hidden: Boolean?, channel: Int?, enabled: Boolean? = null): Unit = unsupported()
    suspend fun setBlocked(mac: String, name: String?, blocked: Boolean): Unit = unsupported()
    /** MAC addresses the router currently blocks (empty when it can't say). */
    suspend fun blockedMacs(): Set<String> = emptySet()
    suspend fun setPriority(mac: String, high: Boolean): Unit = unsupported()
    suspend fun wan(): WanInfo = unsupported()
    suspend fun reboot(): Unit = unsupported()
    suspend fun factoryReset(): Unit = unsupported()
    /** Pages the settings optimizer reads (Wi-Fi radio, security, WPS, UPnP, remote access). */
    suspend fun tunePages(): List<TunePage> = unsupported()
    /** Writes values back to where [TuneField] was read, the way the router's own page does. */
    suspend fun writeFields(changes: List<Pair<TuneField, String>>): Unit = unsupported()
    /** Raw pages for the diagnostic export. Redacted by the caller before saving. */
    suspend fun dumpPages(): Map<String, String> = emptyMap()
    /** Finds this router's own settings pages by itself, through the signed-in session. Returns how many new pages it found. */
    suspend fun discoverPages(): Int = 0
    /** Every page of the router's own settings and status that this account can read, with the boxes the page offers. */
    suspend fun allSettings(): List<SettingsPage> = unsupported()
    /** Reads one page again (after a change). */
    suspend fun readSettingsPage(view: String, tag: String): SettingsPage? = null
    /** null = not known yet; false = this router has no page the app can use to cut a device off. */
    val blockSupport: Boolean? get() = Capability.BLOCK in capabilities
}

fun unsupported(): Nothing = throw RouterException(FailReason.NOT_SUPPORTED)

enum class RouterKind { ZTE_H188A, ZTE_GENERIC, TR064, OPENWRT, GENERIC }

/** Removes passwords, keys, tokens and cookies from text before it is shown, logged or exported. */
object Redactor {
    private val keyWords = listOf(
        "password", "passwd", "pass", "pwd", "psk", "keypassphrase", "presharedkey", "wepkey", "key",
        "token", "sessiontoken", "_sessiontoken", "cookie", "secret", "pin", "wpakey", "authkey", "x_xsrf_token"
    )
    private val xmlPara = Regex("(<ParaName>([^<]*)</ParaName>\\s*<ParaValue>)([^<]*)(</ParaValue>)", RegexOption.IGNORE_CASE)
    private val kv = Regex("(?i)([\"']?([A-Za-z_]*(?:pass|psk|key|token|secret|cookie|pin)[A-Za-z_0-9]*)[\"']?\\s*[:=]\\s*[\"']?)([^\"'&,;<>\\s}]+)")
    private val inputVal = Regex("(?i)(<input[^>]*type=[\"']?password[^>]*value=[\"'])([^\"']*)")

    fun redactText(s: String): String {
        var out = xmlPara.replace(s) { m ->
            val name = m.groupValues[2].lowercase()
            if (keyWords.any { name.contains(it) }) m.groupValues[1] + "***" + m.groupValues[4] else m.value
        }
        out = kv.replace(out) { m -> m.groupValues[1] + "***" }
        out = inputVal.replace(out) { m -> m.groupValues[1] + "***" }
        return out
    }
}


/** One box on the router's own page: its kind and, for a list, the values the router itself offers (value, label). */
data class FormBox(val type: String, val options: List<Pair<String, String>> = emptyList())

/** A router page as the app shows it in «كل إعدادات الراوتر». [boxes] are the values the router's page lets you change. */
data class SettingsPage(val view: String, val tag: String, val objects: Map<String, List<Map<String, String>>>, val boxes: Map<String, FormBox>)
