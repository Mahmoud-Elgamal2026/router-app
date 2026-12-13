@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.elgamal.wifimanager.ui.screens

import android.content.Intent
import android.graphics.Bitmap
import android.provider.Settings
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.elgamal.wifimanager.net.Advice
import com.elgamal.wifimanager.net.CheckId
import com.elgamal.wifimanager.net.CheckStatus
import com.elgamal.wifimanager.net.DataUsage
import com.elgamal.wifimanager.ui.AppCard
import com.elgamal.wifimanager.ui.InfoRow
import com.elgamal.wifimanager.ui.MainViewModel
import com.elgamal.wifimanager.ui.PrimaryButton
import com.elgamal.wifimanager.ui.SecondaryButton
import com.elgamal.wifimanager.ui.SectionTitle
import com.elgamal.wifimanager.ui.SubScreen
import com.elgamal.wifimanager.ui.formatBytes
import com.elgamal.wifimanager.ui.t
import com.elgamal.wifimanager.ui.theme.Danger
import com.elgamal.wifimanager.ui.theme.Good
import com.elgamal.wifimanager.ui.theme.Warn
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter

@Composable
fun DiagnosticsScreen(vm: MainViewModel, back: () -> Unit, go: (String) -> Unit) {
    val report by vm.diag.collectAsState()
    val busy by vm.diagBusy.collectAsState()
    LaunchedEffect(Unit) { if (report == null) vm.runDiagnostics() }
    SubScreen(t("حل المشاكل", "Troubleshoot"), back) {
        AppCard {
            Text(t("بنفحص: الواي فاي، الراوتر، الـ DNS، والإنترنت نفسه، عشان نعرف المشكلة فين بالظبط.", "Checks Wi-Fi, the router, DNS and the internet line, to find where the problem is."))
            Spacer(Modifier.height(8.dp))
            PrimaryButton(if (busy) t("بنفحص...", "Checking...") else t("افحص تاني", "Check again"), enabled = !busy) { vm.runDiagnostics() }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp))
        report?.let { r ->
            SectionTitle(t("النتايج", "Results"))
            AppCard {
                r.checks.forEach { c ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 5.dp)) {
                        Icon(
                            when (c.status) { CheckStatus.OK -> Icons.Filled.CheckCircle; CheckStatus.WARN -> Icons.Filled.Warning; CheckStatus.FAIL -> Icons.Filled.Error },
                            null, tint = when (c.status) { CheckStatus.OK -> Good; CheckStatus.WARN -> Warn; CheckStatus.FAIL -> Danger }
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(checkName(c.id), Modifier.weight(1f))
                        Text(c.value ?: "", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            SectionTitle(t("نصايح", "What to do"))
            r.advice.forEach { a ->
                AppCard(onClick = when (a) { Advice.CHANGE_CHANNEL -> ({ go("channels") }); Advice.MOVE_CLOSER -> ({ go("survey") }); else -> null }) {
                    Text(adviceText(a))
                }
            }
        }
    }
}

@Composable
private fun checkName(id: CheckId) = when (id) {
    CheckId.WIFI_CONNECTED -> t("متصل بالواي فاي", "Connected to Wi-Fi")
    CheckId.SIGNAL -> t("قوة الإشارة", "Signal strength")
    CheckId.ROUTER_REACHABLE -> t("الراوتر بيرد", "Router responds")
    CheckId.ROUTER_LATENCY -> t("سرعة رد الراوتر", "Router response time")
    CheckId.DNS -> t("الـ DNS (تحويل أسماء المواقع)", "DNS (site names)")
    CheckId.INTERNET -> t("الإنترنت", "Internet")
    CheckId.INTERNET_LATENCY -> t("البنج للإنترنت", "Internet ping")
    CheckId.CHANNEL -> t("زحمة القناة", "Channel crowding")
}

@Composable
private fun adviceText(a: Advice) = when (a) {
    Advice.MOVE_CLOSER -> t("الإشارة ضعيفة: قرّب من الراوتر أو شوف أحسن مكان ليه (اضغط هنا).", "Weak signal: move closer or find a better router spot (tap here).")
    Advice.RESTART_ROUTER -> t("افصل الراوتر من الكهربا ٣٠ ثانية ورجّعه.", "Unplug the router for 30 seconds and plug it back in.")
    Advice.CHANGE_DNS -> t("الـ DNS بطيء أو واقف: جرّب تغيّره لـ 1.1.1.1 أو 8.8.8.8 من إعدادات الراوتر أو من (DNS خاص) في الموبايل.", "DNS is slow or failing: try 1.1.1.1 or 8.8.8.8 on the router, or Private DNS on the phone.")
    Advice.CALL_ISP -> t("الراوتر شغال لكن مفيش إنترنت: لو الريستارت ما نفعش، كلّم خدمة عملاء WE على 111.", "Router works but no internet: if a restart doesn't help, call your provider (WE: 111).")
    Advice.CHANGE_CHANNEL -> t("القناة زحمة: غيّرها لقناة أهدى (اضغط هنا).", "Channel is crowded: switch to a quieter one (tap here).")
    Advice.USE_5GHZ -> t("لو موبايلك قريب من الراوتر، استخدم شبكة الـ 5 GHz، أسرع وأقل زحمة.", "Near the router, use the 5 GHz network: faster and less crowded.")
    Advice.RECONNECT_WIFI -> t("اتصل بالواي فاي الأول.", "Connect to Wi-Fi first.")
    Advice.ALL_GOOD -> t("كله تمام، مفيش مشكلة واضحة.", "All good, no clear problem found.")
}

@Composable
fun DataUsageScreen(vm: MainViewModel, back: () -> Unit) {
    val ctx = LocalContext.current
    val s by vm.store.settings.collectAsState()
    var refresh by remember { mutableStateOf(0) }
    val has = remember(refresh) { DataUsage.hasAccess(ctx) }
    val info = remember(refresh, s.dataBundleGb, s.dataCycleStartDay) { vm.dataUsage() }
    SubScreen(t("باقة الموبايل", "Mobile data"), back) {
        if (!has) AppCard {
            Text(t("عشان أحسب استهلاك الموبايل داتا، أندرويد محتاج إذن «الوصول لبيانات الاستخدام». افتحه واختار «راوتر».", "To count mobile data, Android needs \"Usage access\". Open it and choose \"Router\"."))
            Spacer(Modifier.height(8.dp))
            PrimaryButton(t("افتح الإذن", "Open setting")) { ctx.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)); refresh++ }
            SecondaryButton(t("رجعت، حدّث", "I'm back, refresh")) { refresh++ }
        }
        AppCard {
            var gb by remember(s.dataBundleGb) { mutableStateOf(if (s.dataBundleGb > 0) s.dataBundleGb.toString() else "") }
            var day by remember(s.dataCycleStartDay) { mutableStateOf(s.dataCycleStartDay.toString()) }
            OutlinedTextField(gb, { gb = it; it.toDoubleOrNull()?.let { v -> vm.store.updateSettings { st -> st.copy(dataBundleGb = v) } } },
                label = { Text(t("حجم الباقة (جيجا)", "Bundle size (GB)")) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(day, { day = it; it.toIntOrNull()?.let { v -> vm.store.updateSettings { st -> st.copy(dataCycleStartDay = v.coerceIn(1, 28)) } } },
                label = { Text(t("يوم التجديد في الشهر", "Renewal day of month")) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true, modifier = Modifier.fillMaxWidth())
            Text(t("هنبّهك لما توصل ${s.dataWarnPercent}% من الباقة.", "You'll get a warning at ${s.dataWarnPercent}% of the bundle."), style = MaterialTheme.typography.bodySmall)
        }
        info?.let { i ->
            AppCard {
                Text(formatBytes(i.usedBytes), fontSize = 32.sp, fontWeight = FontWeight.Bold)
                if (i.bundleBytes > 0) {
                    Text(t("من ${formatBytes(i.bundleBytes)} (${i.percent}%)", "of ${formatBytes(i.bundleBytes)} (${i.percent}%)"))
                    LinearProgressIndicator(progress = { (i.percent / 100f).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        color = if (i.percent >= s.dataWarnPercent) Danger else MaterialTheme.colorScheme.primary)
                    val left = (i.bundleBytes - i.usedBytes).coerceAtLeast(0)
                    InfoRow(t("فاضل", "Left"), formatBytes(left))
                    InfoRow(t("أيام لحد التجديد", "Days to renewal"), i.daysLeft.toString())
                    if (i.daysLeft > 0) InfoRow(t("تقدر تستخدم في اليوم", "You can use per day"), formatBytes(left / i.daysLeft))
                }
            }
        }
        AppCard { Text(t("ده استهلاك الموبايل ده بس على الداتا، مش الواي فاي ولا باقي الأجهزة.", "This is this phone's mobile data only, not Wi-Fi or other devices."), style = MaterialTheme.typography.bodySmall) }
    }
}

fun qrBitmap(text: String, size: Int = 720): Bitmap {
    val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size)
    val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    for (x in 0 until size) for (y in 0 until size) bmp.setPixel(x, y, if (m[x, y]) 0xFF000000.toInt() else 0xFFFFFFFF.toInt())
    return bmp
}

fun wifiQrText(ssid: String, password: String?, hidden: Boolean): String {
    fun esc(s: String) = s.replace("\\", "\\\\").replace(";", "\\;").replace(",", "\\,").replace(":", "\\:").replace("\"", "\\\"")
    val type = if (password.isNullOrEmpty()) "nopass" else "WPA"
    return "WIFI:T:$type;S:${esc(ssid)};${if (!password.isNullOrEmpty()) "P:${esc(password)};" else ""}${if (hidden) "H:true;" else ""};"
}

@Composable
fun GuestQrScreen(vm: MainViewModel, back: () -> Unit) {
    val link by vm.link.collectAsState()
    val router by vm.router.collectAsState()
    val guest by vm.store.guest.collectAsState()
    val guestCfg = router.wifi.firstOrNull { it.isGuest }
    val g = guest?.takeIf { !it.closed }
    var ssid by remember { mutableStateOf(g?.ssid ?: guestCfg?.ssid ?: link.ssid ?: "") }
    var pass by remember { mutableStateOf(g?.let { com.elgamal.wifimanager.data.SecretBox.decrypt(it.encPassword) } ?: guestCfg?.password ?: "") }
    var hidden by remember { mutableStateOf(false) }
    SubScreen(t("QR للضيوف", "Guest QR"), back) {
        AppCard {
            Text(t("الضيف يفتح الكاميرا ويوجهها على الكود ويدخل على طول من غير ما تقوله كلمة السر.", "Your guest points the camera at the code and joins without you telling the password."))
            Spacer(Modifier.height(8.dp))
            // Pick one of the router's own networks (home, 5 GHz, guest): name and password fill in by themselves.
            val nets = router.wifi.filter { it.ssid.isNotBlank() && it.enabled != false }.distinctBy { it.ssid + it.band }
            if (nets.isNotEmpty()) {
                Text(t("اختار الشبكة:", "Pick the network:"), style = MaterialTheme.typography.bodySmall)
                androidx.compose.foundation.layout.Row(Modifier.horizontalScroll(androidx.compose.foundation.rememberScrollState()), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                    nets.forEach { n ->
                        androidx.compose.material3.FilterChip(ssid == n.ssid && pass == (n.password ?: ""), {
                            ssid = n.ssid; pass = n.password ?: ""; hidden = n.hidden ?: false
                        }, { Text(n.ssid + " · " + n.band + if (n.isGuest) t(" · ضيوف", " · guest") else "") })
                    }
                }
            } else if (!router.loggedIn) Text(t("لو سجلت دخول للراوتر، هتلاقي هنا كل شبكاتك (البيت والضيوف) تختار منها.", "Sign in to the router to pick from all your networks (home and guest) here."),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedTextField(ssid, { ssid = it }, label = { Text(t("اسم الشبكة", "Network name")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(pass, { pass = it }, label = { Text(t("كلمة السر", "Password")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Row(verticalAlignment = Alignment.CenterVertically) { Switch(hidden, { hidden = it }); Spacer(Modifier.width(8.dp)); Text(t("الشبكة مخفية", "Hidden network")) }
            Text(t("أندرويد مش بيسمح لأي تطبيق يقرا كلمة سر الواي فاي من الموبايل. لو سجلت دخول للراوتر من التطبيق، بتتملي لوحدها.", "Android doesn't let apps read the saved Wi-Fi password. If you sign in to the router in the app, it fills in by itself."),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (ssid.isNotBlank()) {
            val bmp = remember(ssid, pass, hidden) { qrBitmap(wifiQrText(ssid, pass, hidden)) }
            Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Image(bmp.asImageBitmap(), null, Modifier.size(280.dp).background(Color.White, RoundedCornerShape(16.dp)).padding(12.dp))
                Spacer(Modifier.height(8.dp))
                Text(ssid, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                g?.let {
                    val left = ((it.expiresAt - System.currentTimeMillis()) / 60000).coerceAtLeast(0)
                    Text(t("كلمة السر دي بتنتهي بعد ${left / 60} ساعة و${left % 60} دقيقة", "This password expires in ${left / 60} h ${left % 60} min"), color = Warn)
                }
            }
        }
    }
}
