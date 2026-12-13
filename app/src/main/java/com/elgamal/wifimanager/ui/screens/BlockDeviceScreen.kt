package com.elgamal.wifimanager.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.elgamal.wifimanager.core.Mac
import com.elgamal.wifimanager.ui.AppCard
import com.elgamal.wifimanager.ui.MainViewModel
import com.elgamal.wifimanager.ui.PrimaryButton
import com.elgamal.wifimanager.ui.SecondaryButton
import com.elgamal.wifimanager.ui.SubScreen
import com.elgamal.wifimanager.ui.t
import com.elgamal.wifimanager.ui.theme.Danger
import com.elgamal.wifimanager.ui.theme.Good
import com.elgamal.wifimanager.ui.theme.Warn

/** Opened from the "new device" notification: one tap to cut this device's internet, after a clear confirm. */
@Composable
fun BlockDeviceScreen(vm: MainViewModel, macArg: String, back: () -> Unit, go: (String) -> Unit) {
    val mac = Mac.normalize(macArg.replace('-', ':'))
    val known by vm.store.devices.collectAsState()
    val state by vm.router.collectAsState()
    val blocked by vm.blockedMacs.collectAsState()
    val msg by vm.toggleMsg.collectAsState()
    var asked by remember { mutableStateOf(false) }
    val kd = known.firstOrNull { Mac.normalize(it.mac ?: it.key) == mac }
    val rd = state.devices.firstOrNull { Mac.normalize(it.mac) == mac }
    val name = kd?.customName ?: rd?.name ?: kd?.lastName
    val label = name ?: mac ?: macArg


    SubScreen(t("جهاز جديد على الواي فاي", "New device on the Wi-Fi"), back) {
        AppCard {
            if (mac == null) {
                Text(t("مش عارف أحدد الجهاز ده. افتح «الأجهزة» واختاره من القايمة.", "Can't tell which device this is. Open Devices and pick it from the list."), color = Warn)
                SecondaryButton(t("افتح الأجهزة", "Open Devices")) { go("devices") }
                return@AppCard
            }
            Text(label, fontWeight = FontWeight.Bold, fontSize = 20.sp)
            Text(listOfNotNull(mac, kd?.vendor, rd?.ip ?: kd?.ip).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val isBlocked = mac in blocked
            Text(if (isBlocked) t("النت مقطوع عن الجهاز ده دلوقتي.", "This device's internet is off now.")
                else t("لو مش عارف الجهاز ده، تقدر تقطع النت عنه. هيفضل متوصّل بالواي فاي بس من غير نت، وتقدر ترجّعه في أي وقت من «الأجهزة».",
                    "If you don't know this device, you can cut its internet. It stays on the Wi-Fi without internet, and you can turn it back on any time from Devices."),
                style = MaterialTheme.typography.bodyMedium)
            if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!isBlocked) PrimaryButton(t("اقفل النت عنه", "Cut its internet"), enabled = !state.busy) {
                    asked = true; vm.setDeviceInternet(mac, name, on = false)
                } else SecondaryButton(t("رجّع النت", "Turn internet back on"), enabled = !state.busy) {
                    asked = true; vm.setDeviceInternet(mac, name, on = true)
                }
                SecondaryButton(t("ده جهازي", "It's mine")) { back() }
            }
            if (asked) msg?.let { (ok, text) -> Text(text, color = if (ok) Good else Danger, style = MaterialTheme.typography.bodySmall) }
            if (asked && state.error != null && msg == null) Text(routerErrorText(state.error!!), color = Danger, style = MaterialTheme.typography.bodySmall)
        }
    }
}
