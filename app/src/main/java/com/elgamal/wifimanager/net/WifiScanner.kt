package com.elgamal.wifimanager.net

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.ScanResult
import android.net.wifi.WifiManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.elgamal.wifimanager.core.AccessPoint
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

enum class SecurityLevel { OPEN, WEP, WPA_TKIP, WPA2, WPA3 }

/** Nearby Wi-Fi networks. Android throttles scans to 4 every 2 minutes, so cached results are used when needed. */
class WifiScanner(private val context: Context) {
    private val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager

    suspend fun scan(): List<AccessPoint> = scanFresh() ?: cachedResults()

    /** Runs a new scan; null when Android refused or throttled it (about 4 scans per 2 minutes). */
    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    suspend fun scanFresh(): List<AccessPoint>? {
        val fresh = withTimeoutOrNull(8000) {
            suspendCancellableCoroutine<Boolean> { cont ->
                val receiver = object : BroadcastReceiver() {
                    override fun onReceive(c: Context?, i: Intent?) {
                        try { context.unregisterReceiver(this) } catch (_: Exception) {}
                        if (cont.isActive) cont.resume(true)
                    }
                }
                ContextCompat.registerReceiver(
                    context, receiver, IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION),
                    ContextCompat.RECEIVER_EXPORTED
                )
                cont.invokeOnCancellation { try { context.unregisterReceiver(receiver) } catch (_: Exception) {} }
                val started = try { wm.startScan() } catch (e: Exception) { false }
                if (!started) {
                    try { context.unregisterReceiver(receiver) } catch (_: Exception) {}
                    if (cont.isActive) cont.resume(false)
                }
            }
        }
        return if (fresh == true) cachedResults() else null
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    fun cachedResults(): List<AccessPoint> {
        val list = try { wm.scanResults } catch (e: Exception) { emptyList<ScanResult>() }
        return list.map { r ->
            AccessPoint(
                ssid = r.SSID ?: "",
                bssid = r.BSSID ?: "",
                frequency = r.frequency,
                rssi = r.level,
                channelWidthMhz = when (r.channelWidth) {
                    ScanResult.CHANNEL_WIDTH_40MHZ -> 40
                    ScanResult.CHANNEL_WIDTH_80MHZ -> 80
                    ScanResult.CHANNEL_WIDTH_160MHZ, ScanResult.CHANNEL_WIDTH_80MHZ_PLUS_MHZ -> 160
                    else -> 20
                },
                security = r.capabilities ?: "",
                standard = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
                    NetworkInfoProvider.standardName(r.wifiStandard) ?: "" else ""
            )
        }.sortedByDescending { it.rssi }
    }

    companion object {
        fun securityOf(capabilities: String): SecurityLevel {
            val c = capabilities.uppercase()
            return when {
                c.contains("SAE") || c.contains("WPA3") -> SecurityLevel.WPA3
                c.contains("WEP") -> SecurityLevel.WEP
                c.contains("RSN") || c.contains("WPA2") -> if (c.contains("CCMP")) SecurityLevel.WPA2 else SecurityLevel.WPA_TKIP
                c.contains("WPA") -> SecurityLevel.WPA_TKIP
                else -> SecurityLevel.OPEN
            }
        }
    }
}
