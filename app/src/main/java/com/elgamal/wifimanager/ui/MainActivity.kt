@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.elgamal.wifimanager.ui

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.lifecycle.viewmodel.compose.viewModel
import com.elgamal.wifimanager.app.WifiApp
import com.elgamal.wifimanager.ui.theme.RouterTheme

class MainActivity : ComponentActivity() {
    private val perms = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val start = if (savedInstanceState == null) intent?.getStringExtra("route") else null
        requestPermissionsOnce()
        setContent {
            val app = application as WifiApp
            val settings by app.store.settings.collectAsState()
            val ar = settings.language != "en"
            RouterTheme(settings.theme) {
                CompositionLocalProvider(
                    LocalAr provides ar,
                    LocalLayoutDirection provides if (ar) LayoutDirection.Rtl else LayoutDirection.Ltr
                ) {
                    val vm: MainViewModel = viewModel()
                    AppRoot(vm, start)
                }
            }
        }
    }

    fun requestPermissionsOnce() {
        val list = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        if (Build.VERSION.SDK_INT >= 33) { list += Manifest.permission.NEARBY_WIFI_DEVICES; list += Manifest.permission.POST_NOTIFICATIONS }
        perms.launch(list.toTypedArray())
    }
}
