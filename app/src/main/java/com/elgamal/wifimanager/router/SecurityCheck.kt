package com.elgamal.wifimanager.router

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
