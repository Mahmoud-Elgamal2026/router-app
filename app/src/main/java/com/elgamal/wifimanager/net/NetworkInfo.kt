package com.elgamal.wifimanager.net

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Build
import com.elgamal.wifimanager.core.Band
import com.elgamal.wifimanager.core.Ipv4
import com.elgamal.wifimanager.core.WifiMath
import java.net.Inet4Address

data class LinkSnapshot(
    val isWifi: Boolean,
    val ssid: String?,
    val bssid: String?,
    val rssi: Int?,
    val frequency: Int?,
    val channel: Int?,
    val band: Band?,
    val linkSpeedMbps: Int?,
    val txLinkMbps: Int?,
    val rxLinkMbps: Int?,
    val wifiStandard: String?,
    val ipAddress: String?,
    val prefix: Int?,
    val gateway: String?,
    val dns: List<String>,
    val hasInternet: Boolean
) {
    companion object {
        val EMPTY = LinkSnapshot(false, null, null, null, null, null, null, null, null, null, null, null, null, null, emptyList(), false)
    }
}

class NetworkInfoProvider(private val context: Context) {
    private val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    fun snapshot(): LinkSnapshot {
        val network = cm.activeNetwork
        val caps = network?.let { cm.getNetworkCapabilities(it) }
        val lp = network?.let { cm.getLinkProperties(it) }
        val isWifi = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        val hasInternet = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true

        val v4 = lp?.linkAddresses?.firstOrNull { it.address is Inet4Address }
        var gateway = lp?.routes?.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }?.gateway?.hostAddress
        val dns = lp?.dnsServers?.filterIsInstance<Inet4Address>()?.mapNotNull { it.hostAddress } ?: emptyList()

        var ssid: String? = null
        var bssid: String? = null
        var rssi: Int? = null
        var freq: Int? = null
        var link: Int? = null
        var tx: Int? = null
        var rx: Int? = null
        var standard: String? = null
        if (isWifi) {
            val info = try { wm.connectionInfo } catch (e: Exception) { null }
            if (info != null) {
                ssid = info.ssid?.removeSurrounding("\"")?.takeUnless { it == "<unknown ssid>" || it.isBlank() }
                bssid = info.bssid?.takeUnless { it == "02:00:00:00:00:00" }
                rssi = info.rssi.takeIf { it in -127..0 }
                freq = info.frequency.takeIf { it > 0 }
                link = info.linkSpeed.takeIf { it > 0 }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tx = info.txLinkSpeedMbps.takeIf { it > 0 }
                    rx = info.rxLinkSpeedMbps.takeIf { it > 0 }
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) standard = standardName(info.wifiStandard)
            }
            if (gateway == null) {
                val g = try { wm.dhcpInfo?.gateway ?: 0 } catch (e: Exception) { 0 }
                if (g != 0) gateway = Ipv4.fromInt(Integer.reverseBytes(g))
            }
        }
        return LinkSnapshot(
            isWifi = isWifi,
            ssid = ssid,
            bssid = bssid,
            rssi = rssi,
            frequency = freq,
            channel = freq?.let { WifiMath.channelOf(it) },
            band = freq?.let { WifiMath.bandOf(it) },
            linkSpeedMbps = link,
            txLinkMbps = tx,
            rxLinkMbps = rx,
            wifiStandard = standard,
            ipAddress = v4?.address?.hostAddress,
            prefix = v4?.prefixLength,
            gateway = gateway,
            dns = dns,
            hasInternet = hasInternet
        )
    }

    companion object {
        fun standardName(s: Int): String? = when (s) {
            1 -> "802.11a/b/g"
            4 -> "Wi-Fi 4 (802.11n)"
            5 -> "Wi-Fi 5 (802.11ac)"
            6 -> "Wi-Fi 6 (802.11ax)"
            7 -> "802.11ad"
            8 -> "Wi-Fi 7 (802.11be)"
            else -> null
        }
    }
}
