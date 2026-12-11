package com.elgamal.wifimanager.net

/** Wi-Fi password strength, tuned for common habits (phone numbers, 12345678, the network name...). */
object PasswordCheck {
    enum class Strength { VERY_WEAK, WEAK, OK, STRONG }

    data class Report(val strength: Strength, val reasons: List<Reason>)

    enum class Reason { TOO_SHORT, ONLY_DIGITS, PHONE_NUMBER, COMMON, CONTAINS_SSID, REPEATED, NO_MIX }

    private val common = setOf(
        "12345678", "123456789", "1234567890", "password", "password1", "00000000", "11111111", "88888888",
        "87654321", "qwertyui", "qwerty123", "iloveyou", "admin123", "abcd1234", "1q2w3e4r", "asdfghjk",
        "abc12345", "welcome1", "internet", "wifi1234", "zxcvbnm1", "aaaaaaaa", "123123123", "11223344"
    )

    fun check(password: String, ssid: String? = null): Report {
        val r = ArrayList<Reason>()
        val p = password
        if (p.length < 10) r.add(Reason.TOO_SHORT)
        if (p.all { it.isDigit() }) r.add(Reason.ONLY_DIGITS)
        if (Regex("^(\\+?2)?01[0125][0-9]{8}$").matches(p)) r.add(Reason.PHONE_NUMBER)
        if (p.lowercase() in common) r.add(Reason.COMMON)
        if (!ssid.isNullOrBlank() && ssid.length >= 3 && p.lowercase().contains(ssid.lowercase())) r.add(Reason.CONTAINS_SSID)
        if (p.toSet().size <= 3) r.add(Reason.REPEATED)
        val classes = listOf(p.any { it.isLowerCase() }, p.any { it.isUpperCase() }, p.any { it.isDigit() }, p.any { !it.isLetterOrDigit() }).count { it }
        if (classes < 3) r.add(Reason.NO_MIX)
        val s = when {
            Reason.COMMON in r || Reason.PHONE_NUMBER in r || Reason.REPEATED in r || p.length < 8 -> Strength.VERY_WEAK
            Reason.ONLY_DIGITS in r || Reason.CONTAINS_SSID in r || (Reason.TOO_SHORT in r && Reason.NO_MIX in r) -> Strength.WEAK
            p.length >= 14 && classes >= 3 -> Strength.STRONG
            else -> Strength.OK
        }
        return Report(s, r)
    }

    fun generate(length: Int = 14): String {
        val chars = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789@#%+=!"
        val rnd = java.security.SecureRandom()
        // STRONG needs 14+ characters; shorter passwords only need to reach OK. Bounded, so it can never hang.
        val want = if (length >= 14) Strength.STRONG else Strength.OK
        var s = ""
        repeat(500) {
            s = (0 until length).map { chars[rnd.nextInt(chars.length)] }.joinToString("")
            if (check(s).strength.ordinal >= want.ordinal) return s
        }
        return s
    }
}
