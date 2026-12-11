package com.elgamal.wifimanager.core

/** What could be read from the sticker on the back of a router. Every field may be missing or misread. */
data class LabelInfo(
    val username: String? = null,
    val password: String? = null,
    val ssid: String? = null,
    val wifiKey: String? = null,
    val address: String? = null
) {
    val isEmpty get() = username == null && password == null && ssid == null && wifiKey == null && address == null
}

/**
 * Reads router login details from text recognised on a router sticker (OCR lines) and any QR codes on it.
 * Pure Kotlin so it can be unit tested.
 */
object LabelParser {
    private enum class Kind { USER, PASS, SSID, WIFI_KEY }

    // Longest first, so "Wireless Password" wins over "Password".
    private val keys: List<Pair<String, Kind>> = listOf(
        "wireless network name" to Kind.SSID, "wlan network name" to Kind.SSID, "network name" to Kind.SSID,
        "wifi name" to Kind.SSID, "wi-fi name" to Kind.SSID, "wlan name" to Kind.SSID, "ssid-5g" to Kind.SSID,
        "ssid" to Kind.SSID, "اسم الشبكة" to Kind.SSID,
        "wireless password/pin" to Kind.WIFI_KEY, "wireless password" to Kind.WIFI_KEY, "wireless key" to Kind.WIFI_KEY,
        "wlan password" to Kind.WIFI_KEY, "wlan key" to Kind.WIFI_KEY, "wifi password" to Kind.WIFI_KEY,
        "wi-fi password" to Kind.WIFI_KEY, "wifi key" to Kind.WIFI_KEY, "wi-fi key" to Kind.WIFI_KEY,
        "wpa key" to Kind.WIFI_KEY, "wpa2 key" to Kind.WIFI_KEY, "wpa-psk" to Kind.WIFI_KEY, "network key" to Kind.WIFI_KEY,
        "psk" to Kind.WIFI_KEY, "كلمة سر الواي فاي" to Kind.WIFI_KEY, "key" to Kind.WIFI_KEY,
        // "Admin Password" etc. are caught by "password"; listing them would swallow a value like "admin".
        "password" to Kind.PASS, "passwd" to Kind.PASS, "pwd" to Kind.PASS,
        "كلمة المرور" to Kind.PASS, "كلمة السر" to Kind.PASS,
        "login username" to Kind.USER, "user name" to Kind.USER, "username" to Kind.USER, "login name" to Kind.USER,
        "user" to Kind.USER, "اسم المستخدم" to Kind.USER
    ).sortedByDescending { it.first.length }

    private val keyRegex = Regex(
        keys.joinToString("|") { "(?<![\\p{L}\\p{N}])" + Regex.escape(it.first) + "(?![\\p{L}\\p{N}])" },
        RegexOption.IGNORE_CASE
    )
    private val ipRegex = Regex("""\b(?:https?://)?((?:\d{1,3}\.){3}\d{1,3})\b""")
    private val separators = " \t:：=-–|>()".toSet()

    fun parse(lines: List<String>, qrCodes: List<String> = emptyList()): LabelInfo {
        var info = LabelInfo()
        // A Wi-Fi QR code is exact, so it wins over OCR for the network name and key.
        qrCodes.firstNotNullOfOrNull { parseWifiQr(it) }?.let { (s, k) -> info = info.copy(ssid = s, wifiKey = k) }

        val clean = lines.map { it.replace(' ', ' ').trim() }.filter { it.isNotEmpty() }
        for ((i, line) in clean.withIndex()) {
            val matches = keyRegex.findAll(line).toList()
            for ((j, m) in matches.withIndex()) {
                val kind = keys.first { it.first.equals(m.value, ignoreCase = true) }.second
                val end = if (j + 1 < matches.size) matches[j + 1].range.first else line.length
                var value = line.substring(m.range.last + 1, end).trimStart { it in separators }.trim()
                if (value.isEmpty() && j == matches.lastIndex) {
                    // The value is often recognised as the next line.
                    val next = clean.getOrNull(i + 1)
                    if (next != null && keyRegex.find(next)?.range?.first != 0) value = next.trim()
                }
                value = cleanValue(value, kind) ?: continue
                info = when (kind) {
                    Kind.USER -> if (info.username == null) info.copy(username = value) else info
                    Kind.PASS -> if (info.password == null) info.copy(password = value) else info
                    Kind.SSID -> if (info.ssid == null) info.copy(ssid = value) else info
                    Kind.WIFI_KEY -> if (info.wifiKey == null) info.copy(wifiKey = value) else info
                }
            }
            if (info.address == null) ipRegex.find(line)?.let { ip ->
                val a = ip.groupValues[1]
                if (a.split('.').all { it.toInt() in 0..255 }) info = info.copy(address = a)
            }
        }
        return info
    }

    private fun cleanValue(raw: String, kind: Kind): String? {
        var v = raw.trim().trim('"', '\'', '«', '»', '(', ')', '[', ']')
        if (v.startsWith("(") || v.isEmpty()) return null
        // Passwords and user names have no spaces; OCR often glues the next word on.
        if (kind != Kind.SSID) v = v.split(' ').first()
        v = v.trimEnd(',', ';', '.')
        if (v.length < 2 || v.length > 64) return null
        if (keyRegex.matches(v)) return null
        return v
    }

    /** WIFI:T:WPA;S:name;P:pass;; with \ escapes. Returns (ssid, key). */
    fun parseWifiQr(text: String): Pair<String, String?>? {
        if (!text.startsWith("WIFI:", ignoreCase = true)) return null
        val fields = HashMap<Char, String>()
        var i = 5
        val body = text
        while (i < body.length) {
            if (body[i] == ';') { i++; continue }
            if (i + 1 >= body.length || body[i + 1] != ':') break
            val k = body[i].uppercaseChar(); i += 2
            val sb = StringBuilder()
            while (i < body.length && body[i] != ';') {
                if (body[i] == '\\' && i + 1 < body.length) { sb.append(body[i + 1]); i += 2 } else { sb.append(body[i]); i++ }
            }
            fields[k] = sb.toString()
        }
        val s = fields['S']?.takeIf { it.isNotEmpty() } ?: return null
        return s to fields['P']?.takeIf { it.isNotEmpty() }
    }
}
