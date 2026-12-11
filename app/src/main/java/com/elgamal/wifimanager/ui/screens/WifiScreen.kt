@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.elgamal.wifimanager.ui.screens

import android.content.Context
import android.content.Intent
import android.location.LocationManager
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DataUsage
import androidx.compose.material.icons.filled.GridOn
import androidx.compose.material.icons.filled.HealthAndSafety
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SettingsInputAntenna
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.elgamal.wifimanager.core.Band
import com.elgamal.wifimanager.core.WifiMath
import com.elgamal.wifimanager.net.SecurityLevel
import com.elgamal.wifimanager.net.WifiScanner
import com.elgamal.wifimanager.ui.AppCard
import com.elgamal.wifimanager.ui.GradientHeader
import com.elgamal.wifimanager.ui.InfoRow
import com.elgamal.wifimanager.ui.MainViewModel
import com.elgamal.wifimanager.ui.Pill
import com.elgamal.wifimanager.ui.SectionTitle
import com.elgamal.wifimanager.ui.SubScreen
import com.elgamal.wifimanager.ui.signalColor
import com.elgamal.wifimanager.ui.t
import com.elgamal.wifimanager.ui.theme.Danger
import com.elgamal.wifimanager.ui.theme.Warn

fun bandLabel(b: Band?): String = when (b) { Band.GHZ_2_4 -> "2.4 GHz"; Band.GHZ_5 -> "5 GHz"; Band.GHZ_6 -> "6 GHz"; else -> "—" }

fun locationOn(ctx: Context): Boolean {
    val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    return androidx.core.location.LocationManagerCompat.isLocationEnabled(lm)
}

@Composable
fun WifiScreen(vm: MainViewModel, go: (String) -> Unit) {
    val link by vm.link.collectAsState()
    val aps by vm.aps.collectAsState()
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { vm.refreshAps() }

    SubScreen(t("راوتري", "My Router"), null, actions = { IconButton(onClick = { vm.refreshAps() }) { Icon(Icons.Filled.Refresh, t("تحديث", "Refresh")) } }) {
        GradientHeader {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Wifi, null, tint = Color.White, modifier = Modifier.size(34.dp))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(if (link.isWifi) link.ssid ?: t("شبكة مخفية الاسم", "Hidden name") else t("مش متصل بواي فاي", "Not on Wi-Fi"),
                        color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    Text(if (link.isWifi) "${bandLabel(link.band)} · ${t("قناة", "channel")} ${link.channel ?: "—"} · ${link.wifiStandard ?: ""}" else t("اتصل بالواي فاي عشان تشوف التفاصيل", "Connect to Wi-Fi to see details"),
                        color = Color.White.copy(alpha = 0.85f))
                }
                link.rssi?.let { rssi -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("${WifiMath.quality(rssi)}%", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                    Text("${link.rssi} dBm", color = Color.White.copy(alpha = 0.85f), fontSize = 12.sp)
                } }
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Pill(if (link.hasInternet) t("الإنترنت شغال", "Internet OK") else t("مفيش إنترنت", "No internet"), Color.White)
                link.linkSpeedMbps?.let { Pill("$it Mbps ${t("سرعة الربط", "link")}", Color.White) }
            }
        }

        if (!locationOn(ctx) || (link.isWifi && link.ssid == null)) {
            AppCard(onClick = { ctx.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Warning, null, tint = Warn); Spacer(Modifier.width(10.dp))
                    Text(t("أندرويد مش بيدّي اسم الشبكة ولا الشبكات اللي حواليك غير لو الموقع (GPS) شغال وإذن الموقع متاح. اضغط هنا وشغّله.",
                        "Android only shows the network name and nearby networks when Location is on and allowed. Tap to turn it on."))
                }
            }
        }

        // Security of my own network, from the scan
        val mine = aps.firstOrNull { it.bssid.equals(link.bssid, true) } ?: aps.firstOrNull { it.ssid == link.ssid && link.ssid != null }
        mine?.let { ap ->
            val sec = WifiScanner.securityOf(ap.security)
            val wps = ap.security.contains("WPS")
            if (sec == SecurityLevel.OPEN || sec == SecurityLevel.WEP || sec == SecurityLevel.WPA_TKIP || wps) {
                AppCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Warning, null, tint = Danger); Spacer(Modifier.width(10.dp))
                        Text(t("تحذير أمان", "Security warning"), fontWeight = FontWeight.Bold, color = Danger)
                    }
                    Spacer(Modifier.height(6.dp))
                    when (sec) {
                        SecurityLevel.OPEN -> Text(t("الشبكة مفتوحة من غير كلمة سر. أي حد قريب يقدر يدخل ويشوف اللي بتعمله.", "The network has no password. Anyone nearby can join and watch traffic."))
                        SecurityLevel.WEP -> Text(t("التشفير WEP قديم جدًا ويتكسر في دقايق. غيّره لـ WPA2 أو WPA3 من صفحة الراوتر.", "WEP is very old and breaks in minutes. Switch to WPA2 or WPA3 on the router."))
                        SecurityLevel.WPA_TKIP -> Text(t("التشفير WPA/TKIP قديم وبيبطّأ السرعة. اختار WPA2-AES (CCMP) أو WPA3.", "WPA/TKIP is outdated and slows the network. Choose WPA2-AES (CCMP) or WPA3."))
                        else -> {}
                    }
                    if (wps) Text(t("خاصية WPS شغالة، وده باب سهل للاختراق. يفضّل تقفلها من صفحة الراوتر.", "WPS is on, which is an easy way in for attackers. Turning it off on the router is safer."))
                }
            }
        }

        AppCard {
            InfoRow(t("عنوان جهازك", "This phone's IP"), link.ipAddress)
            InfoRow(t("عنوان الراوتر", "Router address"), link.gateway)
            InfoRow("DNS", link.dns.joinToString(", ").ifBlank { null })
            InfoRow(t("سرعة الإرسال / الاستقبال", "Tx / Rx link"), if (link.txLinkMbps != null) "${link.txLinkMbps} / ${link.rxLinkMbps} Mbps" else null)
            val groups = vm.accessPointsOfMyNetwork()
            InfoRow(t("أجهزة البث (راوتر + أكسس بوينت) لشبكتك", "Access points on your network"), if (groups.isNotEmpty()) groups.size.toString() else null)
        }

        GuestNetworkCard(vm, go, onLogin = { go("router") }, onOpen = { go("router") })

        SectionTitle(t("أدوات", "Tools"))
        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp)) {
            Tool(Icons.Filled.SettingsInputAntenna, t("أفضل قناة", "Best channel"), Modifier.weight(1f)) { go("channels") }
            Tool(Icons.Filled.GridOn, t("أحسن مكان للراوتر", "Best router spot"), Modifier.weight(1f)) { go("survey") }
            Tool(Icons.Filled.HealthAndSafety, t("حل المشاكل", "Troubleshoot"), Modifier.weight(1f)) { go("diagnostics") }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp)) {
            Tool(Icons.Filled.QrCode2, t("QR للضيوف", "Guest QR"), Modifier.weight(1f)) { go("qr") }
            Tool(Icons.Filled.DataUsage, t("باقة الموبايل", "Mobile data"), Modifier.weight(1f)) { go("data") }
            Tool(Icons.Filled.OpenInBrowser, t("صفحة الراوتر", "Router page"), Modifier.weight(1f)) {
                // The router page opens in the browser, where it works on every phone.
                val host = vm.wa.routers.active()?.host ?: vm.link.value.gateway ?: "192.168.1.1"
                runCatching { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(com.elgamal.wifimanager.router.RouterHttp.normalize(host)))) }
            }
        }

        SectionTitle(t("الشبكات اللي حواليك (${aps.size})", "Nearby networks (${aps.size})"))
        aps.take(40).forEach { ap ->
            AppCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(ap.ssid.ifBlank { t("(مخفية)", "(hidden)") }, fontWeight = if (ap.ssid == link.ssid) FontWeight.Bold else FontWeight.Normal)
                        Text("${bandLabel(ap.band)} · ${t("قناة", "ch")} ${ap.channel ?: "—"} · ${secLabel(WifiScanner.securityOf(ap.security))}",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text("${ap.rssi} dBm", color = signalColor(ap.rssi), fontWeight = FontWeight.SemiBold)
                }
            }
        }
        Spacer(Modifier.height(20.dp))
    }
}

fun secLabel(s: SecurityLevel) = when (s) { SecurityLevel.OPEN -> "Open"; SecurityLevel.WEP -> "WEP"; SecurityLevel.WPA_TKIP -> "WPA/TKIP"; SecurityLevel.WPA2 -> "WPA2"; SecurityLevel.WPA3 -> "WPA3" }

@Composable
fun Tool(icon: ImageVector, label: String, modifier: Modifier, onClick: () -> Unit) {
    androidx.compose.material3.Card(
        onClick = onClick, modifier = modifier.padding(6.dp),
        shape = androidx.compose.foundation.shape.RoundedCornerShape(20.dp),
        colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
    ) {
        Column(Modifier.fillMaxWidth().padding(vertical = 16.dp, horizontal = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp))
            Spacer(Modifier.height(6.dp))
            Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 2, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        }
    }
}
