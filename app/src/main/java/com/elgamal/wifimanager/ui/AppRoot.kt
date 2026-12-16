@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.elgamal.wifimanager.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.elgamal.wifimanager.ui.screens.ChannelScreen
import com.elgamal.wifimanager.ui.screens.DataUsageScreen
import com.elgamal.wifimanager.ui.screens.DeviceDetailScreen
import com.elgamal.wifimanager.ui.screens.DevicesScreen
import com.elgamal.wifimanager.ui.screens.DiagnosticsScreen
import com.elgamal.wifimanager.ui.screens.GuestQrScreen
import com.elgamal.wifimanager.ui.screens.RouterScreen
import com.elgamal.wifimanager.ui.screens.RouterWebScreen
import com.elgamal.wifimanager.ui.screens.SettingsScreen
import com.elgamal.wifimanager.ui.screens.SpeedScreen
import com.elgamal.wifimanager.ui.screens.WalkSurveyScreen
import com.elgamal.wifimanager.ui.screens.WifiScreen

private data class Tab(val route: String, val icon: ImageVector, val ar: String, val en: String)

private val tabs = listOf(
    Tab("wifi", Icons.Filled.Wifi, "الواي فاي", "Wi-Fi"),
    Tab("devices", Icons.Filled.Devices, "الأجهزة", "Devices"),
    Tab("speed", Icons.Filled.Speed, "السرعة", "Speed"),
    Tab("router", Icons.Filled.Router, "الراوتر", "Router"),
    Tab("update", Icons.Filled.SystemUpdate, "تحديث", "Update"),
    Tab("settings", Icons.Filled.Settings, "الإعدادات", "Settings")
)

@Composable
fun AppRoot(vm: MainViewModel, startRoute: String?) {
    val nav = rememberNavController()
    val entry by nav.currentBackStackEntryAsState()
    val current = entry?.destination?.route
    val go: (String) -> Unit = { r -> nav.navigate(r) }
    val back: () -> Unit = { nav.popBackStack() }

    val ctx = androidx.compose.ui.platform.LocalContext.current
    var crash by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(com.elgamal.wifimanager.app.CrashLog.read(ctx)) }
    crash?.let { text ->
        val copiedMsg = t("اتنسخ، الصقه في الشات", "Copied, paste it in the chat")
        androidx.compose.material3.AlertDialog(
            onDismissRequest = {},
            title = { Text(t("التطبيق قفل المرة اللي فاتت", "The app closed unexpectedly last time")) },
            text = { Text(t("اضغط «انسخ التفاصيل» وابعتهالي في الشات عشان أعرف السبب وأصلّحه. مفيهاش باسوردات.", "Tap \"Copy details\" and send them in the chat so the cause can be fixed. They contain no passwords.")) },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("crash", text))
                    android.widget.Toast.makeText(ctx, copiedMsg, android.widget.Toast.LENGTH_LONG).show()
                    com.elgamal.wifimanager.app.CrashLog.clear(ctx); crash = null
                }) { Text(t("انسخ التفاصيل", "Copy details")) }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { com.elgamal.wifimanager.app.CrashLog.clear(ctx); crash = null }) { Text(t("مش دلوقتي", "Not now")) }
            }
        )
    }

    LaunchedEffect(startRoute) { if (!startRoute.isNullOrBlank() && startRoute != "wifi") nav.navigate(startRoute) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            if (tabs.any { it.route == current }) {
                NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                    tabs.forEach { tab ->
                        NavigationBarItem(
                            selected = current == tab.route,
                            onClick = {
                                nav.navigate(tab.route) {
                                    popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            icon = { Icon(tab.icon, null) },
                            label = { Text(t(tab.ar, tab.en)) }
                        )
                    }
                }
            }
        }
    ) { pad ->
        NavHost(nav, startDestination = "wifi", modifier = Modifier.padding(pad)) {
            composable("wifi") { WifiScreen(vm, go) }
            composable("devices") { DevicesScreen(vm, go) }
            composable("speed") { SpeedScreen(vm) }
            composable("router") { RouterScreen(vm, go) }
            composable("settings") { SettingsScreen(vm, go) }
            composable("update") { com.elgamal.wifimanager.ui.screens.UpdateScreen(vm) }
            composable("channels") { ChannelScreen(vm, back, go) }
            composable("survey") { WalkSurveyScreen(vm, back) }
            composable("diagnostics") { DiagnosticsScreen(vm, back, go) }
            composable("qr") { GuestQrScreen(vm, back) }
            composable("data") { DataUsageScreen(vm, back) }
            composable("allsettings") { com.elgamal.wifimanager.ui.screens.AllSettingsScreen(vm, back) }
            composable("usage") { com.elgamal.wifimanager.ui.screens.UsageTodayScreen(vm, back) }
            composable("routerweb") { RouterWebScreen(vm, back, null) }
            composable("routerweb/{task}") { e -> RouterWebScreen(vm, back, e.arguments?.getString("task")) }
            composable("block/{mac}") { e -> com.elgamal.wifimanager.ui.screens.BlockDeviceScreen(vm, e.arguments?.getString("mac") ?: "", back, go) }
            composable("device/{key}") { e -> DeviceDetailScreen(vm, e.arguments?.getString("key") ?: "", back, go) }
        }
    }
}
