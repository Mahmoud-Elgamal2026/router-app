@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.elgamal.wifimanager.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.elgamal.wifimanager.data.SecretBox
import com.elgamal.wifimanager.ui.AppCard
import com.elgamal.wifimanager.ui.MainViewModel
import com.elgamal.wifimanager.ui.Pill
import com.elgamal.wifimanager.ui.PrimaryButton
import com.elgamal.wifimanager.ui.SecondaryButton
import com.elgamal.wifimanager.ui.t
import com.elgamal.wifimanager.ui.theme.Good
import com.elgamal.wifimanager.ui.theme.Warn
import kotlinx.coroutines.delay

/**
 * Always-visible guest network card, shown on the Router screen and the Wi-Fi tab.
 * Before router sign-in it only points to the sign-in box; after sign-in it shows
 * whether the guest network is on, its name and password, the timer and QR sharing.
 */
@Composable
fun GuestNetworkCard(vm: MainViewModel, go: (String) -> Unit, onLogin: () -> Unit, onOpen: (() -> Unit)?) {
    val state by vm.router.collectAsState()
    val settings by vm.store.settings.collectAsState()
    val routers by vm.store.routers.collectAsState()
    val guest by vm.store.guest.collectAsState()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(30_000); now = System.currentTimeMillis() } }

    val profile = routers.firstOrNull { it.id == settings.activeRouterId } ?: routers.firstOrNull()
    val loggedIn = vm.wa.routers.current()?.loggedIn == true
    val session = guest?.takeIf { !it.closed && it.routerId == profile?.id && it.expiresAt > now }
    val cfg = state.wifi.firstOrNull { it.isGuest }

    AppCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.People, null, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(10.dp))
            Text(t("شبكة الضيوف", "Guest network"), fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            if (loggedIn) {
                val on = session != null || cfg?.enabled == true
                Pill(if (on) t("شغالة", "On") else t("مقفولة", "Off"), if (on) Good else MaterialTheme.colorScheme.outline)
            }
        }
        Spacer(Modifier.height(6.dp))
        if (!loggedIn) {
            Text(t("سجّل دخول للراوتر الأول، وبعدها هتلاقي هنا اسم شبكة الضيوف وكلمة سرها، وتقدر تفتحها أو تقفلها وتشاركها بـ QR.",
                "Sign in to the router first. Then this card shows the guest network name and password, and lets you turn it on or off and share it by QR."))
            Spacer(Modifier.height(8.dp))
            PrimaryButton(t("سجّل دخول للراوتر", "Sign in to the router")) { onLogin() }
            return@AppCard
        }

        val ssid = session?.ssid ?: cfg?.ssid?.ifBlank { null }
        val pass = session?.let { SecretBox.decrypt(it.encPassword) } ?: cfg?.password?.ifBlank { null }
        Column {
            Text(t("اسم الشبكة: ", "Name: ") + (ssid ?: t("مش ظاهر من الراوتر", "not shown by the router")))
            Text(t("كلمة السر: ", "Password: ") + (pass ?: t("مش ظاهرة من الراوتر", "not shown by the router")), fontFamily = FontFamily.Monospace)
            if (session != null) {
                val left = ((session.expiresAt - now) / 60000).coerceAtLeast(0)
                Text(t("بتتقفل لوحدها بعد ${left / 60} ساعة و${left % 60} دقيقة", "Turns off by itself in ${left / 60} h ${left % 60} min"), color = Warn)
            } else if (cfg?.enabled == true) {
                Text(t("شغالة من غير مدة. افتحها من هنا لو عايزها تتقفل لوحدها.", "On with no timer. Open it from here if you want it to turn off by itself."),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else if (cfg == null) {
                Text(t("الراوتر ما بيّنش شبكة ضيوف في قايمة الواي فاي. لو فتحتها هتتعمل على SSID2 من صفحة الراوتر.", "The router didn't list a guest network. Opening one uses SSID2 on the router page."),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (session != null) {
                SecondaryButton(t("اقفلها دلوقتي", "Turn off now")) {
                    vm.store.setGuest(session.copy(expiresAt = System.currentTimeMillis() - 1))
                    com.elgamal.wifimanager.work.Scheduler.apply(vm.wa, vm.store.settings.value)
                }
            } else if (onOpen != null) {
                PrimaryButton(t("افتح شبكة ضيوف", "Open guest network")) { onOpen() }
            }
            if (ssid != null) SecondaryButton(t("شارك بـ QR", "Share by QR"), icon = Icons.Filled.QrCode2) { go("qr") }
        }
    }
}
