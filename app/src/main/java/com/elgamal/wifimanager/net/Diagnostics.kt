package com.elgamal.wifimanager.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL

enum class CheckStatus { OK, WARN, FAIL }

enum class CheckId { WIFI_CONNECTED, SIGNAL, ROUTER_REACHABLE, ROUTER_LATENCY, DNS, INTERNET, INTERNET_LATENCY, CHANNEL }

data class CheckResult(val id: CheckId, val status: CheckStatus, val value: String? = null)

enum class Advice { MOVE_CLOSER, RESTART_ROUTER, CHANGE_DNS, CALL_ISP, CHANGE_CHANNEL, USE_5GHZ, RECONNECT_WIFI, ALL_GOOD }

data class DiagnosticReport(val checks: List<CheckResult>, val advice: List<Advice>)

/** Finds out whether a problem is the Wi-Fi, the router, DNS or the internet line itself. */
object Diagnostics {
    suspend fun run(link: LinkSnapshot, congestion: Int?): DiagnosticReport = withContext(Dispatchers.IO) {
        val checks = ArrayList<CheckResult>()
        val advice = LinkedHashSet<Advice>()

        checks.add(CheckResult(CheckId.WIFI_CONNECTED, if (link.isWifi) CheckStatus.OK else CheckStatus.FAIL, link.ssid))
        if (!link.isWifi) advice.add(Advice.RECONNECT_WIFI)

        link.rssi?.let { r ->
            val st = when { r >= -67 -> CheckStatus.OK; r >= -75 -> CheckStatus.WARN; else -> CheckStatus.FAIL }
            checks.add(CheckResult(CheckId.SIGNAL, st, "$r dBm"))
            if (st != CheckStatus.OK) advice.add(Advice.MOVE_CLOSER)
        }

        val gw = link.gateway
        if (gw != null) {
            val p = Pinger.ping(gw, 6, 1000)
            val reach = if (p.received > 0) CheckStatus.OK else CheckStatus.FAIL
            checks.add(CheckResult(CheckId.ROUTER_REACHABLE, reach, gw))
            if (reach == CheckStatus.FAIL) advice.add(Advice.RESTART_ROUTER)
            p.avgMs?.let { avg ->
                val st = when { avg < 15 && p.lossPercent == 0 -> CheckStatus.OK; avg < 60 && p.lossPercent < 20 -> CheckStatus.WARN; else -> CheckStatus.FAIL }
                checks.add(CheckResult(CheckId.ROUTER_LATENCY, st, String.format("%.0f ms, %d%% loss", avg, p.lossPercent)))
                if (st != CheckStatus.OK) { advice.add(Advice.MOVE_CLOSER); advice.add(Advice.CHANGE_CHANNEL) }
            }
        }

        val t0 = System.nanoTime()
        val dnsOk = try { InetAddress.getAllByName("www.google.com").isNotEmpty() } catch (e: Exception) { false }
        val dnsMs = (System.nanoTime() - t0) / 1e6
        checks.add(CheckResult(CheckId.DNS, when { !dnsOk -> CheckStatus.FAIL; dnsMs > 300 -> CheckStatus.WARN; else -> CheckStatus.OK }, String.format("%.0f ms", dnsMs)))
        if (!dnsOk || dnsMs > 300) advice.add(Advice.CHANGE_DNS)

        val internet = internetReachable()
        checks.add(CheckResult(CheckId.INTERNET, if (internet) CheckStatus.OK else CheckStatus.FAIL))
        if (!internet && checks.any { it.id == CheckId.ROUTER_REACHABLE && it.status == CheckStatus.OK }) {
            advice.add(Advice.RESTART_ROUTER); advice.add(Advice.CALL_ISP)
        }
        if (internet) {
            val ms = (0 until 4).mapNotNull { Pinger.tcpConnectMs("1.1.1.1", 443, 1500) }
            if (ms.isNotEmpty()) {
                val avg = ms.average()
                checks.add(CheckResult(CheckId.INTERNET_LATENCY, when { avg < 60 -> CheckStatus.OK; avg < 150 -> CheckStatus.WARN; else -> CheckStatus.FAIL }, String.format("%.0f ms", avg)))
            }
        }
        congestion?.let {
            val st = when { it < 40 -> CheckStatus.OK; it < 70 -> CheckStatus.WARN; else -> CheckStatus.FAIL }
            checks.add(CheckResult(CheckId.CHANNEL, st, "$it%"))
            if (st != CheckStatus.OK) { advice.add(Advice.CHANGE_CHANNEL); advice.add(Advice.USE_5GHZ) }
        }
        if (advice.isEmpty()) advice.add(Advice.ALL_GOOD)
        DiagnosticReport(checks, advice.toList())
    }

    fun internetReachable(): Boolean = try {
        val c = URL("https://connectivitycheck.gstatic.com/generate_204").openConnection() as HttpURLConnection
        c.connectTimeout = 4000; c.readTimeout = 4000; c.instanceFollowRedirects = false
        val code = c.responseCode
        c.disconnect()
        code == 204
    } catch (e: Exception) {
        Pinger.tcpConnectMs("1.1.1.1", 443, 3000) != null
    }
}
