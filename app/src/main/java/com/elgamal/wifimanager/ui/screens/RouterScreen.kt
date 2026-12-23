@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.elgamal.wifimanager.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.PhotoCamera
import com.elgamal.wifimanager.core.LabelInfo
import com.elgamal.wifimanager.net.LabelScanner
import java.io.File
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.elgamal.wifimanager.data.RouterProfile
import com.elgamal.wifimanager.data.SecretBox
import com.elgamal.wifimanager.net.PasswordCheck
import com.elgamal.wifimanager.router.Capability
import com.elgamal.wifimanager.router.DiagnosticExport
import com.elgamal.wifimanager.router.FailReason
import com.elgamal.wifimanager.router.PageAssistant
import com.elgamal.wifimanager.router.RouterDetector
import com.elgamal.wifimanager.router.RouterException
import com.elgamal.wifimanager.router.RouterKind
import com.elgamal.wifimanager.router.SecurityCheck
import com.elgamal.wifimanager.router.WifiConfig
import com.elgamal.wifimanager.ui.AppCard
import com.elgamal.wifimanager.ui.ConfirmDialog
import com.elgamal.wifimanager.router.TuneItem
import com.elgamal.wifimanager.router.TuneField
import com.elgamal.wifimanager.router.TuneKey
import com.elgamal.wifimanager.router.TuneStatus
import com.elgamal.wifimanager.ui.DangerButton
import com.elgamal.wifimanager.ui.GradientHeader
import com.elgamal.wifimanager.ui.InfoRow
import com.elgamal.wifimanager.ui.LocalAr
import com.elgamal.wifimanager.ui.MainViewModel
import com.elgamal.wifimanager.ui.Pill
import com.elgamal.wifimanager.ui.PrimaryButton
import com.elgamal.wifimanager.ui.SecondaryButton
import com.elgamal.wifimanager.ui.SectionTitle
import com.elgamal.wifimanager.ui.SubScreen
import com.elgamal.wifimanager.ui.t
import com.elgamal.wifimanager.ui.theme.Danger
import com.elgamal.wifimanager.ui.theme.Good
import com.elgamal.wifimanager.ui.theme.Warn
import androidx.compose.ui.text.input.KeyboardCapitalization
import com.elgamal.wifimanager.core.ZteLogin
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Block
import androidx.compose.foundation.clickable
import kotlinx.coroutines.launch

/** Words routers use when they turn a sign-in away because someone else is already signed in. */
fun busySession(text: String): Boolean = Regex(
    "(?i)already\\s*(logged|log|signed|login)|another\\s*(user|session|admin)|other\\s*user|been\\s*logged|max(imum)?\\s*(user|session|login)|too\\s*many\\s*user|is\\s*logging|preempt|has\\s*logged\\s*in|logged\\s*in\\s*(elsewhere|from)|session\\s*exist|مستخدم\\s*(آخر|اخر|تاني)|مسجل\\s*الدخول\\s*بالفعل|جلسة\\s*أخرى"
).containsMatchIn(text)

@Composable
fun routerErrorText(e: RouterException): String = when (e.reason) {
    FailReason.WRONG_PASSWORD -> if (e.detail == "no password") t("اكتب كلمة سر صفحة الراوتر الأول.", "Type the router page password first.")
        else t("الراوتر نفسه رد إن اسم المستخدم أو كلمة السر مش مظبوطين", "The router itself said the username or password is wrong") +
            (e.detail?.takeIf { it.isNotBlank() }?.let { t(" (رسالة الراوتر: $it)", " (router says: $it)") } ?: "") +
            t(". اتأكد إن اسم المستخدم زي اللي بتكتبه في كروم (غالبًا admin)، وإن كلمة السر هي بتاعة صفحة الراوتر مش الواي فاي. لو نفس البيانات بتفتح في كروم، دوس «جرّب تاني بطريقة تانية».",
              ". Check the username matches what you use in Chrome (usually admin) and the password is the router page one, not Wi-Fi. If the same details open in Chrome, tap \"Try another way\".")
    FailReason.LOCKED -> t("الراوتر قفل الدخول مؤقتًا بعد محاولات كتير${e.lockSeconds?.let { "، استنى $it ثانية" } ?: ""}.", "The router locked sign-in after too many tries${e.lockSeconds?.let { "; wait $it seconds" } ?: ""}.")
    FailReason.OTHER_USER -> t("في جلسة تانية مفتوحة على الراوتر دلوقتي (غالبًا صفحته مفتوحة في كروم أو على جهاز تاني)، والراوتر ده بيسمح بدخول واحد بس. اقفلها، استنى دقيقة، وجرّب تاني.",
        "Another session is open on the router (usually its page in Chrome or on another device), and it allows one sign-in at a time. Close it, wait a minute, and try again.")
    FailReason.UNREACHABLE -> t("مش قادر أوصل للراوتر على العنوان ده (مش مشكلة كلمة سر). اتأكد إنك على الواي فاي بتاعه، وإن العنوان 192.168.1.1، وجرب «اكتشف».", "Can't reach the router at this address (not a password problem). Make sure you're on its Wi-Fi, the address is 192.168.1.1, and try \"Detect\".")
    FailReason.UNKNOWN_FIRMWARE -> t("نسخة برنامج الراوتر دي مختلفة عن المعروف. سجّل دخول من «صفحة الراوتر» جوه التطبيق، وابعتلي «ملف التشخيص» عشان أضيف دعمها.", "This router firmware is different from the known ones. Sign in on the router page inside the app, and send the diagnostic file so support can be added.")
    FailReason.SESSION_EXPIRED -> t("الجلسة خلصت. سجّل دخول تاني.", "Session expired. Sign in again.")
    FailReason.NOT_SUPPORTED -> t("الراوتر ده مش بيدعم الخاصية دي من التطبيق. تقدر تعملها من صفحة الراوتر.", "This router doesn't support that from the app. You can do it on the router page.")
    FailReason.HTTP_ERROR -> t("الراوتر رد بخطأ: ${e.detail ?: ""}", "The router returned an error: ${e.detail ?: ""}")
    FailReason.CANCELLED -> t("اتلغت.", "Cancelled.")
    FailReason.LOGIN_NOT_CONFIRMED -> t("الراوتر قبل اسم المستخدم وكلمة السر، بس صفحات الإعدادات ما فتحتش للتطبيق. يعني المشكلة في طريقة التطبيق مع نسخة راوترك، مش في كلمة السر. دوس «جرّب تاني بطريقة تانية»، أو «ادخل من صفحة الراوتر» والتطبيق يكمل من جلستك.",
        "The router accepted the username and password, but its settings pages didn't open for the app. So the problem is the app's method with your firmware, not your password. Tap \"Try another way\", or use the router page and the app continues from that session.")
    FailReason.TLS_ERROR -> t("الراوتر طالب اتصال مشفّر (https) بشهادة التطبيق مش قادر يثق فيها، والتطبيق مش هيتخطى الحماية دي. ادخل من «صفحة الراوتر».",
        "The router wants an encrypted (https) connection with a certificate the app can't trust, and the app won't skip that check. Use the router page.")
}

private fun copy(ctx: Context, text: String) {
    (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("router", text))
}

@Composable
fun RouterScreen(vm: MainViewModel, go: (String) -> Unit) {
    val state by vm.router.collectAsState()
    val routers by vm.store.routers.collectAsState()
    val settings by vm.store.settings.collectAsState()
    val link by vm.link.collectAsState()
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var adding by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    var showLog by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<String?>(null) }
    var editWifi by remember { mutableStateOf<WifiConfig?>(null) }
    var newPassWifi by remember { mutableStateOf<WifiConfig?>(null) }
    var guestDialog by remember { mutableStateOf(false) }
    var restore by remember { mutableStateOf(false) }
    val loginFocus = remember { FocusRequester() }

    LaunchedEffect(link.ssid, link.gateway) { if (link.isWifi) vm.wa.routers.autoSelect(link) }
    val active = routers.firstOrNull { it.id == settings.activeRouterId } ?: routers.firstOrNull()
    val adapter = active?.let { vm.wa.routers.adapterFor(it) }
    val loggedIn = adapter?.loggedIn == true

    SubScreen(t("الراوتر", "Router"), null) {
        // Saved routers (home, work...)
        if (routers.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            routers.forEach { p ->
                FilterChip(p.id == active?.id, { vm.wa.routers.setActive(p.id); vm.routerLoggedOut() }, { Text(p.label) })
            }
            FilterChip(false, { editing = false; adding = true }, { Text("+ " + t("راوتر", "router")) })
        }

        if (active == null || adding) {
            RouterSetup(vm, existing = if (editing) active else null, onDone = { adding = false; editing = false }, onCancel = if (routers.isNotEmpty()) ({ adding = false; editing = false }) else null, go = go)
            return@SubScreen
        }

        if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp))
        state.error?.let { e ->
            AppCard {
                Text(routerErrorText(e), color = Danger, fontWeight = FontWeight.Medium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { showLog = !showLog }) { Text(t("سجل المحاولات", "Attempts log")) }
                    TextButton(onClick = { adapter?.let { copy(ctx, it.log.report("My Router app ${active.label} ${active.host}")) } }) { Text(t("انسخ التقرير", "Copy report")) }
                }
            }
        }
        state.message?.let { AppCard { Text(if (it == "OK") t("تم.", "Done.") else it, color = Good) } }

        if (!loggedIn) {
            LoginCard(vm, active, go, loginFocus)
            GuestNetworkCard(vm, go, onLogin = { runCatching { loginFocus.requestFocus() } }, onOpen = null)
        } else {
            GradientHeader {
                Text(state.info?.model ?: active.label, color = androidx.compose.ui.graphics.Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Text(active.host, color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.85f))
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Pill("${state.devices.count { it.active }} " + t("جهاز", "devices"), androidx.compose.ui.graphics.Color.White)
                    state.wan?.status?.let { Pill(it, androidx.compose.ui.graphics.Color.White) }
                }
            }
            AppCard {
                InfoRow(t("عنوان الإنترنت (WAN)", "Internet address (WAN)"), state.wan?.ip)
                InfoRow(t("نوع الاتصال", "Connection type"), state.wan?.type)
                InfoRow(t("إصدار البرنامج", "Firmware"), state.info?.firmware)
                InfoRow(t("إصدار الهاردوير", "Hardware"), state.info?.hardware)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SecondaryButton(t("تحديث", "Refresh")) { vm.refreshRouter() }
                    SecondaryButton(t("خروج", "Sign out")) { vm.signOut() }
                    if (adapter?.capabilities?.contains(Capability.REBOOT) == true) SecondaryButton(t("ريستارت", "Restart")) { confirm = "reboot" }
                }
            }

            TuneCard(vm, go)

            SecurityCard(state.info?.model ?: active.label, state.info?.firmware, state.wifi, link.ssid)

            SectionTitle(t("شبكات الواي فاي", "Wi-Fi networks"))
            if (state.wifi.isEmpty()) AppCard { Text(t("ما قدرتش أقرا إعدادات الواي فاي من النسخة دي. تقدر تغيّرها من «صفحة الراوتر».", "Couldn't read Wi-Fi settings on this firmware. You can change them on the router page.")) }
            state.wifi.forEach { w -> WifiCard(w, onNewPassword = { newPassWifi = w }) { editWifi = w } }

            GuestNetworkCard(vm, go, onLogin = {}, onOpen = { guestDialog = true })

            val knownDevices by vm.store.devices.collectAsState()
            var renaming by remember { mutableStateOf<com.elgamal.wifimanager.router.RouterDevice?>(null) }
            renaming?.let { d ->
                val k = knownDevices.firstOrNull { it.key == d.mac }
                RenameDeviceDialog(vm, d.mac, k?.customName ?: d.name ?: "", d.ip, d.mac) { renaming = null }
            }
            SectionTitle(t("الأجهزة المتصلة (${state.devices.size})", "Connected devices (${state.devices.size})"))
            val blockedSet by vm.blockedMacs.collectAsState()
            val toggleMsg by vm.toggleMsg.collectAsState()
            var cutOff by remember { mutableStateOf<Pair<String, String>?>(null) } // mac, name
            LaunchedEffect(loggedIn) { if (loggedIn) { vm.pollRouterDevices(); vm.startRouterKeepAlive() } }
            AppCard {
                if (Capability.BLOCK in adapter?.capabilities.orEmpty()) Text(t("المفتاح جنب كل جهاز: مفتوح = النت شغال، مقفول = محظور من النت. تقدر ترجّعه في أي وقت.",
                    "The switch next to each device: on = internet works, off = blocked. You can switch it back any time."),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                else if (adapter?.blockSupport == false) Text(t("راوترك مش بيسمح للتطبيق يقطع النت عن جهاز معيّن، فمفيش مفتاح جنب الأجهزة.",
                    "Your router doesn't let the app cut off a single device, so there's no switch next to devices."),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                toggleMsg?.let { (ok, msg) -> Text(msg, color = if (ok) Good else Danger, fontWeight = FontWeight.Medium) }
                if (state.devices.isEmpty()) Text(t("القايمة فاضية أو مش متاحة في النسخة دي.", "The list is empty or not available on this firmware."))
                state.devices.sortedByDescending { it.active }.take(40).forEach { d ->
                    val known = knownDevices.firstOrNull { it.key == d.mac } ?: d.ip?.let { ip -> knownDevices.firstOrNull { it.key == "ip:$ip" } }
                    val maker = vm.wa.oui.vendorFor(d.mac)
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 4.dp)) {
                        Column(Modifier.weight(1f).clickable { renaming = d }) {
                            Text(known?.customName ?: d.name ?: maker ?: d.mac, fontWeight = FontWeight.Medium)
                            Text(listOfNotNull(d.ip ?: "-", maker, d.name?.takeIf { known?.customName != null && it != known.customName }, d.conn.name).joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton(onClick = { renaming = d }) { Icon(Icons.Filled.Edit, t("غيّر الاسم", "Rename"), tint = MaterialTheme.colorScheme.primary) }
                        if (!d.active) Pill(t("مش متصل", "offline"), MaterialTheme.colorScheme.outline)
                        val m = com.elgamal.wifimanager.core.Mac.normalize(d.mac)
                        val nm = known?.customName ?: d.name ?: maker ?: d.mac
                        // the router's own block page, like Home Router: the address is copied and filled in, he presses the router's Apply
                        if (m != null) IconButton(onClick = {
                            runCatching { (ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager)
                                .setPrimaryClip(android.content.ClipData.newPlainText("MAC", m)) }
                            go("routerweb/block:$m")
                        }) { Icon(Icons.Filled.Block, t("احظره من صفحة الراوتر", "Block on router page"), tint = Danger) }
                        if (m != null && Capability.BLOCK in adapter?.capabilities.orEmpty()) Switch(checked = m !in blockedSet, onCheckedChange = { on ->
                            if (on) vm.setDeviceInternet(m, nm, true) else cutOff = m to nm
                        })
                    }
                }
            }

            cutOff?.let { (m, nm) ->
                ConfirmDialog(t("أقفل النت عن $nm؟", "Turn off internet for $nm?"), t("الجهاز ده هيتمنع من الإنترنت لحد ما ترجّع المفتاح يفتح تاني.", "This device loses internet until you switch it back on."),
                    t("اقفل", "Turn off"), danger = true,
                    onConfirm = { vm.setDeviceInternet(m, nm, false) },
                    onDismiss = { cutOff = null })
            }

            SectionTitle(t("أدوات", "Tools"))
            AppCard {
                SecondaryButton(t("افتح صفحة الراوتر في المتصفح", "Open router page in browser"), Modifier.fillMaxWidth()) {
                    val host = vm.wa.routers.active()?.host ?: vm.link.value.gateway ?: "192.168.1.1"
                    runCatching { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(com.elgamal.wifimanager.router.RouterHttp.normalize(host)))) }
                }
                if (vm.wa.routers.snapshots(active).isNotEmpty()) SecondaryButton(t("رجّع الإعدادات القديمة", "Restore previous settings"), Modifier.fillMaxWidth()) { restore = true }
                SecondaryButton(t("صدّر ملف تشخيص (من غير كلمات سر)", "Export diagnostic file (no passwords)"), Modifier.fillMaxWidth()) {
                    scope.launch {
                        val a = adapter ?: return@launch
                        val f = DiagnosticExport.export(ctx, a, "My Router app ${state.info?.model ?: ""} ${state.info?.firmware ?: ""}")
                        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
                        ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                            type = "application/zip"; putExtra(Intent.EXTRA_STREAM, uri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }, null))
                    }
                }
                TextButton(onClick = { showLog = !showLog }) { Text(t("سجل المحاولات", "Attempts log")) }
            }
            AppCard {
                Text(t("إجراءات خطيرة", "Dangerous actions"), color = Danger, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DangerButton(t("ريستارت الراوتر", "Restart router")) { confirm = "reboot" }
                    DangerButton(t("ضبط المصنع", "Factory reset")) { confirm = "reset" }
                }
            }
        }

        if (showLog && adapter != null) AppCard {
            val report = adapter.log.report("My Router app · ${active.label} · ${active.host}")
            Text(report, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
            TextButton(onClick = { copy(ctx, report) }) { Text(t("انسخ التقرير", "Copy report")) }
        }

        SectionTitle(t("الراوتر المحفوظ", "Saved router"))
        AppCard {
            InfoRow(t("الاسم", "Name"), active.label)
            InfoRow(t("العنوان", "Address"), active.host)
            InfoRow(t("النوع", "Type"), active.adapterId)
            InfoRow(t("بيتختار لوحده على شبكة", "Auto-selected on network"), active.ssidHint)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SecondaryButton(t("تعديل", "Edit")) { editing = true; adding = true }
                TextButton(onClick = { confirm = "delete" }) { Text(t("حذف", "Delete"), color = Danger) }
            }
        }
        Spacer(Modifier.height(20.dp))
    }

    confirm?.let { c ->
        when (c) {
            "reboot" -> ConfirmDialog(t("ريستارت الراوتر", "Restart router"), t("الإنترنت والواي فاي هيفصلوا حوالي دقيقتين عند كل الأجهزة.", "Internet and Wi-Fi drop for about two minutes on all devices."),
                t("ريستارت", "Restart"), danger = true, onConfirm = { vm.routerRun { s -> adapter!!.reboot(); vm.routerLoggedOut(); s.copy(loggedIn = false, message = "OK") } }, onDismiss = { confirm = null })
            "reset" -> ConfirmDialog(t("ضبط المصنع", "Factory reset"),
                t("كل إعدادات الراوتر هتتمسح: اسم الشبكة، كلمة السر، وإعدادات الإنترنت (ممكن تحتاج تكلم WE يرجعوا الإعدادات). متأكد؟", "All router settings will be erased: network name, password and internet settings (you may need your provider to set it up again). Are you sure?"),
                t("امسح كل حاجة", "Erase everything"), danger = true, onConfirm = { vm.routerRun { s -> adapter!!.factoryReset(); vm.routerLoggedOut(); s.copy(loggedIn = false, message = "OK") } }, onDismiss = { confirm = null })
            "delete" -> ConfirmDialog(t("حذف الراوتر المحفوظ", "Delete saved router"), t("هيتمسح من التطبيق بس، الراوتر نفسه مش هيتأثر.", "Removed from the app only; the router itself is not changed."),
                t("حذف", "Delete"), danger = true, onConfirm = { active?.let { vm.wa.routers.deleteProfile(it.id) }; vm.routerLoggedOut() }, onDismiss = { confirm = null })
        }
    }
    editWifi?.let { w -> WifiEditDialog(vm, active!!, w, go) { editWifi = null } }
    newPassWifi?.let { w -> WifiEditDialog(vm, active!!, w, go, freshPassword = true) { newPassWifi = null } }
    if (guestDialog && active != null) GuestDialog(vm, active, go) { guestDialog = false }
    if (restore && active != null) RestoreDialog(vm, active, go) { restore = false }
}

@Composable
private fun RouterSetup(vm: MainViewModel, existing: RouterProfile?, onDone: () -> Unit, onCancel: (() -> Unit)?, go: (String) -> Unit) {
    val link by vm.link.collectAsState()
    val scope = rememberCoroutineScope()
    var label by remember { mutableStateOf(existing?.label ?: "") }
    var host by remember { mutableStateOf(existing?.host ?: link.gateway ?: "192.168.1.1") }
    var kind by remember { mutableStateOf(existing?.adapterId?.let { runCatching { RouterKind.valueOf(it) }.getOrNull() } ?: RouterKind.ZTE_H188A) }
    var detected by remember { mutableStateOf<String?>(null) }
    var detecting by remember { mutableStateOf(false) }
    var user by remember { mutableStateOf(existing?.username ?: "admin") }
    val defaultLabel = t("البيت", "Home")
    AppCard {
        Text(t("إضافة راوتر", "Add a router"), fontWeight = FontWeight.Bold, fontSize = 18.sp)
        Spacer(Modifier.height(6.dp))
        OutlinedTextField(label, { label = it }, label = { Text(t("اسم (البيت، الشغل...)", "Name (Home, Work...)")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(host, { host = it }, label = { Text(t("عنوان الراوتر", "Router address")) }, singleLine = true, modifier = Modifier.weight(1f),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
            Spacer(Modifier.width(8.dp))
            Button(enabled = !detecting, onClick = {
                detecting = true
                scope.launch {
                    var found: RouterDetector.Guess? = null
                    for (c in listOf(host) + RouterDetector.candidates(link.gateway)) { found = RouterDetector.detect(c); if (found != null) break }
                    detecting = false
                    if (found != null) { host = found.address; kind = found.kind; detected = found.label } else detected = ""
                }
            }) { Text(if (detecting) "..." else t("اكتشف", "Detect")) }
        }
        detected?.let { Text(if (it.isEmpty()) t("ما لقيتش راوتر. اتأكد إنك على الواي فاي.", "No router found. Make sure you're on Wi-Fi.") else t("لقيت: $it", "Found: $it"), color = if (it.isEmpty()) Warn else Good) }
        Spacer(Modifier.height(6.dp))
        Text(t("نوع الراوتر", "Router type"), style = MaterialTheme.typography.labelMedium)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(RouterKind.ZTE_H188A to "ZTE H188A", RouterKind.ZTE_GENERIC to "ZTE", RouterKind.TR064 to "TR-064 / FRITZ!Box", RouterKind.OPENWRT to "OpenWrt", RouterKind.GENERIC to t("تاني", "Other")).forEach { (k, n) ->
                FilterChip(kind == k, { kind = k }, { Text(n) })
            }
        }
        OutlinedTextField(user, { user = it }, label = { Text(t("اسم المستخدم", "Username")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PrimaryButton(t("حفظ", "Save")) {
                vm.wa.routers.reset()
                vm.wa.routers.saveProfile(label.ifBlank { defaultLabel }, kind, host.trim(), user.trim(), null, false, link, existing?.id)
                vm.routerLoggedOut()
                onDone()
            }
            if (onCancel != null) TextButton(onClick = onCancel) { Text(t("إلغاء", "Cancel")) }
        }
    }
}

@Composable
private fun LoginCard(vm: MainViewModel, p: RouterProfile, go: (String) -> Unit, focus: FocusRequester) {
    val saved = remember(p.id, p.encPassword) { vm.wa.routers.savedPassword(p) }
    var pass by remember(p.id) { mutableStateOf(saved ?: "") }
    var user by remember(p.id) { mutableStateOf(p.username) }
    var show by remember { mutableStateOf(false) }
    var rememberMe by remember(p.id) { mutableStateOf(saved != null) }
    var fromLabel by remember(p.id) { mutableStateOf<String?>(null) }
    var scanning by remember { mutableStateOf(false) }
    var scanResult by remember { mutableStateOf<LabelInfo?>(null) }
    var scanError by remember { mutableStateOf(false) }
    var webBusy by remember { mutableStateOf(false) }
    var webError by remember { mutableStateOf<WebLogin.Outcome?>(null) }
    var autoBusy by remember { mutableStateOf(false) }
    val state by vm.router.collectAsState()
    val link by vm.link.collectAsState()
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    // With a saved password and no «خروج», sign in by itself instead of waiting for a tap.
    LaunchedEffect(p.id) {
        if (saved != null && !vm.wa.routers.signedOut && !webBusy) {
            webBusy = true; autoBusy = true; webError = null
            vm.quietSignIn { ok ->
                webBusy = false; autoBusy = false
                if (!ok) webError = vm.wa.routers.lastQuietOutcome
            }
        }
    }

    fun read(uri: Uri, deleteAfter: File?) {
        scanning = true; scanError = false
        scope.launch {
            val r = runCatching { LabelScanner.scan(ctx, uri) }.getOrNull()
            deleteAfter?.delete() // the photo is never kept
            scanning = false
            if (r == null || r.isEmpty) scanError = true else scanResult = r
        }
    }
    val photoFile = remember { File(File(ctx.cacheDir, "scan").apply { mkdirs() }, "label.jpg") }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        if (ok) read(FileProvider.getUriForFile(ctx, ctx.packageName + ".files", photoFile), photoFile) else photoFile.delete()
    }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> if (uri != null) read(uri, null) }

    AppCard {
        Text(t("تسجيل الدخول للراوتر", "Sign in to the router"), fontWeight = FontWeight.Bold, fontSize = 18.sp)
        Text(t("المطلوب بيانات صفحة الراوتر اللي على الاستيكر في ظهر الراوتر، مش كلمة سر الواي فاي. صوّر الاستيكر والتطبيق يقراه.",
            "Use the router page login from the sticker on the back of the router, not the Wi-Fi password. Photograph the sticker and the app reads it."),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PrimaryButton(if (scanning) t("بقرا...", "Reading...") else t("صوّر ظهر الراوتر", "Scan router label"), enabled = !scanning, icon = Icons.Filled.PhotoCamera) {
                camera.launch(FileProvider.getUriForFile(ctx, ctx.packageName + ".files", photoFile))
            }
            SecondaryButton(t("من الصور", "From photos"), enabled = !scanning, icon = Icons.Filled.Image) {
                gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            }
        }
        if (scanError) Text(t("ما قدرتش أقرا البيانات. قرّب الموبايل من الاستيكر ونوّر كويس، أو اكتبها بإيدك.",
            "Couldn't read the details. Hold the phone closer with good light, or type them in."), color = Warn, style = MaterialTheme.typography.bodySmall)
        OutlinedTextField(user, { user = it }, label = { Text(t("اسم المستخدم", "Username")) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, autoCorrectEnabled = false, capitalization = KeyboardCapitalization.None))
        OutlinedTextField(pass, { pass = it; fromLabel = null }, label = { Text(t("كلمة سر الراوتر", "Router password")) }, singleLine = true, modifier = Modifier.fillMaxWidth().focusRequester(focus),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false, capitalization = KeyboardCapitalization.None),
            visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = { IconButton(onClick = { show = !show }) { Icon(if (show) Icons.Filled.VisibilityOff else Icons.Filled.Visibility, null) } })
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(rememberMe, { rememberMe = it }); Text(t("افتكرني (كلمة السر بتتحفظ مشفّرة على الموبايل بس)", "Remember me (stored encrypted on this phone only)"), style = MaterialTheme.typography.bodySmall)
        }
        if (fromLabel != null && fromLabel == pass && state.error?.reason == FailReason.WRONG_PASSWORD) {
            Text(t("كلمة السر اللي على الاستيكر ما نفعتش، فغالبًا اتغيّرت قبل كده. اكتب كلمة السر اللي غيّرتها، أو ادخل من «صفحة الراوتر». لو نسيتها خالص، الحل ضبط المصنع من زرار Reset في ظهر الراوتر، وده بيمسح إعدادات النت وممكن تحتاج WE يرجّعوها.",
                "The sticker password didn't work, so it was probably changed. Type the password you set, or use the router page. If you've forgotten it, the only way is a factory reset with the Reset button on the back, which erases the internet settings."),
                color = Danger, style = MaterialTheme.typography.bodySmall)
        }
        fun signInNow() {
            if (p.adapterId == RouterKind.ZTE_H188A.name || p.adapterId == RouterKind.ZTE_GENERIC.name || p.adapterId == RouterKind.GENERIC.name) {
                // ZTE firmware changes how its login page scrambles the password, so let the router's own page sign in.
                if (user.trim() != p.username) {
                    vm.wa.routers.saveProfile(p.label, RouterKind.valueOf(p.adapterId), p.host, user.trim(), saved, saved != null, link, p.id)
                    vm.wa.routers.reset()
                }
                val u = user.trim(); val pw = pass; val rem = rememberMe
                // not on Wi-Fi: say so at once instead of waiting a minute for a router the phone can't reach
                if (com.elgamal.wifimanager.net.LanNet.surelyNoWifi(ctx)) { webError = WebLogin.Outcome.NoPage("no-wifi"); return }
                webBusy = true; webError = null
                scope.launch {
                    val prof = runCatching { vm.wa.routers.fixHost() }.getOrNull() ?: vm.wa.routers.active() ?: p
                    val r = WebLogin.signIn(ctx, com.elgamal.wifimanager.router.RouterHttp.normalize(prof.host), u, pw) {
                        vm.wa.routers.useBrowserSession(vm.wa.routers.active() ?: prof)
                    }
                    webBusy = false
                    if (r is WebLogin.Outcome.Ok) {
                        val cur = vm.wa.routers.active() ?: prof
                        runCatching { vm.wa.routers.saveProfile(cur.label, RouterKind.valueOf(cur.adapterId), cur.host, u, if (rem) pw else null, rem, link, cur.id) }
                        vm.refreshRouter()
                    } else webError = r
                }
                return
            }
            vm.routerRun { s ->
                val prof = if (user.trim() != p.username) vm.wa.routers.saveProfile(p.label, RouterKind.valueOf(p.adapterId), p.host, user.trim(), saved, saved != null, link, p.id).also { vm.wa.routers.reset() } else p
                vm.wa.routers.login(prof, pass)
                vm.wa.routers.saveProfile(prof.label, RouterKind.valueOf(prof.adapterId), prof.host, prof.username, if (rememberMe) pass else null, rememberMe, link, prof.id)
                s
            }.invokeOnCompletion { vm.refreshRouter() }
        }
        val err = state.error?.reason
        if (!state.busy && pass.isNotEmpty() && err in setOf(FailReason.WRONG_PASSWORD, FailReason.LOGIN_NOT_CONFIRMED, FailReason.UNKNOWN_FIRMWARE, FailReason.HTTP_ERROR)) {
            val alt = ZteLogin.alternateUsername(user)
            fun tryAlt(u: String) {
                vm.routerRun { s ->
                    vm.wa.routers.loginAlternate(p, u, pass)
                    vm.wa.routers.saveProfile(p.label, RouterKind.valueOf(p.adapterId), p.host, u.trim(), if (rememberMe) pass.trim() else null, rememberMe, link, p.id)
                    s
                }.invokeOnCompletion { vm.refreshRouter() }
            }
            Text(t("جرّب تاني بطريقة تانية", "Try another way"), fontWeight = FontWeight.Medium)
            Text(t("كل زرار هنا محاولة دخول واحدة. الراوتر ممكن يقفل الدخول دقيقة لو المحاولات الغلط كترت.",
                "Each button is one sign-in attempt. The router may lock sign-in for a minute after several wrong tries."),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SecondaryButton(t("نفس البيانات بطريقة تانية", "Same details, other method")) { tryAlt(user) }
                SecondaryButton(t("جرّب باسم $alt", "Try username $alt")) { user = alt; tryAlt(alt) }
            }
        }
        if (webBusy) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(if (autoBusy) t("بدخل الراوتر لوحدي بالباسورد المحفوظ... (ممكن ياخد دقيقة)", "Signing in to the router by myself with the saved password... (may take a minute)")
                else t("بسجّل دخول بنفس طريقة صفحة الراوتر في المتصفح... (ممكن ياخد دقيقة)", "Signing in the same way the router page does in the browser... (may take a minute)"), fontWeight = FontWeight.Medium)
        }
        webError?.let { e ->
            Text(
                when (e) {
                    is WebLogin.Outcome.Rejected -> if (busySession(e.pageMessage + " " + e.shape))
                        t("الراوتر رافض الدخول عشان في جلسة تانية مفتوحة عليه (الراوتر ده بيسمح بدخول واحد بس في نفس الوقت). اقفل صفحة الراوتر في كروم أو على أي جهاز تاني، استنى دقيقة، واضغط «حاول تاني».",
                            "The router refused because another session is open on it (it allows one sign-in at a time). Close the router page in Chrome or on any other device, wait a minute, and tap \"Try again\".")
                    else t("الراوتر ما قبلش الدخول.", "The router didn't accept the sign-in.") +
                        (if (e.pageMessage.isNotBlank()) t(" صفحة الراوتر بتقول: ", " The router page says: ") + e.pageMessage else "") +
                        t(" اتأكد إن اسم المستخدم والباسورد هما نفس اللي بتدخل بيهم في كروم.", " Check the username and password are the ones you use in Chrome.")
                    is WebLogin.Outcome.NoForm -> t("صفحة الراوتر فتحت بس ما لقيتش فيها خانة الباسورد. اضغط «انسخ التفاصيل» وابعتهالي.", "The router page opened but no password box was found. Tap \"Copy details\" and send them.")
                    is WebLogin.Outcome.NoPage -> if (e.detail.contains("no-wifi"))
                        t("الموبايل مش متوصّل بواي فاي دلوقتي، فمش هيقدر يوصل للراوتر. وصّل الموبايل بواي فاي البيت واضغط «دخول».",
                            "The phone isn't on Wi-Fi right now, so it can't reach the router. Connect to the home Wi-Fi and tap Sign in.")
                    else if (e.detail.contains("net:mobile") || e.detail.contains("wifi-no-internet"))
                        t("الموبايل متوصّل بالواي فاي بس أندرويد شايف إن الواي فاي ده مفيهوش نت، فبيبعت الطلبات على الموبايل داتا. التطبيق حاول يبعت للراوتر على الواي فاي والراوتر ما ردّش. اقفل الموبايل داتا دقيقة واضغط «حاول تاني».",
                            "The phone is on Wi-Fi but Android thinks it has no internet, so it prefers mobile data. The app tried the router over Wi-Fi and it didn't answer. Turn mobile data off for a minute and tap \"Try again\".")
                    else if (e.detail.contains("ERR_CONNECTION_TIMED_OUT") || e.detail.contains("ERR_ADDRESS_UNREACHABLE") || e.detail.contains("ERR_CONNECTION_REFUSED") || e.detail.contains("err:-8") || e.detail.contains("err:-6"))
                        t("الموبايل على الواي فاي، بس مفيش رد من الراوتر على العنوان ${p.host}. اتأكد إن الواي فاي ده جاي من الراوتر نفسه مش من مقوّي، وإن العنوان صح، واضغط «حاول تاني».",
                            "The phone is on Wi-Fi, but nothing answers at ${p.host}. Check this Wi-Fi comes from the router itself and not an extender, that the address is right, and tap \"Try again\".")
                    else if (e.detail.startsWith("no answer"))
                        t("الراوتر ما ردّش على التطبيق لمدة دقيقة، وده بيحصل لما يكون مشغول أو صفحته مفتوحة في كروم. اقفل صفحة الراوتر في كروم لو مفتوحة، واضغط «دخول» تاني بعد دقيقة.",
                            "The router didn't answer the app for a minute. This happens when it's busy or its page is open in Chrome. Close the router page in Chrome if it's open, and tap Sign in again after a minute.")
                    else t("صفحة الراوتر ما فتحتش جوه التطبيق (${e.detail}). اتأكد إنك على واي فاي البيت.", "The router page didn't open inside the app (${e.detail}). Make sure you're on the home Wi-Fi.")
                    is WebLogin.Outcome.Cert -> t("الراوتر بيفتح بـ https وشهادة عاملها لنفسه، والموبايل مش بيثق فيها لوحده. لو ده راوتر البيت بتاعك (${e.host}) اضغط «أثق في الراوتر ده» وهحاول تاني.",
                        "The router answers on https with its own certificate, which the phone doesn't trust by itself. If this is your home router (${e.host}), tap \"Trust this router\" and I'll try again.")
                    WebLogin.Outcome.Ok -> ""
                },
                color = Danger, style = MaterialTheme.typography.bodySmall
            )
            val details = "WebView: " + WebLogin.webViewVersion(ctx) + when (e) {
                is WebLogin.Outcome.NoForm -> "\n" + e.shape
                is WebLogin.Outcome.NoPage -> "\n" + e.detail
                is WebLogin.Outcome.Rejected -> "\n" + e.shape
                is WebLogin.Outcome.Cert -> "\ncert " + e.fingerprint.take(16)
                else -> ""
            }
            Text(details, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (e is WebLogin.Outcome.Cert) PrimaryButton(t("أثق في الراوتر ده", "Trust this router")) {
                com.elgamal.wifimanager.router.CertPins.trust(e.host, e.fingerprint)
                // This router lives on https: talk to it there directly, so changes aren't lost in an http-to-https hop.
                runCatching {
                    val cur = vm.wa.routers.active() ?: p
                    if (!cur.host.startsWith("https://"))
                        vm.wa.routers.saveProfile(cur.label, RouterKind.valueOf(cur.adapterId), "https://" + e.host, cur.username, saved, saved != null, link, cur.id)
                }
                vm.wa.routers.reset()
                webError = null
                signInNow()
            }
            if (e !is WebLogin.Outcome.Cert) PrimaryButton(t("حاول تاني", "Try again"), enabled = !webBusy && !state.busy) {
                webError = null
                if (pass.isNotEmpty()) signInNow()
                else {
                    webBusy = true; autoBusy = true
                    vm.quietSignIn { ok -> webBusy = false; autoBusy = false; if (!ok) webError = vm.wa.routers.lastQuietOutcome }
                }
            }
            if (e is WebLogin.Outcome.NoForm || e is WebLogin.Outcome.NoPage || e is WebLogin.Outcome.Rejected) SecondaryButton(t("انسخ التفاصيل", "Copy details")) {
                val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("router page", details))
            }
            SecondaryButton(t("افتح صفحة الراوتر في المتصفح", "Open router page in browser")) {
                runCatching { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(com.elgamal.wifimanager.router.RouterHttp.normalize(p.host)))) }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PrimaryButton(t("دخول", "Sign in"), enabled = pass.isNotEmpty() && user.isNotBlank() && !state.busy && !webBusy) {
                signInNow()
            }
            SecondaryButton(t("ادخل من صفحة الراوتر", "Use router page")) { go("routerweb/login") }
        }
        Text(t("لو الدخول من التطبيق ما نفعش مع نسخة راوترك، ادخل من «صفحة الراوتر» وهكمل أنا من جلستك.", "If the app's sign-in doesn't work with your firmware, sign in on the router page and the app continues from that session."),
            style = MaterialTheme.typography.bodySmall)
    }

    scanResult?.let { r ->
        var su by remember(r) { mutableStateOf(r.username ?: "") }
        var sp by remember(r) { mutableStateOf(r.password ?: "") }
        AlertDialog(onDismissRequest = { scanResult = null }, title = { Text(t("اللي قريته من الاستيكر", "Read from the label")) },
            text = {
                Column {
                    Text(t("راجع الحروف، الكاميرا ممكن تلخبط بين 0 وO أو 1 وl.", "Check the characters; the camera can mix up 0/O or 1/l."), style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(su, { su = it }, label = { Text(t("اسم المستخدم", "Username")) }, singleLine = true)
                    OutlinedTextField(sp, { sp = it }, label = { Text(t("كلمة سر الراوتر", "Router password")) }, singleLine = true)
                    if (r.password == null) Text(t("ما لقيتش كلمة سر صفحة الراوتر على الاستيكر.", "No router page password found on the label."), color = Warn, style = MaterialTheme.typography.bodySmall)
                    if (r.ssid != null || r.wifiKey != null) {
                        Spacer(Modifier.height(8.dp))
                        Text(t("الواي فاي الأصلي من المصنع (ممكن يكون اتغيّر):", "Factory Wi-Fi (may have been changed):"), fontWeight = FontWeight.Medium)
                        r.ssid?.let { Text(t("اسم الشبكة: ", "Network: ") + it, fontFamily = FontFamily.Monospace) }
                        r.wifiKey?.let { Text(t("كلمة السر: ", "Password: ") + it, fontFamily = FontFamily.Monospace) }
                    }
                    r.address?.let { Text(t("عنوان الراوتر: ", "Router address: ") + it, style = MaterialTheme.typography.bodySmall) }
                }
            },
            confirmButton = {
                Button(enabled = sp.isNotBlank() || su.isNotBlank(), onClick = {
                    if (su.isNotBlank()) user = su.trim()
                    if (sp.isNotBlank()) { pass = sp.trim(); fromLabel = pass }
                    scanResult = null
                }) { Text(t("استخدم", "Use")) }
            },
            dismissButton = { TextButton(onClick = { scanResult = null }) { Text(t("إلغاء", "Cancel")) } })
    }
}

@Composable
private fun WifiCard(w: WifiConfig, onNewPassword: () -> Unit, onEdit: () -> Unit) {
    var show by remember { mutableStateOf(false) }
    AppCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(w.ssid.ifBlank { "—" }, fontWeight = FontWeight.Bold)
                Text("${w.band}${w.channel?.let { " · " + t("قناة", "ch") + " $it" } ?: ""}${w.security?.let { " · $it" } ?: ""}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (w.isGuest) Pill(t("ضيوف", "Guest"), MaterialTheme.colorScheme.secondary)
            if (w.enabled == false) Pill(t("مقفولة", "Off"), MaterialTheme.colorScheme.outline)
            if (w.hidden == true) Pill(t("مخفية", "Hidden"), Warn)
        }
        if (w.password != null) Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (show) w.password else "••••••••", fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f))
            IconButton(onClick = { show = !show }) { Icon(if (show) Icons.Filled.VisibilityOff else Icons.Filled.Visibility, t("إظهار", "Show")) }
            val ps = PasswordCheck.check(w.password, w.ssid).strength
            Pill(strengthLabel(ps), strengthColor(ps))
        }
        Row {
            TextButton(onClick = onNewPassword) { Text(t("كلمة سر جديدة قوية", "New strong password")) }
            TextButton(onClick = onEdit) { Text(t("تعديل الاسم / كلمة السر / الإخفاء", "Edit name / password / hidden")) }
        }
    }
}

@Composable
fun strengthLabel(s: PasswordCheck.Strength) = when (s) {
    PasswordCheck.Strength.VERY_WEAK -> t("ضعيفة جدًا", "Very weak"); PasswordCheck.Strength.WEAK -> t("ضعيفة", "Weak")
    PasswordCheck.Strength.OK -> t("مقبولة", "OK"); PasswordCheck.Strength.STRONG -> t("قوية", "Strong")
}

fun strengthColor(s: PasswordCheck.Strength) = when (s) {
    PasswordCheck.Strength.VERY_WEAK, PasswordCheck.Strength.WEAK -> Danger; PasswordCheck.Strength.OK -> Warn; PasswordCheck.Strength.STRONG -> Good
}

@Composable
private fun SecurityCard(model: String?, firmware: String?, wifi: List<WifiConfig>, ssid: String?) {
    val ar = LocalAr.current
    val issues = SecurityCheck.matchFirmware(model, firmware)
    val maybe = if (firmware == null) SecurityCheck.possibleForModel(model) else emptyList()
    val weak = wifi.filter { !it.isGuest && it.password != null && PasswordCheck.check(it.password, it.ssid).strength <= PasswordCheck.Strength.WEAK }
    val oldSec = wifi.filter { it.security?.contains("WEP", true) == true || it.security?.contains("TKIP", true) == true || it.security.equals("None", true) }
    SectionTitle(t("فحص الأمان", "Security check"))
    AppCard {
        if (issues.isEmpty() && maybe.isEmpty() && weak.isEmpty() && oldSec.isEmpty()) {
            Text(t("مفيش مشاكل معروفة للموديل والنسخة دي في قايمة التطبيق.", "No known issues for this model and firmware in the app's list."), color = Good, fontWeight = FontWeight.Medium)
        }
        issues.forEach { i ->
            Text("${i.id} · ${i.severity}", color = Danger, fontWeight = FontWeight.Bold)
            Text(if (ar) i.titleAr else i.titleEn)
            Text(if (ar) i.adviceAr else i.adviceEn, style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(8.dp))
        }
        maybe.forEach { i ->
            Text("${i.id}", color = Warn, fontWeight = FontWeight.Bold)
            Text(t("الموديل ده عليه ثغرة معروفة في بعض النسخ. ما قدرتش أقرا نسخة البرنامج، فاتأكد منها في صفحة الراوتر (الحالة ← معلومات الجهاز).", "This model has a known flaw in some firmware versions. I couldn't read the firmware version; check it on the router page (Status → Device info)."))
            Spacer(Modifier.height(8.dp))
        }
        weak.forEach { w -> Text(t("كلمة سر «${w.ssid}» ضعيفة. اضغط تعديل واختار «اقترح كلمة سر قوية».", "The password of \"${w.ssid}\" is weak. Tap Edit and choose \"Suggest a strong password\"."), color = Danger) }
        oldSec.forEach { w -> Text(t("تشفير «${w.ssid}» قديم (${w.security}). غيّره لـ WPA2-AES أو WPA3 من صفحة الراوتر.", "\"${w.ssid}\" uses old encryption (${w.security}). Switch to WPA2-AES or WPA3 on the router page."), color = Danger) }
        Text(t("قايمة الثغرات جوه التطبيق، آخر تحديث ${SecurityCheck.LIST_UPDATED}. مش بتتحدث لوحدها من النت.", "The flaw list is built into the app, last updated ${SecurityCheck.LIST_UPDATED}. It doesn't update itself online."),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun WifiEditDialog(vm: MainViewModel, p: RouterProfile, w: WifiConfig, go: (String) -> Unit, freshPassword: Boolean = false, onDismiss: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var ssid by remember { mutableStateOf(w.ssid) }
    var pass by remember { mutableStateOf(if (freshPassword) PasswordCheck.generate(14) else w.password ?: "") }
    var hidden by remember { mutableStateOf(w.hidden == true) }
    val adapter = vm.wa.routers.current()
    val native = adapter != null && Capability.WIFI_WRITE in adapter.capabilities
    val check = PasswordCheck.check(pass, ssid)
    val title = t("إعدادات SSID", "SSID settings")
    AlertDialog(onDismissRequest = onDismiss, title = { Text(w.band + " · " + w.ssid) },
        text = {
            Column {
                OutlinedTextField(ssid, { ssid = it }, label = { Text(t("اسم الشبكة", "Network name")) }, singleLine = true)
                OutlinedTextField(pass, { pass = it }, label = { Text(t("كلمة السر (٨ حروف على الأقل)", "Password (min 8 characters)")) }, singleLine = true, isError = pass.isNotEmpty() && pass.length < 8)
                if (pass.isNotEmpty()) Pill(strengthLabel(check.strength), strengthColor(check.strength))
                Row {
                    TextButton(onClick = { pass = PasswordCheck.generate(14) }) { Text(t("اقترح كلمة سر قوية", "Suggest a strong password")) }
                    TextButton(enabled = pass.isNotEmpty(), onClick = {
                        val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                        cm.setPrimaryClip(android.content.ClipData.newPlainText("Wi-Fi", pass))
                    }) { Text(t("انسخها", "Copy")) }
                }
                Row(verticalAlignment = Alignment.CenterVertically) { Switch(hidden, { hidden = it }); Spacer(Modifier.width(8.dp)); Text(t("إخفاء الشبكة", "Hide network")) }
                Text(t("لو غيّرت كلمة السر، كل الأجهزة هتفصل ولازم تدخل الجديدة عليها. التطبيق بيحفظ الإعدادات القديمة قبل أول تغيير عشان ترجعها لو حبيت.",
                    "Changing the password disconnects every device until you enter the new one. The app keeps the old settings before the first change so you can restore them."),
                    style = MaterialTheme.typography.bodySmall)
                if (!native) Text(t("هتتفتح صفحة الراوتر والتطبيق يملا الخانات، وأنت تضغط «تطبيق».", "The router page opens with the fields filled; you press Apply."), style = MaterialTheme.typography.bodySmall, color = Warn)
            }
        },
        confirmButton = {
            Button(enabled = ssid.isNotBlank() && (pass.isEmpty() || pass.length >= 8), onClick = {
                vm.wa.routers.snapshotBeforeChange(p, w)
                val newPass = pass.takeIf { it.isNotEmpty() && it != w.password }
                val newSsid = ssid.takeIf { it != w.ssid }
                val newHidden = hidden.takeIf { it != (w.hidden == true) }
                if (native) {
                    vm.routerRun { s -> adapter!!.setWifi(w.id, newSsid, newPass, newHidden, null); s.copy(message = "OK") }.invokeOnCompletion { vm.refreshRouter() }
                } else {
                    PendingWrite.title = title
                    PendingWrite.values = buildMap {
                        newSsid?.let { put(PageAssistant.Field.SSID, it) }
                        newPass?.let { put(PageAssistant.Field.PASSWORD, it) }
                        newHidden?.let { put(PageAssistant.Field.HIDDEN, if (it) "1" else "0") }
                    }
                    if (PendingWrite.values.isNotEmpty()) go("routerweb/apply")
                }
                onDismiss()
            }) { Text(t("حفظ", "Save")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(t("إلغاء", "Cancel")) } })
}

@Composable
private fun GuestDialog(vm: MainViewModel, p: RouterProfile, go: (String) -> Unit, onDismiss: () -> Unit) {
    val state by vm.router.collectAsState()
    val settings by vm.store.settings.collectAsState()
    val guestCfg = state.wifi.firstOrNull { it.isGuest }
    var ssid by remember { mutableStateOf(guestCfg?.ssid?.ifBlank { null } ?: "Guest") }
    var pass by remember { mutableStateOf(vm.wa.routers.newGuestPassword()) }
    var hours by remember { mutableStateOf(settings.guestHours) }
    val adapter = vm.wa.routers.current()
    val native = adapter != null && Capability.GUEST in adapter.capabilities && guestCfg != null
    val title = t("شبكة الضيوف (SSID2)", "Guest network (SSID2)")
    AlertDialog(onDismissRequest = onDismiss, title = { Text(t("شبكة ضيوف", "Guest network")) },
        text = {
            Column {
                OutlinedTextField(ssid, { ssid = it }, label = { Text(t("اسم شبكة الضيوف", "Guest network name")) }, singleLine = true)
                OutlinedTextField(pass, { pass = it }, label = { Text(t("كلمة السر", "Password")) }, singleLine = true)
                Text(t("المدة", "Duration"), style = MaterialTheme.typography.labelMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { listOf(2, 4, 8, 24).forEach { h -> FilterChip(hours == h, { hours = h }, { Text("${h}h") }) } }
                if (!native) Text(t("الراوتر هيتفتح في التطبيق: افتح «شبكة الضيوف» أو SSID2، اضغط «املا الخانات» وبعدها «تطبيق». ولما المدة تخلص هيجيلك تنبيه تقفلها بضغطة.",
                    "The router page opens: go to Guest network or SSID2, tap \"Fill fields\", then Apply. When the time is up you'll get a reminder to turn it off."),
                    style = MaterialTheme.typography.bodySmall, color = Warn)
            }
        },
        confirmButton = {
            Button(enabled = ssid.isNotBlank() && pass.length >= 8, onClick = {
                vm.store.updateSettings { it.copy(guestHours = hours) }
                val cfg = guestCfg ?: WifiConfig("guest", "2.4 GHz", ssid, pass, false, null, null, true, true)
                vm.wa.routers.startGuest(p, cfg.copy(ssid = ssid), pass, hours)
                com.elgamal.wifimanager.work.Scheduler.apply(vm.wa, vm.store.settings.value)
                if (native) {
                    vm.routerRun { s -> adapter!!.setWifi(guestCfg!!.id, ssid, pass, false, null, true); s.copy(message = "OK") }.invokeOnCompletion { vm.refreshRouter() }
                } else {
                    PendingWrite.title = title
                    PendingWrite.values = mapOf(PageAssistant.Field.SSID to ssid, PageAssistant.Field.PASSWORD to pass, PageAssistant.Field.ENABLE to "1")
                    go("routerweb/apply")
                }
                onDismiss()
            }) { Text(t("افتح", "Open")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(t("إلغاء", "Cancel")) } })
}

@Composable
private fun RestoreDialog(vm: MainViewModel, p: RouterProfile, go: (String) -> Unit, onDismiss: () -> Unit) {
    val snaps = vm.wa.routers.snapshots(p)
    val adapter = vm.wa.routers.current()
    val native = adapter != null && Capability.WIFI_WRITE in adapter.capabilities
    val title = t("إعدادات SSID", "SSID settings")
    AlertDialog(onDismissRequest = onDismiss, title = { Text(t("رجّع الإعدادات القديمة", "Restore previous settings")) },
        text = {
            Column {
                snaps.forEach { s ->
                    Text("${s.ssid} · ${java.text.DateFormat.getDateTimeInstance().format(java.util.Date(s.time))}", fontWeight = FontWeight.Medium)
                }
                Text(t("هرجّع اسم الشبكة وكلمة السر والإخفاء زي ما كانوا قبل أول تغيير من التطبيق. كل الأجهزة هتفصل وترجع.", "Restores the network name, password and hidden setting from before the app's first change. Devices reconnect."),
                    style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            Button(onClick = {
                val s = snaps.first()
                val pass = SecretBox.decrypt(s.encPassword)
                if (native) vm.routerRun { st -> snaps.forEach { sn -> adapter!!.setWifi(sn.networkId, sn.ssid, SecretBox.decrypt(sn.encPassword), sn.hidden, null) }; st.copy(message = "OK") }
                else {
                    PendingWrite.title = title
                    PendingWrite.values = buildMap { put(PageAssistant.Field.SSID, s.ssid); pass?.let { put(PageAssistant.Field.PASSWORD, it) }; s.hidden?.let { put(PageAssistant.Field.HIDDEN, if (it) "1" else "0") } }
                    go("routerweb/apply")
                }
                onDismiss()
            }) { Text(t("رجّع", "Restore")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(t("إلغاء", "Cancel")) } })
}

// ---------- best settings ----------

@Composable
internal fun tuneTitle(i: TuneItem): String {
    val base = when (i.key) {
        TuneKey.CHANNEL_24 -> t("قناة ٢.٤ جيجا", "2.4 GHz channel")
        TuneKey.CHANNEL_5 -> t("قناة ٥ جيجا", "5 GHz channel")
        TuneKey.WIDTH_24 -> t("عرض القناة ٢.٤ جيجا", "2.4 GHz channel width")
        TuneKey.WIDTH_5 -> t("عرض القناة ٥ جيجا", "5 GHz channel width")
        TuneKey.SECURITY -> t("نوع الحماية", "Security type")
        TuneKey.ENCRYPTION -> t("التشفير", "Encryption")
        TuneKey.WPS -> t("زرار WPS", "WPS")
        TuneKey.TX_POWER_24 -> t("قوة الإرسال ٢.٤ جيجا", "2.4 GHz transmit power")
        TuneKey.TX_POWER_5 -> t("قوة الإرسال ٥ جيجا", "5 GHz transmit power")
        TuneKey.BAND_STEERING -> t("توجيه الأجهزة للشبكة الأسرع (Band steering)", "Band steering")
        TuneKey.UPNP -> t("UPnP", "UPnP")
        TuneKey.REMOTE_ACCESS -> t("فتح صفحة الراوتر من الإنترنت", "Router page open from the internet")
        TuneKey.FIRMWARE -> t("برنامج الراوتر", "Router firmware")
        TuneKey.DNS -> t("DNS", "DNS")
        TuneKey.ADMIN_PASSWORD -> t("باسورد صفحة الراوتر", "Router page password")
    }
    return if (i.label != null && (i.key == TuneKey.SECURITY || i.key == TuneKey.ENCRYPTION)) "$base (${i.label})" else base
}

@Composable
internal fun tuneValue(k: TuneKey, v: String?): String {
    if (v == null) return "?"
    return when (k) {
        TuneKey.CHANNEL_24, TuneKey.CHANNEL_5 -> if (v == "0") t("تلقائي", "auto") else v
        TuneKey.SECURITY -> when (v) {
            "None" -> t("مفتوحة من غير باسورد", "open, no password"); "Basic" -> t("WEP (قديم وضعيف)", "WEP (old, weak)")
            "WPA" -> "WPA"; "WPAand11i" -> "WPA/WPA2"; "11i" -> "WPA2"; else -> v.replace("11i", "WPA2")
        }
        TuneKey.ENCRYPTION -> v.replace("Encryption", "").replace("and", "+")
        TuneKey.WPS, TuneKey.BAND_STEERING, TuneKey.UPNP, TuneKey.REMOTE_ACCESS -> when (v) { "1" -> t("شغّال", "on"); "0" -> t("مقفول", "off"); else -> v }
        TuneKey.TX_POWER_24, TuneKey.TX_POWER_5 -> v.toIntOrNull()?.let { "$it٪" } ?: v
        else -> v
    }
}

@Composable
internal fun tuneReason(i: TuneItem): String = when (i.key) {
    TuneKey.CHANNEL_24, TuneKey.CHANNEL_5 -> if (i.status == TuneStatus.CHANGE)
        t("الشبكات اللي حواليك زحمة على القناة الحالية (${i.label ?: "?"}٪)، والمقترحة فاضية أكتر.", "Neighbours crowd the current channel (${i.label ?: "?"}%); the suggested one is clearer.")
        else t("القناة كويسة بالنسبة للشبكات اللي حواليك.", "The channel is fine compared with networks nearby.")
    TuneKey.WIDTH_24 -> if (i.status == TuneStatus.CHANGE) t("في عمارة فيها شبكات كتير، ٢٠ ميجا على ٢.٤ أثبت وأقل تقطيع.", "With many neighbours, 20 MHz on 2.4 GHz is steadier.")
        else if (i.status == TuneStatus.INFO) t("الراوتر بيكتبها برقم مش مفهوم، فمش هغيّرها من هنا. الأحسن ٢٠ ميجا.", "The router stores this as a code I can't read safely; 20 MHz is best.") else t("مظبوطة.", "Fine.")
    TuneKey.WIDTH_5 -> if (i.status == TuneStatus.CHANGE) t("٨٠ ميجا على ٥ جيجا بتدي سرعة أعلى بكتير للأجهزة القريبة.", "80 MHz on 5 GHz gives much higher speed nearby.")
        else if (i.status == TuneStatus.INFO) t("الراوتر بيكتبها برقم مش مفهوم، فمش هغيّرها من هنا.", "Stored as a code I can't read safely.") else t("مظبوطة.", "Fine.")
    TuneKey.SECURITY -> when (i.current) {
        "None", "Basic" -> t("الشبكة دي محتاجة باسورد جديد بحماية WPA2، وده تعمله إنت من صفحة الراوتر. أنا مش بغيّر الباسوردات.", "This network needs a new WPA2 password, which you set on the router page. I never change passwords.")
        else -> if (i.status == TuneStatus.CHANGE) t("WPA2 لوحده أأمن وأسرع من الخليط القديم، والباسورد هيفضل زي ما هو.", "WPA2 alone is safer and faster than the old mix; the password stays the same.") else t("الحماية كويسة.", "Security is fine.")
    }
    TuneKey.ENCRYPTION -> if (i.status == TuneStatus.CHANGE) t("TKIP قديم وبيبطّأ الواي فاي لحد ٥٤ ميجا. AES أسرع وأأمن.", "TKIP is old and caps speed at 54 Mbps; AES is faster and safer.") else t("التشفير AES، كويس.", "AES, good.")
    TuneKey.WPS -> if (i.status == TuneStatus.CHANGE) t("WPS بيخلّي أي حد يدخل الشبكة من غير الباسورد لو وصل للراوتر، والأحسن يتقفل.", "WPS lets anyone near the router join without the password; best off.") else t("مقفول، كويس.", "Off, good.")
    TuneKey.TX_POWER_24, TuneKey.TX_POWER_5 -> if (i.status == TuneStatus.CHANGE) t("قوة الإرسال مش على الآخر، ورفعها بيوصّل الإشارة لأوض أبعد.", "Transmit power isn't at maximum; raising it reaches farther rooms.") else t("على الآخر.", "At maximum.")
    TuneKey.BAND_STEERING -> if (i.status == TuneStatus.CHANGE) t("الشبكتين بنفس الاسم، فتشغيله بيودّي الأجهزة القريبة على ٥ جيجا الأسرع لوحدها.", "Both bands share a name, so this moves nearby devices to faster 5 GHz.") else t("مش محتاج تغيير.", "No change needed.")
    TuneKey.UPNP -> if (i.status == TuneStatus.CHANGE) t("قفله أأمن. سيبه شغّال لو بتلعب أونلاين على بلايستيشن أو إكس بوكس.", "Off is safer. Leave it on if you game online on a console.") else t("مقفول.", "Off.")
    TuneKey.REMOTE_ACCESS -> if (i.status == TuneStatus.CHANGE) t("صفحة الراوتر مفتوحة من الإنترنت، وده خطر. قفلها مش بيأثر على النت ولا على خدمة WE.", "The router page is open from the internet, which is risky. Closing it doesn't affect your internet or WE's support.") else t("مقفولة، كويس.", "Closed, good.")
    TuneKey.FIRMWARE -> if (i.status == TuneStatus.INFO) t("النسخة دي عليها ثغرة معروفة. اطلب من خدمة عملاء WE تحديث برنامج الراوتر.", "This version has a known flaw. Ask WE support to update the router firmware.") else t("التحديث بيجي من WE نفسها.", "Updates come from WE.")
    TuneKey.DNS -> t("ده من WE. لو حابب تجرّب أسرع ممكن تحط 1.1.1.1 أو 8.8.8.8 من صفحة الراوتر.", "Set by WE. To try a faster one, set 1.1.1.1 or 8.8.8.8 on the router page.")
    TuneKey.ADMIN_PASSWORD -> when (i.status) {
        TuneStatus.INFO -> t("باسورد صفحة الراوتر ضعيف. غيّره بنفسك من صفحة الراوتر، أنا مش بغيّر الباسوردات.", "The router page password is weak. Change it yourself on the router page; I never change passwords.")
        TuneStatus.OK -> t("قوي.", "Strong.")
        else -> t("مش محفوظ عندي فمش عارف أحكم عليه.", "Not saved, so I can't judge it.")
    }
}

/** Values the user can pick for a setting the app read from the router, as (value written, label). Empty = not changeable here. */
@Composable
private fun tuneChoices(i: TuneItem): List<Pair<String, String>> {
    val f = i.field ?: return emptyList()
    if (i.status == TuneStatus.UNSUPPORTED) return emptyList()
    val onOff = listOf("1" to t("شغّال", "On"), "0" to t("مقفول", "Off"))
    return when (i.key) {
        TuneKey.WPS, TuneKey.UPNP, TuneKey.BAND_STEERING, TuneKey.REMOTE_ACCESS -> if (f.value == "0" || f.value == "1") onOff else emptyList()
        TuneKey.CHANNEL_24 -> if (f.value.toIntOrNull() == null) emptyList() else listOf("0" to t("تلقائي", "Auto")) + (i.allowed ?: (1..13).map { "$it" }).map { it to it }
        TuneKey.CHANNEL_5 -> if (f.value.toIntOrNull() == null) emptyList() else listOf("0" to t("تلقائي", "Auto")) + (i.allowed ?: listOf("36", "40", "44", "48")).map { it to it }
        TuneKey.SECURITY -> if (f.value in setOf("WPA", "11i", "WPAand11i")) listOf("11i" to "WPA2", "WPAand11i" to "WPA/WPA2") else emptyList()
        TuneKey.DNS -> listOf("1.1.1.1,1.0.0.1" to "Cloudflare (1.1.1.1)", "8.8.8.8,8.8.4.4" to "Google (8.8.8.8)")
        else -> emptyList()
    }
}

/** The router fields to write for a picked value (DNS fills both servers when the router has two boxes). */
private fun tuneWrites(i: TuneItem, value: String): List<Pair<TuneField, String>> {
    val f = i.field ?: return emptyList()
    if (i.key != TuneKey.DNS || !value.contains(",")) return listOf(f to value)
    val (a, b) = value.split(",", limit = 2)
    return if (i.alt != null) listOf(f to a, i.alt to b) else listOf(f to value)
}

@Composable
private fun TuneCard(vm: MainViewModel, go: (String) -> Unit) {
    val st by vm.tune.collectAsState()
    var picked by remember(st.items) { mutableStateOf(st.items.filter { it.status == TuneStatus.CHANGE }.map { it.id }.toSet()) }
    // the check runs by itself as soon as the router is open; no separate step
    val routerIn = vm.router.collectAsState().value.loggedIn
    androidx.compose.runtime.LaunchedEffect(routerIn) { if (routerIn && !st.scanned && !st.busy) vm.tuneScan() }
    var confirmApply by remember { mutableStateOf(false) }
    var confirmRestore by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<TuneItem?>(null) }
    var setTo by remember { mutableStateOf<Pair<TuneItem, Pair<String, String>>?>(null) } // item, (value, label)
    AppCard(onClick = { go("allsettings") }) {
        Text(t("كل إعدادات الراوتر", "Every router setting"), fontWeight = FontWeight.SemiBold)
        Text(t("كل صفحة في الراوتر وكل قيمة فيها، تشوفها وتغيّرها من هنا، وجنب كل واحدة اقتراح من الاختيارات اللي الراوتر نفسه بيدّيها.",
            "Every router page and value, to view and change here, with a suggestion from the router's own choices next to each."), style = MaterialTheme.typography.bodySmall)
    }
    SectionTitle(t("ظبط أحسن إعدادات", "Best settings"))
    AppCard {
        if (!st.scanned) {
            Text(t("هقرا إعدادات الراوتر وأقارنها بالأحسن وبالقنوات اللي حواليك، وأقولك «الحالي ← المقترح» لكل حاجة. مش هغيّر حاجة غير اللي تختاره، ومش هلمس أي باسورد.",
                "I read the router's settings, compare them with best practice and nearby channels, and show current → suggested. Nothing changes unless you pick it, and no password is touched."))
            Spacer(Modifier.height(8.dp))
        }
        if (st.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        st.error?.let { Text(routerErrorText(it), color = Danger) }
        st.restored?.let { ok -> Text(if (ok) t("رجّعت الإعدادات زي ما كانت.", "Settings are back as they were.") else t("ما قدرتش أرجّع كل حاجة. افتح «صفحة الراوتر» وراجعها.", "I couldn't restore everything. Check on the router page."), color = if (ok) Good else Danger) }
        if (st.results.isNotEmpty()) {
            val ok = st.results.count { it.value }
            Text(t("اتطبّق ${ok} من ${st.results.size}.", "Applied $ok of ${st.results.size}."), fontWeight = FontWeight.Bold, color = if (ok == st.results.size) Good else Warn)
            if (ok < st.results.size) Text(t("اللي ما اتطبّقش، الراوتر رفضه أو البرنامج بتاعه مش بيقبله من هنا. تقدر تغيّره من «صفحة الراوتر».", "What didn't apply was refused by the router; you can change it on the router page."), style = MaterialTheme.typography.bodySmall)
        }
        val changes = st.items.filter { it.status == TuneStatus.CHANGE }
        if (st.scanned && !st.busy) Text(
            when {
                changes.isNotEmpty() -> t("فيه ${changes.size} حاجة ممكن تتحسن. علّم اللي عاوزه واضغط «طبّق المختار».", "${changes.size} settings could be better. Tick what you want and tap Apply selected.")
                st.items.any { it.status == TuneStatus.UNSUPPORTED } -> t("ما لقيتش حاجة أغيّرها في اللي قدرت أقراه، بس ${st.items.count { it.status == TuneStatus.UNSUPPORTED }} إعدادات ما قدرتش أقراها من الراوتر لسه.",
                    "Nothing to change in what I could read, but ${st.items.count { it.status == TuneStatus.UNSUPPORTED }} settings couldn't be read from the router yet.")
                else -> t("كل اللي أقدر أغيّره مظبوط.", "Everything I can change is already fine.")
            },
            fontWeight = FontWeight.Bold)
        if (st.scanned && st.items.any { tuneChoices(it).isNotEmpty() }) Text(t("وتقدر تغيّر أي إعداد بنفسك من زرار «غيّر» اللي تحته.", "You can also change any setting yourself with its Change button."), style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(4.dp))
        val order = listOf(TuneStatus.CHANGE, TuneStatus.INFO, TuneStatus.OK, TuneStatus.UNSUPPORTED)
        st.items.sortedBy { order.indexOf(it.status) }.forEach { i ->
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.Top) {
                if (i.status == TuneStatus.CHANGE) Checkbox(i.id in picked, { c -> picked = if (c) picked + i.id else picked - i.id })
                else Text(when (i.status) { TuneStatus.OK -> "✓"; TuneStatus.INFO -> "!"; else -> "–" },
                    Modifier.width(48.dp).padding(top = 2.dp), color = when (i.status) { TuneStatus.OK -> Good; TuneStatus.INFO -> Warn; else -> MaterialTheme.colorScheme.onSurfaceVariant },
                    fontWeight = FontWeight.Bold, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                Column(Modifier.weight(1f)) {
                    Text(tuneTitle(i), fontWeight = FontWeight.Medium)
                    when (i.status) {
                        TuneStatus.CHANGE -> Text(t("الحالي: ", "Now: ") + tuneValue(i.key, i.current) + "  ←  " + t("المقترح: ", "Suggested: ") + tuneValue(i.key, i.suggested), color = Warn, fontWeight = FontWeight.Medium)
                        TuneStatus.UNSUPPORTED -> {}
                        else -> if (i.current != null && i.key != TuneKey.ADMIN_PASSWORD) Text(t("الحالي: ", "Now: ") + tuneValue(i.key, i.current))
                    }
                    Text(if (i.status == TuneStatus.UNSUPPORTED) t("راوترك مش بيسمح للتطبيق يغيّر الإعداد ده.", "Your router doesn't let the app change this setting.") else tuneReason(i),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (tuneChoices(i).isNotEmpty() && !st.busy) TextButton(onClick = { editing = i }, contentPadding = PaddingValues(0.dp)) { Text(t("غيّر", "Change")) }
                    st.results[i.id]?.let { ok -> Text(if (ok) t("✓ اتطبّق", "✓ applied") else t("✗ ما اتطبّقش", "✗ not applied"), color = if (ok) Good else Danger, style = MaterialTheme.typography.bodySmall) }
                    if (st.results[i.id] == false) st.failInfo[i.id]?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        if (!st.scanned) PrimaryButton(if (st.busy) t("بفحص الراوتر...", "Checking the router...") else t("افحص إعدادات الراوتر", "Check router settings"), Modifier.fillMaxWidth(), enabled = !st.busy) { vm.tuneScan() }
        else {
            val n = changes.count { it.id in picked }
            if (changes.isNotEmpty()) {
                PrimaryButton(t("صلّح كل حاجة ($n)", "Fix everything ($n)"), Modifier.fillMaxWidth(), enabled = !st.busy && n > 0) {
                    vm.tuneApply(st.items.filter { it.status == TuneStatus.CHANGE && it.id in picked }.map { it.id }.toSet())
                }
                Text(t("بحفظ الإعدادات القديمة الأول، ومش بغيّر أي باسورد. الواي فاي ممكن يفصل دقيقة وهو بيطبّق.",
                    "I save the old settings first and change no password. Wi-Fi may drop for a minute while it applies."),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else Text(t("مفيش حاجة محتاجة تتصلّح في الإعدادات اللي راوترك بيفتحها.", "Nothing needs fixing in the settings your router opens to the app."), color = Good)
            Spacer(Modifier.height(6.dp))
            SecondaryButton(t("افحص تاني", "Check again")) { vm.tuneScan() }
            if (st.items.any { it.status == TuneStatus.UNSUPPORTED }) {
                Spacer(Modifier.height(8.dp))
                Text(t("الإعدادات اللي عليها «–» راوترك مش بيفتحها للتطبيق، فمش هقدر أغيّرها من هنا.",
                    "Settings marked «–» aren't open to the app on your router, so I can't change them from here."),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        st.backupTime?.let { time ->
            Spacer(Modifier.height(6.dp))
            val whenText = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT).format(java.util.Date(time))
            SecondaryButton(t("رجّع زي ما كان (قبل ${whenText})", "Restore as before ($whenText)")) { confirmRestore = true }
        }
    }
    if (confirmApply) {
        val chosen = st.items.filter { it.status == TuneStatus.CHANGE && it.id in picked }
        AlertDialog(onDismissRequest = { confirmApply = false },
            title = { Text(t("أطبّق التغييرات دي على الراوتر؟", "Apply these changes to the router?")) },
            text = { Column {
                chosen.forEach { i -> Text("• " + tuneTitle(i) + ": " + tuneValue(i.key, i.current) + " ← " + tuneValue(i.key, i.suggested)) }
                Spacer(Modifier.height(6.dp))
                Text(t("الواي فاي ممكن يفصل دقيقة عند كل الأجهزة وهو بيطبّق. هحفظ الإعدادات القديمة الأول عشان تقدر ترجّعها بزرار. مش هغيّر أي باسورد.",
                    "Wi-Fi may drop for a minute on all devices. I save the old settings first so one button puts them back. No password changes."), style = MaterialTheme.typography.bodySmall)
            } },
            confirmButton = { Button(onClick = { confirmApply = false; vm.tuneApply(chosen.map { it.id }.toSet()) }) { Text(t("طبّق", "Apply")) } },
            dismissButton = { TextButton(onClick = { confirmApply = false }) { Text(t("إلغاء", "Cancel")) } })
    }
    editing?.let { i ->
        AlertDialog(onDismissRequest = { editing = null },
            title = { Text(tuneTitle(i)) },
            text = { Column {
                Text(t("الحالي: ", "Now: ") + tuneValue(i.key, i.current), style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(6.dp))
                tuneChoices(i).forEach { (v, label) ->
                    TextButton(onClick = { editing = null; setTo = i to (v to label) }, enabled = v != i.field?.value) { Text(label) }
                }
            } },
            confirmButton = {}, dismissButton = { TextButton(onClick = { editing = null }) { Text(t("إلغاء", "Cancel")) } })
    }
    setTo?.let { (i, choice) ->
        AlertDialog(onDismissRequest = { setTo = null },
            title = { Text(t("أغيّر «${tuneTitle(i)}» لـ ${choice.second}؟", "Set \"${tuneTitle(i)}\" to ${choice.second}?")) },
            text = { Text(t("الواي فاي ممكن يفصل دقيقة عند كل الأجهزة وهو بيطبّق. هحفظ القيمة القديمة الأول عشان ترجّعها بزرار.",
                "Wi-Fi may drop for a minute on all devices. I save the old value first so one button puts it back.")) },
            confirmButton = { Button(onClick = { setTo = null; vm.tuneSet(i, tuneWrites(i, choice.first)) }) { Text(t("غيّر", "Change")) } },
            dismissButton = { TextButton(onClick = { setTo = null }) { Text(t("إلغاء", "Cancel")) } })
    }
    if (confirmRestore) {
        AlertDialog(onDismissRequest = { confirmRestore = false },
            title = { Text(t("أرجّع الإعدادات زي ما كانت؟", "Put the settings back?")) },
            text = { Text(t("هرجّع كل حاجة غيّرتها من هنا للقيمة اللي كانت عليها قبل أول تغيير. الواي فاي ممكن يفصل دقيقة.", "Everything changed from here goes back to its value before the first change. Wi-Fi may drop for a minute.")) },
            confirmButton = { Button(onClick = { confirmRestore = false; vm.tuneRestore() }) { Text(t("رجّع", "Restore")) } },
            dismissButton = { TextButton(onClick = { confirmRestore = false }) { Text(t("إلغاء", "Cancel")) } })
    }
}
