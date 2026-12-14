package com.elgamal.wifimanager.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import com.elgamal.wifimanager.app.WifiApp
import java.net.InetAddress
import java.net.Socket
import javax.net.SocketFactory

/**
 * Talks to the router over Wi-Fi even when Android sends the phone's traffic over mobile data
 * (it does that when the home Wi-Fi has no internet). Without this, 192.168.x.x goes out over mobile data and times out.
 */
object LanNet {
    private fun cm(ctx: Context = WifiApp.instance) =
        ctx.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    @Suppress("DEPRECATION")
    fun wifi(ctx: Context = WifiApp.instance): Network? = runCatching {
        val cm = cm(ctx)
        cm.allNetworks.firstOrNull { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true }
    }.getOrNull()

    /** True only when the phone is sure it has no Wi-Fi network right now (false if it can't tell). */
    @Suppress("DEPRECATION")
    fun surelyNoWifi(ctx: Context = WifiApp.instance): Boolean = runCatching {
        val cm = cm(ctx)
        cm.allNetworks.none { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true }
    }.getOrDefault(false)

    /** Short note for the error details: which network the phone uses, and whether the Wi-Fi has internet. */
    fun describe(ctx: Context = WifiApp.instance): String = runCatching {
        val cm = cm(ctx)
        val active = cm.activeNetwork?.let { cm.getNetworkCapabilities(it) }
        val now = when {
            active == null -> "none"
            active.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
            active.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "mobile"
            active.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "vpn"
            else -> "other"
        }
        val w = wifi(ctx)?.let { cm.getNetworkCapabilities(it) }
        val wifiState = when {
            w == null -> "no-wifi"
            w.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) -> "wifi-internet"
            else -> "wifi-no-internet"
        }
        "net:$now $wifiState"
    }.getOrDefault("net:?")

    /** Runs [block] with the whole app tied to Wi-Fi (the hidden router page needs this), then puts it back. */
    suspend fun <T> onWifi(ctx: Context, block: suspend () -> T): T {
        val cm = cm(ctx)
        val w = wifi(ctx)
        val before = runCatching { cm.boundNetworkForProcess }.getOrNull()
        val bound = w != null && runCatching { cm.bindProcessToNetwork(w) }.getOrDefault(false)
        try {
            return block()
        } finally {
            if (bound) runCatching { cm.bindProcessToNetwork(before) }
        }
    }

    /**
     * Ties the whole app to Wi-Fi until the returned function is called (for the visible router page),
     * so the page doesn't go out over mobile data when Android thinks the Wi-Fi has no internet.
     */
    fun bindWhileOpen(ctx: Context): () -> Unit {
        val cm = cm(ctx)
        val w = wifi(ctx) ?: return {}
        val before = runCatching { cm.boundNetworkForProcess }.getOrNull()
        val bound = runCatching { cm.bindProcessToNetwork(w) }.getOrDefault(false)
        return { if (bound) runCatching { cm.bindProcessToNetwork(before) } }
    }

    /** The router address the home Wi-Fi itself gives (its gateway), or null. */
    fun gateway(ctx: Context = WifiApp.instance): String? = runCatching {
        val w = wifi(ctx) ?: return@runCatching null
        cm(ctx).getLinkProperties(w)?.routes
            ?.firstOrNull { it.isDefaultRoute && it.gateway is java.net.Inet4Address }?.gateway?.hostAddress
    }.getOrNull()

    /** True when [host] accepts a connection on [port] over Wi-Fi within [ms]: the quickest way to see if a router is there. */
    suspend fun reaches(host: String, port: Int, ms: Int = 3000): Boolean = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        runCatching {
            socketFactory.createSocket().use { it.connect(java.net.InetSocketAddress(host, port), ms) }
            true
        }.getOrDefault(false)
    }

    /** For OkHttp: every socket to the router goes over Wi-Fi when the phone has Wi-Fi. */
    val socketFactory: SocketFactory = object : SocketFactory() {
        private fun f(): SocketFactory = wifi()?.socketFactory ?: SocketFactory.getDefault()
        override fun createSocket(): Socket = f().createSocket()
        override fun createSocket(host: String?, port: Int): Socket = f().createSocket(host, port)
        override fun createSocket(host: String?, port: Int, localHost: InetAddress?, localPort: Int): Socket = f().createSocket(host, port, localHost, localPort)
        override fun createSocket(host: InetAddress?, port: Int): Socket = f().createSocket(host, port)
        override fun createSocket(address: InetAddress?, port: Int, localAddress: InetAddress?, localPort: Int): Socket = f().createSocket(address, port, localAddress, localPort)
    }
}
