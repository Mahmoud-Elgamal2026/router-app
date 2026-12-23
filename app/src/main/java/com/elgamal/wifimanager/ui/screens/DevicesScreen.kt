@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.elgamal.wifimanager.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Camera
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.DevicesOther
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material.icons.filled.Speaker
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.horizontalScroll
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.elgamal.wifimanager.core.DeviceType
import com.elgamal.wifimanager.core.Mac
import com.elgamal.wifimanager.data.PauseRule
import com.elgamal.wifimanager.data.PriorityDevice
import com.elgamal.wifimanager.net.Device
import com.elgamal.wifimanager.net.DeviceScanner
import com.elgamal.wifimanager.router.Capability
import com.elgamal.wifimanager.ui.AppCard
import com.elgamal.wifimanager.ui.ConfirmDialog
import com.elgamal.wifimanager.ui.DangerButton
import com.elgamal.wifimanager.ui.GradientHeader
import com.elgamal.wifimanager.ui.InfoRow
import com.elgamal.wifimanager.ui.MainViewModel
import com.elgamal.wifimanager.ui.Pill
import com.elgamal.wifimanager.ui.PrimaryButton
import com.elgamal.wifimanager.ui.SecondaryButton
import com.elgamal.wifimanager.ui.SectionTitle
import com.elgamal.wifimanager.ui.SubScreen
import com.elgamal.wifimanager.ui.formatBytes
import com.elgamal.wifimanager.ui.t
import com.elgamal.wifimanager.ui.theme.Danger
import com.elgamal.wifimanager.ui.theme.Good
import com.elgamal.wifimanager.ui.theme.Warn
import kotlinx.coroutines.launch
import java.util.UUID

fun typeIcon(t: DeviceType): ImageVector = when (t) {
    DeviceType.ROUTER -> Icons.Filled.Router
    DeviceType.PHONE -> Icons.Filled.Smartphone
    DeviceType.COMPUTER -> Icons.Filled.Computer
    DeviceType.TV -> Icons.Filled.Tv
    DeviceType.PRINTER -> Icons.Filled.Print
    DeviceType.SPEAKER -> Icons.Filled.Speaker
    DeviceType.CAMERA -> Icons.Filled.Camera
    DeviceType.CONSOLE -> Icons.Filled.SportsEsports
    DeviceType.IOT -> Icons.Filled.SmartToy
    DeviceType.UNKNOWN -> Icons.Filled.DevicesOther
}

@Composable
fun typeName(t: DeviceType) = when (t) {
    DeviceType.ROUTER -> t("راوتر / أكسس بوينت", "Router / AP")
    DeviceType.PHONE -> t("موبايل / تابلت", "Phone / tablet")
    DeviceType.COMPUTER -> t("كمبيوتر / لابتوب", "Computer")
    DeviceType.TV -> t("تليفزيون / رسيفر", "TV / streamer")
    DeviceType.PRINTER -> t("طابعة", "Printer")
    DeviceType.SPEAKER -> t("سماعة", "Speaker")
    DeviceType.CAMERA -> t("كاميرا", "Camera")
    DeviceType.CONSOLE -> t("جهاز ألعاب", "Game console")
    DeviceType.IOT -> t("جهاز ذكي", "Smart device")
    DeviceType.UNKNOWN -> t("غير معروف", "Unknown")
}

@Composable
fun DevicesScreen(vm: MainViewModel, go: (String) -> Unit) {
    val scan by vm.scan.collectAsState()
    val link by vm.link.collectAsState()
    LaunchedEffect(Unit) { if (scan == null) vm.scanDevices() }
    val list = scan?.found ?: emptyList()
    SubScreen(t("الأجهزة", "Devices"), null, actions = { IconButton(onClick = { vm.scanDevices() }) { Icon(Icons.Filled.Refresh, t("تحديث", "Refresh")) } }) {
        GradientHeader {
            Text("${list.size}", color = androidx.compose.ui.graphics.Color.White, fontSize = 44.sp, fontWeight = FontWeight.Bold)
            Text(t("جهاز متصل بـ ${link.ssid ?: "الشبكة"}", "devices on ${link.ssid ?: "the network"}"), color = androidx.compose.ui.graphics.Color.White)
            val newCount = list.count { it.isNew }
            if (newCount > 0) { Spacer(Modifier.height(6.dp)); Pill(t("$newCount جديد", "$newCount new"), androidx.compose.ui.graphics.Color.White) }
        }
        val s = scan
        if (s != null && !s.finished) {
            LinearProgressIndicator(progress = { if (s.total > 0) s.done / s.total.toFloat() else 0f }, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp))
            Text(t("بدوّر على الأجهزة وأسماءها...", "Finding devices and their names..."), Modifier.padding(horizontal = 20.dp, vertical = 4.dp), style = MaterialTheme.typography.bodySmall)
        }
        if (vm.wa.routers.current()?.loggedIn != true) AppCard(onClick = { go("router") }) {
            Text(t("للأسماء الكاملة وعناوين الـ MAC والحظر: سجّل دخول للراوتر من تبويب «الراوتر». من غيره أندرويد بيخفي جزء من المعلومات.",
                "For full names, MAC addresses and blocking, sign in to the router in the Router tab. Without it Android hides some details."), style = MaterialTheme.typography.bodySmall)
        }
        var renaming by remember { mutableStateOf<Device?>(null) }
        // an offline device: key, name shown, MAC
        var renamingGone by remember { mutableStateOf<Triple<String, String, String?>?>(null) }
        if (list.isNotEmpty()) Text(t("دوس على ✏️ جنب أي جهاز عشان تسمّيه باسم تعرفه (مثلاً: موبايل ماما). الاسم بيفضل حتى لو الـ IP اتغيّر.",
            "Tap ✏️ next to any device to give it a name you know. The name stays even if the IP changes."),
            Modifier.padding(horizontal = 20.dp, vertical = 2.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val known by vm.store.devices.collectAsState()
        val router by vm.router.collectAsState()
        val adapter = vm.wa.routers.current()
        val canBlock = adapter?.loggedIn == true && Capability.BLOCK in adapter.capabilities
        var bedtime by remember { mutableStateOf(false) }
        fun nameOf(mac: String?, fallback: String?): String {
            val m = Mac.normalize(mac)
            val d = list.firstOrNull { m != null && Mac.normalize(it.mac) == m }
            return d?.customName ?: known.firstOrNull { m != null && it.key == m }?.customName ?: d?.bestName ?: fallback ?: mac ?: "?"
        }

        // Who used the most data, when the router reports a counter per device.
        val top = router.devices.mapNotNull { rd -> val b = (rd.rxBytes ?: 0L) + (rd.txBytes ?: 0L); if (b > 0) rd to b else null }
            .sortedByDescending { it.second }.take(3)
        if (top.isNotEmpty() || router.loggedIn) AppCard(onClick = { go("usage") }) {
            Text(t("استهلاك كل جهاز النهارده ←", "Each device's use today →"), fontWeight = FontWeight.SemiBold)
            top.forEachIndexed { i, (rd, b) -> InfoRow("${i + 1}. " + nameOf(rd.mac, rd.name ?: rd.ip), formatBytes(b)) }
            Text(t("حسب عدّاد الراوتر لكل جهاز (بيتصفّر لما الجهاز يفصل أو الراوتر يعمل ريستارت).", "From the router's counter per device (it resets when the device reconnects or the router restarts)."),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        // Kids' bedtime: cut the internet on chosen devices every night.
        val rules by vm.store.pauseRules.collectAsState()
        val bedRules = rules.filter { it.id.startsWith("bed-") }
        AppCard {
            Text(t("وقت النوم للأطفال", "Kids' bedtime"), fontWeight = FontWeight.SemiBold)
            Text(if (bedRules.isEmpty()) t("اختار أجهزة الأطفال، والنت يتقطع عنها بالليل كل يوم لوحده.", "Pick the kids' devices and their internet goes off every night by itself.")
                else t("شغال على ${bedRules.size} جهاز: ${hm(bedRules.first().startMinute)} → ${hm(bedRules.first().endMinute)}", "On for ${bedRules.size} device(s): ${hm(bedRules.first().startMinute)} → ${hm(bedRules.first().endMinute)}"),
                style = MaterialTheme.typography.bodySmall)
            SecondaryButton(t("اختار الأجهزة والمعاد", "Pick devices and time")) { bedtime = true }
            if (bedRules.isNotEmpty()) Text(t("الراوتر بتاعك مفيهوش مواعيد التطبيق يقدر يستخدمها، فالتطبيق هو اللي بيقطع النت ويرجّعه في المعاد. أندرويد بيسمح له يشتغل كل ربع ساعة تقريبًا، فالمعاد ممكن يتأخر لحد ١٥ دقيقة، ولازم الموبايل يكون في البيت على الواي فاي. لو صفحة الراوتر مفتوحة في كروم ساعتها، ممكن تتقفل. لو المعاد ما اتنفّذش، هيجيلك تنبيه.",
                    "Your router has no schedules the app can use, so the app itself cuts and restores the internet at the set time. Android lets it run about every 15 minutes, so the time can be up to 15 minutes late, and the phone must be home on the Wi-Fi. If the router page is open in Chrome then, it may close. If a time is missed you'll get a notification."),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        // Online = the router counted data for it in the last few seconds (it is really using internet).
        // Offline = everything else: on the Wi-Fi but quiet, or not connected now. The router itself isn't a device.
        val rates by vm.deviceRates.collectAsState()
        val hasCounters by vm.routerHasCounters.collectAsState()
        val blockedSet by vm.blockedMacs.collectAsState()
        LaunchedEffect(router.loggedIn) {
            while (router.loggedIn) { vm.pollRouterDevices(); kotlinx.coroutines.delay(6000) }
        }
        val devicesOnly = list.filter { !it.isGateway }
        fun rateOf(d: Device): Double? = Mac.normalize(d.mac)?.let { rates[it] }
        val measuring = hasCounters == true
        val online = if (measuring) devicesOnly.filter { (rateOf(it) ?: 0.0) >= 2000.0 }.sortedByDescending { rateOf(it) ?: 0.0 } else devicesOnly
        val quiet = devicesOnly.filter { it !in online }
        val onlineMacs = list.mapNotNull { Mac.normalize(it.mac) }.toSet()
        val onlineIps = list.map { it.ip }.toSet()
        val gone = LinkedHashMap<String, Triple<String, String?, Long>>() // key -> name, mac, last seen
        router.devices.filter { !it.active }.forEach { r ->
            val m = Mac.normalize(r.mac) ?: return@forEach
            if (m in onlineMacs) return@forEach
            gone[m] = Triple(nameOf(m, r.name), m, known.firstOrNull { it.key == m }?.lastSeen ?: 0L)
        }
        known.forEach { k ->
            val m = Mac.normalize(k.mac ?: k.key)
            val key = m ?: k.key
            if (key in gone || (m != null && m in onlineMacs) || (m == null && k.ip in onlineIps)) return@forEach
            if (router.devices.any { it.active && m != null && Mac.normalize(it.mac) == m }) return@forEach
            gone[key] = Triple(k.customName ?: k.lastName ?: k.vendor ?: k.ip ?: key, m, k.lastSeen)
        }
        // Blocked devices usually drop off the network, so keep them in the list with their switch off.
        blockedSet.forEach { m -> if (m !in onlineMacs && m !in gone) gone[m] = Triple(nameOf(m, null), m, known.firstOrNull { it.key == m }?.lastSeen ?: 0L) }
        val offlineCount = quiet.size + gone.size
        if (devicesOnly.isNotEmpty() || gone.isNotEmpty()) Row(Modifier.padding(horizontal = 20.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill(t("🟢 ${online.size} أونلاين", "🟢 ${online.size} online"), androidx.compose.ui.graphics.Color(0xFF1E8E3E))
            Pill(t("⚪ $offlineCount أوفلاين", "⚪ $offlineCount offline"), MaterialTheme.colorScheme.outline)
        }
        val note = when {
            router.loggedIn != true -> t("أونلاين يعني بيسحب نت دلوقتي. عشان أعرف ده، سجّل دخول للراوتر من تبويب «الراوتر». لحد ما تسجّل، بعرض اللي متصل بالشبكة بس.",
                "Online means using internet now. Sign in to the router so I can tell; until then this shows what is connected.")
            hasCounters == false -> t("الراوتر بتاعك مش بيقول كل جهاز بيسحب قد إيه، فأونلاين هنا معناها متصل بالشبكة.", "Your router doesn't report each device's data use, so online here means connected.")
            measuring && rates.isEmpty() -> t("بقيس مين بيسحب نت... ثواني.", "Measuring who is using data... a few seconds.")
            measuring -> t("أونلاين = بيسحب نت دلوقتي. بيتحدث كل 6 ثواني.", "Online = using data now. Updates every 6 seconds.")
            else -> null
        }
        if (note != null) Text(note, Modifier.padding(horizontal = 20.dp, vertical = 2.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (!canBlock && router.loggedIn && adapter?.blockSupport == false) Text(t("راوترك مش بيسمح للتطبيق يقطع النت عن جهاز معيّن، فمفيش مفتاح جنب الأجهزة.",
            "Your router doesn't let the app cut off a single device, so there's no switch next to devices."),
            Modifier.padding(horizontal = 20.dp, vertical = 2.dp), style = MaterialTheme.typography.bodySmall, color = Warn)
        val toggleMsg by vm.toggleMsg.collectAsState()
        toggleMsg?.let { (ok, msg) -> Text(msg, Modifier.padding(horizontal = 20.dp, vertical = 4.dp), color = if (ok) Good else Danger, fontWeight = FontWeight.Medium) }
        fun speed(bps: Double): String = (bps * 8 / 1_000_000).let { if (it >= 1) String.format(java.util.Locale.US, "%.1f Mb/s", it) else String.format(java.util.Locale.US, "%.0f kb/s", bps * 8 / 1000) }
        fun toggle(mac: String?, name: String, on: Boolean) {
            if (mac == null) return
            // one tap: Off cuts its internet (it goes offline), On gives it back; either can be undone with the other button
            vm.setDeviceInternet(mac, name, on).invokeOnCompletion { vm.scanDevices() }
        }
        @Composable fun rowFor(d: Device) {
            val m = Mac.normalize(d.mac)
            val isBlocked = d.blocked || (m != null && m in blockedSet)
            val unknown = !d.isSelf && !d.isGateway && !isBlocked && d.customName == null && known.firstOrNull { it.key == d.key }?.trusted != true
            val r = rateOf(d)
            val nm = d.customName ?: d.bestName ?: d.vendor ?: d.ip
            // a trusted device (like your own phone) can't be switched off by mistake; untick "trusted" on its page first
            val trusted = known.firstOrNull { it.key == d.key }?.trusted == true && !isBlocked
            DeviceRow(d, unknown, onRename = { renaming = d }, onlineNow = d in online,
                usage = if (r != null && r >= 2000.0) t("بيسحب دلوقتي ", "using now ") + speed(r) else null,
                internetOn = if (d.isSelf || d.isGateway || m == null || !router.loggedIn || trusted) null else !isBlocked,
                trusted = trusted || d.isSelf,
                switchEnabled = canBlock,
                onToggle = { on -> toggle(m, nm, on) }) { go("device/${d.key}") }
        }
        // one list: devices using data first, then the quiet ones, then the ones not connected now; each row says which
        online.forEach { rowFor(it) }
        quiet.forEach { rowFor(it) }
        if (gone.isNotEmpty()) {
            val fmt = remember { java.text.SimpleDateFormat("d/M HH:mm", java.util.Locale.getDefault()) }
            gone.entries.sortedByDescending { it.value.third }.take(60).forEach { (gKey, gv) ->
                val (name, mac, seen) = gv
                val isBlocked = mac != null && mac in blockedSet
                AppCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(name, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, modifier = Modifier.weight(1f, fill = false))
                                Pill(t("أوفلاين", "Offline"), MaterialTheme.colorScheme.outline)
                            }
                            Text(listOfNotNull(if (isBlocked) t("محظور", "Blocked") else null, mac, if (seen > 0) t("آخر ظهور ", "last seen ") + fmt.format(java.util.Date(seen)) else null).joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall, color = if (isBlocked) Danger else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton(onClick = { renamingGone = Triple(gKey, name, mac) }) { Icon(Icons.Filled.Edit, t("غيّر الاسم", "Rename"), tint = MaterialTheme.colorScheme.primary) }
                        if (mac != null && canBlock && router.loggedIn) OnOffSwitch(internetOn = !isBlocked) { on -> toggle(mac, name, on) }
                    }
                }
            }
        }
        val cuts by vm.cutLog.collectAsState()
        if (cuts.isNotEmpty()) {
            var showCuts by remember { mutableStateOf(false) }
            val cf = remember { java.text.SimpleDateFormat("d/M HH:mm", java.util.Locale.getDefault()) }
            AppCard(onClick = { showCuts = !showCuts }) {
                Text(t("سجل القفل والفتح (${cuts.size})", "Off/on log (${cuts.size})"), fontWeight = FontWeight.SemiBold)
                if (showCuts) cuts.take(30).forEach { c ->
                    Text(cf.format(java.util.Date(c.time)) + " · " + c.name + " · " +
                        (if (c.on) t("أون", "On") else t("أوف", "Off")) + (if (!c.ok) t(" (ما اتنفّذش)", " (failed)") else ""),
                        style = MaterialTheme.typography.bodySmall, color = if (c.ok) MaterialTheme.colorScheme.onSurfaceVariant else Danger)
                }
            }
        }
        renaming?.let { d ->
            RenameDeviceDialog(vm, d.key, d.customName ?: d.bestName ?: "", d.ip, d.mac) { renaming = null }
        }
        renamingGone?.let { (key, name, mac) ->
            val k = known.firstOrNull { it.key == key }
            RenameDeviceDialog(vm, key, k?.customName ?: name, k?.ip, mac) { renamingGone = null }
        }
        if (bedtime) BedtimeDialog(
            devices = list.filter { !it.isSelf && !it.isGateway }.mapNotNull { d -> Mac.normalize(d.mac)?.let { it to (d.customName ?: d.bestName ?: d.vendor ?: d.ip) } }.distinctBy { it.first },
            chosen = bedRules.map { it.mac }.toSet(),
            start0 = bedRules.firstOrNull()?.startMinute ?: 23 * 60, end0 = bedRules.firstOrNull()?.endMinute ?: 7 * 60,
            onDismiss = { bedtime = false }) { picked, start, end ->
            vm.store.updatePauseRules { l -> l.filterNot { it.id.startsWith("bed-") } + picked.map { (mac, nm) -> PauseRule("bed-" + mac, mac, nm, setOf(1, 2, 3, 4, 5, 6, 7), start, end) } }
            com.elgamal.wifimanager.work.Scheduler.apply(vm.wa, vm.store.settings.value)
            bedtime = false
        }
        Spacer(Modifier.height(20.dp))
    }
}

/** One switch per device: «أوف» on the left, «أون» on the right; the side that's in force is bright, the other dim. */
@Composable
private fun OnOffSwitch(internetOn: Boolean, onToggle: (Boolean) -> Unit) {
    androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Ltr) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(t("أوف", "Off"), fontWeight = if (!internetOn) FontWeight.Bold else FontWeight.Normal,
                color = if (!internetOn) Danger else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f))
            androidx.compose.material3.Switch(checked = internetOn, onCheckedChange = onToggle,
                colors = androidx.compose.material3.SwitchDefaults.colors(checkedTrackColor = Good, uncheckedTrackColor = Danger.copy(alpha = 0.35f), uncheckedThumbColor = Danger))
            Text(t("أون", "On"), fontWeight = if (internetOn) FontWeight.Bold else FontWeight.Normal,
                color = if (internetOn) Good else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f))
        }
    }
}

@Composable
private fun DeviceRow(d: Device, unknown: Boolean, onRename: () -> Unit, onlineNow: Boolean? = null, trusted: Boolean = false, usage: String? = null, internetOn: Boolean? = null, switchEnabled: Boolean = false,
    onToggle: (Boolean) -> Unit = {}, onClick: () -> Unit) {
    AppCard(onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(14.dp)), contentAlignment = Alignment.Center) {
                Icon(typeIcon(d.type), null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(when {
                    d.isSelf -> t("الموبايل ده", "This phone")
                    else -> d.bestName ?: d.vendor ?: typeName(d.type)
                }, fontWeight = FontWeight.SemiBold, maxLines = 1)
                Text(listOfNotNull(d.ip, d.vendor?.takeIf { d.bestName != null || d.customName != null },
                    d.bestName?.takeIf { d.customName != null && it != d.customName }).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                if (usage != null) Text(usage, style = MaterialTheme.typography.bodySmall, color = androidx.compose.ui.graphics.Color(0xFF1E8E3E), maxLines = 1)
            }
            if (!d.isSelf) IconButton(onClick = onRename) { Icon(Icons.Filled.Edit, t("غيّر الاسم", "Rename"), tint = MaterialTheme.colorScheme.primary) }
            when {
                d.isGateway -> Pill(t("الراوتر", "Router"), MaterialTheme.colorScheme.primary)
                internetOn == false || d.blocked -> Pill(t("محظور", "Blocked"), Danger)
                d.isNew -> Pill(t("جديد", "New"), Warn)
                unknown -> Pill(t("مش معروف", "Unknown"), Warn)
                trusted && !d.isGateway -> Pill(t("موثوق", "Trusted"), Good)
                onlineNow == true -> Pill(t("أونلاين", "Online"), Good)
                onlineNow == false -> Pill(t("أوفلاين", "Offline"), MaterialTheme.colorScheme.outline)
            }
        }
        if (internetOn != null || unknown) Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (unknown) t("مش متسمّي. اضغط القلم وسمّيه، ولو مش تبعك اقفل عنه النت.", "Not named. Tap the pencil to name it, or turn its internet off if it isn't yours.")
                else t("النت للجهاز ده", "Internet for this device"),
                Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (internetOn != null && switchEnabled) OnOffSwitch(internetOn, onToggle)
        }
    }
}

@Composable
private fun BedtimeDialog(devices: List<Pair<String, String>>, chosen: Set<String>, start0: Int, end0: Int,
                          onDismiss: () -> Unit, onSave: (List<Pair<String, String>>, Int, Int) -> Unit) {
    var picked by remember { mutableStateOf(chosen) }
    var start by remember { mutableStateOf(hm(start0)) }
    var end by remember { mutableStateOf(hm(end0)) }
    fun parse(s: String): Int? = Regex("^(\\d{1,2}):(\\d{2})$").find(s.trim())?.let { m ->
        val h = m.groupValues[1].toInt(); val mi = m.groupValues[2].toInt(); if (h in 0..23 && mi in 0..59) h * 60 + mi else null
    }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(t("وقت النوم للأطفال", "Kids' bedtime")) },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(start, { start = it }, label = { Text(t("النت يقف", "Off at")) }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(end, { end = it }, label = { Text(t("يرجع", "Back at")) }, singleLine = true, modifier = Modifier.weight(1f))
                }
                Spacer(Modifier.height(6.dp))
                if (devices.isEmpty()) Text(t("مفيش أجهزة ظاهرة بعنوان MAC. سجّل دخول للراوتر وحدّث القايمة.", "No devices with a MAC address yet. Sign in to the router and refresh."), style = MaterialTheme.typography.bodySmall)
                devices.forEach { (mac, nm) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(mac in picked, { on -> picked = if (on) picked + mac else picked - mac })
                        Text(nm, maxLines = 1)
                    }
                }
                Text(t("كل يوم. لو «تغيير مباشر في الراوتر» مقفول، هيجيلك تنبيه في المعاد تقفلها بضغطة.", "Every day. If \"Direct router changes\" is off, you get a reminder at the time to do it in one tap."),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            val ok = parse(start) != null && parse(end) != null
            Button(enabled = ok, onClick = { onSave(devices.filter { it.first in picked }, parse(start)!!, parse(end)!!) }) { Text(t("حفظ", "Save")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(t("إلغاء", "Cancel")) } })
}

@Composable
fun DeviceDetailScreen(vm: MainViewModel, key: String, back: () -> Unit, go: (String) -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scan by vm.scan.collectAsState()
    val router by vm.router.collectAsState()
    val known by vm.store.devices.collectAsState()
    val rules by vm.store.pauseRules.collectAsState()
    val prio by vm.store.priority.collectAsState()
    val d = scan?.found?.firstOrNull { it.key == key }
    val k = known.firstOrNull { it.key == key }
    val mac = Mac.normalize(d?.mac ?: k?.mac)
    val rd = router.devices.firstOrNull { it.mac.equals(mac, true) }
    val adapter = vm.wa.routers.current()
    val caps = if (adapter?.loggedIn == true) adapter.capabilities else emptySet()
    val scope = rememberCoroutineScope()
    var rename by remember { mutableStateOf(false) }
    var pingText by remember { mutableStateOf<String?>(null) }
    var confirmBlock by remember { mutableStateOf<Boolean?>(null) }
    var addRule by remember { mutableStateOf(false) }
    val name = d?.bestName ?: k?.customName ?: k?.lastName ?: d?.vendor ?: d?.ip ?: key

    SubScreen(name, back) {
        AppCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(typeIcon(d?.type ?: DeviceType.UNKNOWN), null, Modifier.size(36.dp), tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(name, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    Text(typeName(d?.type ?: DeviceType.UNKNOWN), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                FilledTonalButton(onClick = { rename = true }) { Icon(Icons.Filled.Edit, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(t("غيّر الاسم", "Rename")) }
            }
        }
        AppCard {
            InfoRow("IP", d?.ip ?: k?.ip)
            InfoRow("MAC", mac ?: t("مخفي (سجّل دخول للراوتر)", "Hidden (sign in to the router)"))
            if (Mac.isRandomized(mac)) Text(t("ده عنوان MAC عشوائي من «الخصوصية» في الموبايل، فالشركة المصنعة مش معروفة.", "This is a private (random) MAC, so the maker is unknown."), style = MaterialTheme.typography.bodySmall)
            InfoRow(t("الشركة المصنعة", "Maker"), d?.vendor ?: k?.vendor)
            InfoRow(t("اسم الجهاز على الشبكة", "Network name"), d?.mdnsName ?: d?.netbiosName ?: d?.hostname)
            InfoRow(t("الاسم في الراوتر", "Name in router"), rd?.name ?: d?.routerName)
            InfoRow(t("الموديل", "Model"), d?.model)
            InfoRow(t("نوع الاتصال", "Connection"), rd?.conn?.name ?: d?.connection)
            if (d?.services?.isNotEmpty() == true) InfoRow(t("خدمات", "Services"), d?.services.orEmpty().take(5).joinToString(", "))
            if (d?.openPorts?.isNotEmpty() == true) InfoRow(t("منافذ مفتوحة", "Open ports"), d?.openPorts.orEmpty().sorted().joinToString(", "))
            k?.firstSeen?.takeIf { it > 0 }?.let { InfoRow(t("أول مرة ظهر", "First seen"), java.text.DateFormat.getDateTimeInstance().format(java.util.Date(it))) }
        }
        SectionTitle(t("أدوات", "Tools"))
        AppCard {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                (d?.ip ?: k?.ip)?.let { ip ->
                    SecondaryButton("Ping") { scope.launch { val p = vm.pingDevice(ip); pingText = if (p.received == 0) "✗" else "${p.avgMs?.toInt()} ms · ${p.lossPercent}% loss" } }
                }
                if (mac != null) SecondaryButton(t("تشغيل عن بعد (WoL)", "Wake (WoL)")) { scope.launch { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { DeviceScanner.wakeOnLan(mac) } } }
            }
            pingText?.let { Text(it) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(k?.trusted == true, { vm.setTrusted(key, it) }); Spacer(Modifier.width(8.dp)); Text(t("جهاز موثوق: ما يتقفلش بالغلط ومن غير تنبيهات", "Trusted: can't be switched off by mistake, no alerts"))
            }
        }

        SectionTitle(t("التحكم (محتاج الراوتر)", "Control (needs the router)"))
        AppCard {
            // Block
            if (mac == null) Text(t("لازم عنوان الـ MAC: سجّل دخول للراوتر الأول.", "The MAC address is needed: sign in to the router first."))
            else {
                if (Capability.BLOCK in caps) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DangerButton(t("احظر الجهاز", "Block device")) { confirmBlock = true }
                        SecondaryButton(t("إلغاء الحظر", "Unblock")) { confirmBlock = false }
                    }
                }
                // also when the app's own switch is there: the router's own page always takes the change
                SecondaryButton(t("احظره من صفحة الراوتر", "Block on router page")) {
                    runCatching { (ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager)
                        .setPrimaryClip(android.content.ClipData.newPlainText("MAC", mac)) }
                    go("routerweb/block:$mac")
                }
                Text(t("التطبيق هيفتح صفحة الحظر في الراوتر ويملا عنوان الجهاز (ومنسوخ كمان)، وأنت تضغط تطبيق.", "The app opens the router's block page and fills in the address (also copied); you press Apply."), style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(10.dp))
                // Pause schedule
                Text(t("إيقاف بجدول", "Pause on a schedule"), fontWeight = FontWeight.SemiBold)
                rules.filter { it.mac.equals(mac, true) }.forEach { r ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${hm(r.startMinute)} → ${hm(r.endMinute)} · ${daysLabel(r.days)}", Modifier.weight(1f))
                        Switch(r.enabled, { on -> vm.store.updatePauseRules { l -> l.map { if (it.id == r.id) it.copy(enabled = on, appliedPaused = null) else it } }; com.elgamal.wifimanager.work.Scheduler.apply(vm.wa, vm.store.settings.value) })
                        TextButton(onClick = { vm.store.updatePauseRules { l -> l.filterNot { it.id == r.id } } }) { Text(t("حذف", "Delete")) }
                    }
                }
                SecondaryButton(t("أضف جدول إيقاف", "Add pause schedule")) { addRule = true }
                if (Capability.PAUSE in caps || Capability.BLOCK in caps) Text(t("الراوتر بتاعك مفيهوش مواعيد التطبيق يقدر يستخدمها، فالتطبيق هو اللي بيقطع النت ويرجّعه في المعاد. أندرويد بيسمح له يشتغل كل ربع ساعة تقريبًا، فالمعاد ممكن يتأخر لحد ١٥ دقيقة، ولازم الموبايل يكون في البيت على الواي فاي. لو صفحة الراوتر مفتوحة في كروم ساعتها، ممكن تتقفل. لو المعاد ما اتنفّذش، هيجيلك تنبيه.",
                    "Your router has no schedules the app can use, so the app itself cuts and restores the internet at the set time. Android lets it run about every 15 minutes, so the time can be up to 15 minutes late, and the phone must be home on the Wi-Fi. If the router page is open in Chrome then, it may close. If a time is missed you'll get a notification."),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (Capability.PAUSE !in caps) Text(
                    t("الراوتر بتاعك مش بيسمح للتطبيق يوقف جهاز لوحده، فهيجيلك تنبيه في المعاد وتضغط عليه تقفله من صفحة الراوتر. لو شغلت «تغيير مباشر في الراوتر» من الإعدادات، التطبيق هيجرب يعملها لوحده.",
                        "Your router doesn't let the app pause a device by itself, so you'll get a reminder at the time to do it on the router page. With \"Direct router changes\" on in Settings, the app tries it by itself."),
                    style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(10.dp))
                // Priority
                Text(t("أولوية السرعة", "Speed priority"), fontWeight = FontWeight.SemiBold)
                if (Capability.QOS in caps) {
                    val isPrio = prio?.mac.equals(mac, true)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Switch(isPrio, { on ->
                            vm.routerRun { s -> adapter!!.setPriority(mac, on); vm.store.setPriority(if (on) PriorityDevice(mac, name) else null); s }
                        })
                        Spacer(Modifier.width(8.dp)); Text(t("خلي الجهاز ده ياخد أولوية", "Give this device priority"))
                    }
                } else Text(t("راوتر ZTE H188A مش بيدعم أولوية السرعة لجهاز معين حسب المعلومات المتاحة. بديل عملي: وصّل الجهاز ده على 5 GHz وخلي باقي الأجهزة على 2.4 GHz.",
                    "The ZTE H188A doesn't offer per-device priority as far as public information shows. A practical alternative: put this device on 5 GHz and the rest on 2.4 GHz."), style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(10.dp))
                // Usage
                Text(t("الاستهلاك", "Data used"), fontWeight = FontWeight.SemiBold)
                if (rd?.rxBytes != null || rd?.txBytes != null) {
                    InfoRow(t("نزّل", "Downloaded"), rd?.rxBytes?.let { formatBytes(it) })
                    InfoRow(t("رفع", "Uploaded"), rd?.txBytes?.let { formatBytes(it) })
                } else Text(t("الراوتر مش بيدّي استهلاك كل جهاز لوحده (أو لسه ما سجلتش دخول).", "The router doesn't report per-device usage (or you haven't signed in yet)."), style = MaterialTheme.typography.bodySmall)
            }
        }
        router.error?.let { AppCard { Text(routerErrorText(it), color = Danger) } }
        Spacer(Modifier.height(20.dp))
    }

    if (rename) RenameDeviceDialog(vm, key, k?.customName ?: d?.bestName ?: "", d?.ip ?: k?.ip, mac) { rename = false }
    confirmBlock?.let { block ->
        ConfirmDialog(
            if (block) t("حظر $name", "Block $name") else t("إلغاء حظر $name", "Unblock $name"),
            if (block) t("الجهاز ده هيتمنع من الإنترنت لحد ما تلغي الحظر.", "This device loses internet until you unblock it.") else t("الجهاز هيرجع له الإنترنت.", "The device gets internet back."),
            if (block) t("احظر", "Block") else t("إلغاء الحظر", "Unblock"), danger = block,
            onConfirm = { vm.routerRun { s -> adapter!!.setBlocked(mac!!, name, block); s.copy(message = "OK") } },
            onDismiss = { confirmBlock = null })
    }
    if (addRule && mac != null) PauseRuleDialog(name, onDismiss = { addRule = false }) { start, end, days ->
        vm.store.updatePauseRules { it + PauseRule(UUID.randomUUID().toString(), mac, name, days, start, end) }
        com.elgamal.wifimanager.work.Scheduler.apply(vm.wa, vm.store.settings.value)
        addRule = false
    }
}

fun hm(m: Int) = "%02d:%02d".format(m / 60, m % 60)

@Composable
fun daysLabel(days: Set<Int>): String {
    if (days.size == 7) return t("كل يوم", "Every day")
    val ar = listOf("إ", "ث", "ر", "خ", "ج", "س", "ح")
    val en = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
    val names = if (com.elgamal.wifimanager.ui.LocalAr.current) ar else en
    return days.sorted().joinToString(" ") { names[it - 1] }
}

@Composable
fun PauseRuleDialog(name: String, onDismiss: () -> Unit, onSave: (Int, Int, Set<Int>) -> Unit) {
    var start by remember { mutableStateOf("22:00") }
    var end by remember { mutableStateOf("07:00") }
    var days by remember { mutableStateOf(setOf(1, 2, 3, 4, 5, 6, 7)) }
    fun parse(s: String): Int? = Regex("^(\\d{1,2}):(\\d{2})$").find(s.trim())?.let { m ->
        val h = m.groupValues[1].toInt(); val mi = m.groupValues[2].toInt(); if (h in 0..23 && mi in 0..59) h * 60 + mi else null
    }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(t("إيقاف $name", "Pause $name")) },
        text = {
            Column {
                OutlinedTextField(start, { start = it }, label = { Text(t("من (ساعة:دقيقة)", "From (HH:MM)")) }, singleLine = true)
                OutlinedTextField(end, { end = it }, label = { Text(t("لحد", "Until")) }, singleLine = true)
                Spacer(Modifier.height(6.dp))
                val labels = if (com.elgamal.wifimanager.ui.LocalAr.current) listOf("إثنين", "تلات", "أربع", "خميس", "جمعة", "سبت", "حد") else listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
                Row { (1..4).forEach { d -> FilterChip(d in days, { days = if (d in days) days - d else days + d }, { Text(labels[d - 1]) }, Modifier.padding(2.dp)) } }
                Row { (5..7).forEach { d -> FilterChip(d in days, { days = if (d in days) days - d else days + d }, { Text(labels[d - 1]) }, Modifier.padding(2.dp)) } }
            }
        },
        confirmButton = {
            val ok = parse(start) != null && parse(end) != null && days.isNotEmpty()
            Button(enabled = ok, onClick = { onSave(parse(start)!!, parse(end)!!, days) }) { Text(t("حفظ", "Save")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(t("إلغاء", "Cancel")) } })
}

/** One rename dialog for every device list. The name is kept by MAC address, so it survives a new IP. */
@Composable
fun RenameDeviceDialog(vm: MainViewModel, key: String, current: String, ip: String?, mac: String?, onDone: () -> Unit) {
    var v by remember(key) { mutableStateOf(current) }
    AlertDialog(onDismissRequest = onDone, title = { Text(t("اسم الجهاز", "Device name")) },
        text = {
            Column {
                OutlinedTextField(v, { v = it }, singleLine = true, label = { Text(t("مثلاً: موبايل ماما، تلفزيون الصالة", "e.g. Mum's phone, living-room TV")) })
                Spacer(Modifier.height(6.dp))
                Text(listOfNotNull(ip?.let { "IP $it" }, mac?.let { "MAC $it" }).joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                if (key.startsWith("ip:")) Text(t("الاسم دلوقتي مربوط بالـ IP لأن عنوان الـ MAC مش ظاهر. سجّل دخول للراوتر مرة والاسم هيتنقل للـ MAC ويفضل ثابت.",
                    "The name is tied to the IP for now because the MAC is hidden. Sign in to the router once and it moves to the MAC and stays."),
                    style = MaterialTheme.typography.bodySmall, color = Warn)
            }
        },
        confirmButton = { Button(onClick = { vm.rename(key, v.trim(), ip, mac); onDone() }) { Text(t("حفظ", "Save")) } },
        dismissButton = {
            Row {
                if (current.isNotBlank()) TextButton(onClick = { vm.rename(key, null, ip, mac); onDone() }) { Text(t("امسح الاسم", "Clear")) }
                TextButton(onClick = onDone) { Text(t("إلغاء", "Cancel")) }
            }
        })
}
