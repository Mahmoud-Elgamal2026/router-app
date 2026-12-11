@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.elgamal.wifimanager.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.elgamal.wifimanager.core.Band
import com.elgamal.wifimanager.router.Capability
import com.elgamal.wifimanager.ui.AppCard
import com.elgamal.wifimanager.ui.Bars
import com.elgamal.wifimanager.ui.ConfirmDialog
import com.elgamal.wifimanager.ui.InfoRow
import com.elgamal.wifimanager.ui.MainViewModel
import com.elgamal.wifimanager.ui.PrimaryButton
import com.elgamal.wifimanager.ui.SecondaryButton
import com.elgamal.wifimanager.ui.SubScreen
import com.elgamal.wifimanager.ui.t
import com.elgamal.wifimanager.ui.theme.Danger
import com.elgamal.wifimanager.ui.theme.Good
import com.elgamal.wifimanager.ui.theme.Warn

@Composable
fun ChannelScreen(vm: MainViewModel, back: () -> Unit, go: (String) -> Unit) {
    val link by vm.link.collectAsState()
    val aps by vm.aps.collectAsState()
    val router by vm.router.collectAsState()
    var band by remember { mutableStateOf(link.band ?: Band.GHZ_2_4) }
    var confirm by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(Unit) { if (aps.isEmpty()) vm.refreshAps() }
    val report = remember(aps, band, link.channel) { vm.channelReport(band) }
    val adapter = vm.wa.routers.current()
    val canNative = adapter != null && adapter.loggedIn && Capability.CHANNEL_WRITE in adapter.capabilities

    SubScreen(t("أفضل قناة", "Best channel"), back) {
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = band == Band.GHZ_2_4, onClick = { band = Band.GHZ_2_4 }, label = { Text("2.4 GHz") })
            FilterChip(selected = band == Band.GHZ_5, onClick = { band = Band.GHZ_5 }, label = { Text("5 GHz") })
        }
        if (report == null) {
            AppCard { Text(t("مفيش نتائج مسح لسه. اتأكد إن الموقع شغال واضغط تحديث.", "No scan results yet. Make sure Location is on and refresh.")) }
            AppCard { SecondaryButton(t("مسح تاني", "Scan again")) { vm.refreshAps() } }
            return@SubScreen
        }
        AppCard {
            val c = report.congestion
            Text(t("زحمة القناة الحالية", "Current channel crowding"), color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant)
            Text("$c%", fontSize = 34.sp, fontWeight = FontWeight.Bold, color = when { c < 40 -> Good; c < 70 -> Warn; else -> Danger })
            InfoRow(t("قناتك دلوقتي", "Your channel now"), report.currentChannel?.toString() ?: t("مش على النطاق ده", "not on this band"))
            InfoRow(t("أحسن قناة", "Best channel"), report.best?.let { "${it.channel} (${it.networks} ${t("شبكة", "networks")})" })
            Spacer(Modifier.height(8.dp))
            Text(
                if (report.shouldChange) t("ننصح تغيّر للقناة ${report.best?.channel}، الزحمة فيها أقل بكتير.", "Switching to channel ${report.best?.channel} should help, it is much less crowded.")
                else t("قناتك كويسة دلوقتي، مفيش داعي تغيّر.", "Your channel is fine right now, no need to change."),
                fontWeight = FontWeight.Medium
            )
        }
        AppCard {
            Text(t("الزحمة على كل قناة (الأقل أحسن)", "Crowding per channel (lower is better)"), fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            val list = report.scores.sortedBy { it.channel }.take(14)
            Bars(list.map { it.score }, list.map { it.channel.toString() }, Modifier.fillMaxWidth(), highlight = list.indexOfFirst { it.channel == report.best?.channel })
        }
        report.best?.let { best ->
            if (report.currentChannel != best.channel) AppCard {
                PrimaryButton(t("غيّر للقناة ${best.channel} بضغطة", "Switch to channel ${best.channel}"), Modifier.fillMaxWidth()) { confirm = best.channel }
                Text(
                    if (canNative) t("التطبيق هيغيّرها في الراوتر مباشرة. الواي فاي هيفصل ثواني ويرجع.", "The app changes it on the router directly. Wi-Fi drops for a few seconds.")
                    else t("هتتفتح صفحة الراوتر والتطبيق يملا القناة ليك، وأنت تتأكد وتضغط تطبيق.", "The router page opens with the channel filled in; you check it and press Apply."),
                    style = androidx.compose.material3.MaterialTheme.typography.bodySmall
                )
            }
        }
        router.error?.let { AppCard { Text(routerErrorText(it), color = Danger) } }
        router.message?.let { AppCard { Text(it) } }
    }

    confirm?.let { ch ->
        ConfirmDialog(
            t("تغيير القناة", "Change channel"),
            t("هغيّر قناة ${bandLabel(band)} للقناة $ch. كل الأجهزة هتفصل ثواني وترجع لوحدها.", "Change the ${bandLabel(band)} channel to $ch. All devices drop for a few seconds and reconnect."),
            t("غيّر", "Change"),
            onConfirm = {
                if (canNative) vm.routerRun { s ->
                    val target = s.wifi.firstOrNull { (it.band.startsWith("5") == (band == Band.GHZ_5)) && !it.isGuest }
                        ?: throw com.elgamal.wifimanager.router.RouterException(com.elgamal.wifimanager.router.FailReason.NOT_SUPPORTED)
                    adapter!!.setWifi(target.id, null, null, null, ch)
                    s.copy(message = "OK")
                } else go("routerweb/channel:$ch")
            },
            onDismiss = { confirm = null }
        )
    }
}
