@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.elgamal.wifimanager.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.elgamal.wifimanager.core.Mac
import com.elgamal.wifimanager.data.UsageToday
import com.elgamal.wifimanager.router.SettingsPage
import com.elgamal.wifimanager.router.TuneField
import com.elgamal.wifimanager.router.TuneItem
import com.elgamal.wifimanager.router.TuneStatus
import com.elgamal.wifimanager.ui.AppCard
import com.elgamal.wifimanager.ui.InfoRow
import com.elgamal.wifimanager.ui.MainViewModel
import com.elgamal.wifimanager.ui.SecondaryButton
import com.elgamal.wifimanager.ui.SubScreen
import com.elgamal.wifimanager.ui.formatBytes
import com.elgamal.wifimanager.ui.t
import com.elgamal.wifimanager.ui.theme.Danger
import com.elgamal.wifimanager.ui.theme.Good
import com.elgamal.wifimanager.ui.theme.Warn

private val SECRET = Regex("(?i)pass|psk|key|secret|pwd|wepkey|token")
private val RISKY_PAGE = Regex("(?i)wan|internet|lan|dhcp|ppp|vlan|bridge|route|tr069|acs")
private val SESSION_TIME = Regex("(?i)(session|login|web|admin|idle|logout).*(time|timeout)|timeout")

/** A readable Arabic name for a router page, from words in its file name. */
private fun pageTitle(tag: String): String {
    val n = tag.lowercase()
    val name = listOf(
        Regex("wlan.*(basic|onoff)") to "الواي فاي: التشغيل والأساسي",
        Regex("wlan.*(adv|advance)") to "الواي فاي: إعدادات متقدمة",
        Regex("wlan.*(ssid|secur|encry)") to "الواي فاي: الشبكات والحماية",
        Regex("wps") to "WPS",
        Regex("wlan.*(mac|acl)|macfilter|filtermac") to "حظر الأجهزة (فلتر MAC)",
        Regex("wlan") to "الواي فاي",
        Regex("dhcp|lan") to "الشبكة الداخلية (LAN و DHCP)",
        Regex("ipv6") to "IPv6",
        Regex("dns") to "DNS",
        Regex("upnp") to "UPnP",
        Regex("ddns") to "DDNS",
        Regex("portforward|virtual|nat|dmz|porttrig") to "فتح البورتات و DMZ",
        Regex("firewall|filter|urlfilter|attack") to "الحماية (Firewall)",
        Regex("qos") to "جودة الخدمة (QoS)",
        Regex("route") to "التوجيه",
        Regex("time|ntp") to "الوقت",
        Regex("remote|accessctrl|servicectrl|service") to "الدخول على صفحة الراوتر",
        Regex("usb|samba|storage|dlna|ftp") to "USB والملفات",
        Regex("voip|sip|phone") to "التليفون الأرضي",
        Regex("wan|internet|ppp") to "الإنترنت (WAN)",
        Regex("devmgr|device|mgr") to "إدارة الراوتر",
        Regex("statu|info") to "حالة الراوتر",
    ).firstOrNull { it.first.containsMatchIn(n) }?.second ?: "صفحة"
    val raw = tag.removeSuffix(".lua").removeSuffix("_lua").replace('_', ' ')
    return "$name · $raw"
}

private fun fieldTitle(name: String): String? = when (name.lowercase()) {
    "enable", "enabled" -> "مفعّل"
    "ssid", "essid" -> "اسم الشبكة"
    "channel" -> "القناة"
    "bandwidth", "channelwidth" -> "عرض القناة"
    "beaconinterval" -> "فترة الإشارة"
    "txpower", "transmitpower" -> "قوة الإرسال"
    "beacontype", "authmode" -> "نوع الحماية"
    "wpaencryptionmodes", "encryptionmode" -> "التشفير"
    "ssidhide", "hidessid" -> "إخفاء اسم الشبكة"
    "maxuserno", "maxassoc", "maxclients" -> "أقصى عدد أجهزة"
    "dnsserver1", "dns1" -> "DNS الأول"
    "dnsserver2", "dns2" -> "DNS التاني"
    "macaddress" -> "عنوان MAC"
    "ipaddress" -> "عنوان IP"
    "subnetmask" -> "قناع الشبكة"
    "minaddress" -> "أول عنوان يتوزّع"
    "maxaddress" -> "آخر عنوان يتوزّع"
    "leasetime" -> "مدة العنوان"
    "name" -> "الاسم"
    else -> null
}

private data class Pick(val page: SettingsPage, val obj: String, val inst: String?, val name: String, val current: String, val title: String)

@Composable
fun AllSettingsScreen(vm: MainViewModel, back: () -> Unit) {
    val st by vm.allSettings.collectAsState()
    LaunchedEffect(Unit) { if (!st.loaded && !st.busy) vm.loadAllSettings() }
    var query by remember { mutableStateOf("") }
    var open by remember { mutableStateOf(setOf<String>()) }
    var editing by remember { mutableStateOf<Pick?>(null) }
    var confirm by remember { mutableStateOf<Pair<Pick, String>?>(null) }
    SubScreen(t("كل إعدادات الراوتر", "Every router setting"), back, actions = {
        IconButton(onClick = { vm.loadAllSettings() }, enabled = !st.busy) { Icon(Icons.Filled.Refresh, t("اقرا تاني", "Read again")) }
    }) {
        AppCard {
            Text(t("قريت كل صفحة الراوتر بيدّيها للتطبيق. القراية مش بتغيّر أي حاجة. القيمة بتتغيّر بس لما تضغط عليها وتختار وتوافق، وبعدها بقرا الراوتر تاني عشان أتأكد إنه نفّذ.",
                "Every page the router gives the app, read only. A value changes only when you tap it, pick and confirm; then I read the router again to make sure it applied."),
                style = MaterialTheme.typography.bodySmall)
            if (st.busy) { Spacer(Modifier.height(6.dp)); LinearProgressIndicator(Modifier.fillMaxWidth()); Text(t("بقرا صفحات الراوتر...", "Reading router pages..."), style = MaterialTheme.typography.bodySmall) }
            st.error?.let { Text(it, color = Danger) }
            st.msg?.let { (ok, m) -> Text(m, color = if (ok) Good else Danger, fontWeight = FontWeight.SemiBold) }
            if (st.writing != null) Text(t("بغيّرها وبتأكد من الراوتر...", "Changing it and checking the router..."), color = Warn)
            OutlinedTextField(query, { query = it }, label = { Text(t("دوّر على إعداد", "Search a setting")) }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
        }
        val q = query.trim().lowercase()
        if (st.loaded && st.pages.isEmpty() && !st.busy) AppCard { Text(t("الراوتر ما ادّاش صفحات. ادخل للراوتر من شاشة الراوتر واضغط اقرا تاني.", "The router gave no pages. Sign in on the Router screen and read again.")) }
        st.pages.sortedBy { pageTitle(it.tag) }.forEach { page ->
            val title = pageTitle(page.tag)
            val rows = page.objects.flatMap { (obj, list) -> list.flatMap { inst -> inst.filterKeys { !it.startsWith("_") }.map { (k, v) -> Triple(obj, inst["_InstID"], k to v) } } }
            val shown = if (q.isEmpty() || title.lowercase().contains(q)) rows
                else rows.filter { (_, _, kv) -> kv.first.lowercase().contains(q) || kv.second.lowercase().contains(q) || (fieldTitle(kv.first)?.contains(q) == true) }
            if (shown.isEmpty()) return@forEach
            val key = page.view + "|" + page.tag
            val isOpen = key in open || q.isNotEmpty()
            AppCard(onClick = { open = if (key in open) open - key else open + key }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(title, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    Text(if (isOpen) "▲" else "▼ ${shown.size}", style = MaterialTheme.typography.bodySmall)
                }
                if (isOpen) {
                    var lastInst: String? = "\u0000"
                    shown.forEach { (obj, inst, kv) ->
                        val (name, value) = kv
                        val instTag = "$obj/$inst"
                        if (instTag != lastInst && page.objects[obj].orEmpty().size > 1) {
                            Text(t("— عنصر ${inst ?: ""}", "— item ${inst ?: ""}"), Modifier.padding(top = 6.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        }
                        lastInst = instTag
                        SettingRow(vm, st.tune, page, obj, inst, name, value, busy = st.writing != null) { editing = it }
                    }
                }
            }
        }
    }
    editing?.let { p ->
        val box = p.page.boxes[p.name]
        val sugg = suggestionFor(vm.allSettings.value.tune, p.page, p.obj, p.inst, p.name, p.current)
        var text by remember(p) { mutableStateOf(p.current) }
        AlertDialog(onDismissRequest = { editing = null },
            title = { Text(p.title) },
            text = {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                    Text(t("دلوقتي: ", "Now: ") + optionLabel(box?.options, p.current), style = MaterialTheme.typography.bodySmall)
                    sugg?.let { Text(t("المقترح: ", "Suggested: ") + optionLabel(box?.options, it.first) + " · " + it.second, color = Good, style = MaterialTheme.typography.bodySmall) }
                    Spacer(Modifier.height(6.dp))
                    val opts = box?.options.orEmpty().ifEmpty { if (box?.type == "checkbox") listOf("1" to t("شغّال", "On"), "0" to t("مقفول", "Off")) else emptyList() }
                    if (opts.isNotEmpty()) opts.forEach { (v, label) ->
                        Row(Modifier.fillMaxWidth().clickable { text = v }, verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = text == v, onClick = { text = v })
                            Text(label + (if (v == sugg?.first) t("  (مقترح)", "  (suggested)") else ""))
                        }
                    } else OutlinedTextField(text, { text = it }, singleLine = true, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = { TextButton(enabled = text != p.current, onClick = { confirm = p to text; editing = null }) { Text(t("كمّل", "Next")) } },
            dismissButton = { TextButton(onClick = { editing = null }) { Text(t("إلغاء", "Cancel")) } })
    }
    confirm?.let { (p, v) ->
        val box = p.page.boxes[p.name]
        AlertDialog(onDismissRequest = { confirm = null },
            title = { Text(t("أغيّرها؟", "Change it?")) },
            text = {
                Column {
                    Text("${p.title}: ${optionLabel(box?.options, p.current)} ← ${optionLabel(box?.options, v)}")
                    if (RISKY_PAGE.containsMatchIn(p.page.tag)) Text(t("الصفحة دي خاصة بالإنترنت أو الشبكة الداخلية، وتغييرها ممكن يقطع النت. القيمة القديمة محفوظة وتقدر ترجّعها من «رجّع زي ما كان».",
                        "This page is about the internet or local network, and changing it can cut the internet. The old value is saved; «Restore» puts it back."), color = Warn, style = MaterialTheme.typography.bodySmall)
                    else Text(t("القيمة القديمة محفوظة وتقدر ترجّعها من «رجّع زي ما كان» في شاشة الراوتر.", "The old value is saved; «Restore» on the Router screen puts it back."), style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = { TextButton(onClick = { vm.writeSetting(p.page, p.obj, p.inst, p.name, p.current, v, p.title); confirm = null }) { Text(t("غيّرها", "Change")) } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text(t("إلغاء", "Cancel")) } })
    }
}

private fun optionLabel(opts: List<Pair<String, String>>?, v: String): String =
    opts?.firstOrNull { it.first == v }?.second?.takeIf { it != v }?.let { "$it ($v)" } ?: v.ifEmpty { "—" }

/**
 * A better value for one field, only from what this router itself offers there (its own list of choices,
 * or the values it lists as allowed), with the reason. Null when there is nothing to suggest.
 */
@Composable
private fun suggestionFor(tune: List<TuneItem>, page: SettingsPage, obj: String, inst: String?, name: String, current: String): Pair<String, String>? {
    val box = page.boxes[name] ?: return null
    val offered = box.options.map { it.first }.ifEmpty { if (box.type == "checkbox") listOf("0", "1") else emptyList() }
    val here = TuneField(page.view, page.tag, obj, inst, name, current)
    tune.firstOrNull { it.field?.sameSpot(here) == true }?.let { item ->
        if (item.status != TuneStatus.CHANGE) return null
        val s = item.suggested ?: return null
        val ok = s in offered || (offered.isEmpty() && item.allowed?.contains(s) == true)
        return if (ok && s != current) s to tuneReason(item) else null
    }
    // the router's own longest choice for how long it keeps the page signed in, so the session doesn't drop
    if (SESSION_TIME.containsMatchIn(name) && box.options.isNotEmpty()) {
        val best = box.options.mapNotNull { (v, _) -> v.toLongOrNull()?.let { v to it } }.filter { it.second > 0 }.maxByOrNull { it.second }?.first
        if (best != null && best != current) return best to t("أطول مدة الراوتر بيسمح بيها، عشان الجلسة ما تقفلش بسرعة.", "The longest time the router allows, so the session doesn't close quickly.")
    }
    return null
}

@Composable
private fun SettingRow(vm: MainViewModel, tune: List<TuneItem>, page: SettingsPage, obj: String, inst: String?, name: String, value: String, busy: Boolean, onEdit: (Pick) -> Unit) {
    val secret = SECRET.containsMatchIn(name)
    val box = page.boxes[name]
    val editable = !secret && box != null && box.type != "password"
    val title = fieldTitle(name)?.let { "$it ($name)" } ?: name
    val shownValue = if (secret) "••••" else optionLabel(box?.options, value)
    val sugg = if (editable) suggestionFor(tune, page, obj, inst, name, value) else null
    val done = tune.firstOrNull { it.field?.sameSpot(TuneField(page.view, page.tag, obj, inst, name, value)) == true && it.status == TuneStatus.OK }
    Column(Modifier.fillMaxWidth().let { if (editable && !busy) it.clickable { onEdit(Pick(page, obj, inst, name, value, title)) } else it }.padding(vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.width(8.dp))
            Text(shownValue + if (editable) " ✏️" else "", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodySmall)
        }
        sugg?.let { (v, why) -> Text(t("مقترح: ", "Suggested: ") + optionLabel(box?.options, v) + " · " + why, color = Good, style = MaterialTheme.typography.labelSmall) }
        if (sugg == null && done != null) Text(t("مظبوطة", "Fine"), color = Good, style = MaterialTheme.typography.labelSmall)
    }
}

/** How much internet each device used today, from the router's own counter for each device. */
@Composable
fun UsageTodayScreen(vm: MainViewModel, back: () -> Unit) {
    val ctx = LocalContext.current
    val router by vm.router.collectAsState()
    val known by vm.store.devices.collectAsState()
    var tick by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) { while (true) { vm.pollRouterDevices().join(); tick++; kotlinx.coroutines.delay(30_000) } }
    val rows = remember(tick, router.devices) { UsageToday.rows(ctx) }
    fun nameOf(mac: String): String {
        val m = Mac.normalize(mac)
        val k = known.firstOrNull { it.key == m || Mac.normalize(it.mac) == m }
        val rd = router.devices.firstOrNull { Mac.normalize(it.mac) == m }
        return k?.customName ?: rd?.name ?: k?.mac ?: rd?.ip ?: mac
    }
    SubScreen(t("استهلاك كل جهاز النهارده", "Each device's use today"), back) {
        AppCard {
            Text(t("الأرقام دي من عدّاد الراوتر نفسه لكل جهاز. التطبيق بيقرا العدّاد وهو مفتوح وكمان كل شوية في الخلفية، وبيجمع اللي زاد من الصبح.",
                "These numbers come from the router's own counter per device. The app reads it while open and every so often in the background, adding up what grew since the morning."),
                style = MaterialTheme.typography.bodySmall)
            if (router.loggedIn.not()) Text(t("ادخل للراوتر من شاشة الراوتر عشان الأرقام تتحدّث.", "Sign in on the Router screen so the numbers update."), color = Warn, style = MaterialTheme.typography.bodySmall)
        }
        if (rows.isEmpty()) AppCard { Text(t("لسه مفيش أرقام. سيب الشاشة دي مفتوحة دقيقة وأنت داخل على الراوتر.", "No numbers yet. Keep this screen open for a minute while signed in to the router.")) }
        else AppCard {
            rows.forEach { r -> InfoRow(nameOf(r.mac), t("النهارده ${formatBytes(r.today)} · من ساعة ما اتوصّل ${formatBytes(r.sinceConnect)}", "Today ${formatBytes(r.today)} · since connect ${formatBytes(r.sinceConnect)}")) }
            Spacer(Modifier.height(6.dp))
            Text(t("«النهارده» بيبدأ يتحسب من أول مرة التطبيق قرا الجهاز النهارده. لو الجهاز فصل ورجع قبل ما التطبيق يقرا، الجزء ده ممكن ما يتحسبش.",
                "\"Today\" counts from the first time the app read the device today. If the device dropped and rejoined between reads, that part may be missed."),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        SecondaryButton(t("حدّث دلوقتي", "Refresh now"), Modifier.padding(horizontal = 16.dp)) { vm.pollRouterDevices(); tick++ }
    }
}
