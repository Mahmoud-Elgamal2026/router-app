package com.elgamal.wifimanager.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.TimeUnit

data class PingStats(val sent: Int, val received: Int, val avgMs: Double?, val minMs: Double?, val maxMs: Double?, val jitterMs: Double?) {
    val lossPercent: Int get() = if (sent == 0) 100 else ((sent - received) * 100) / sent
}

object Pinger {
    private val timeRe = Regex("time[=<]([0-9.]+)\\s*ms")

    /** Uses the system ping binary when available (real ICMP), otherwise TCP/echo reachability timing. */
    suspend fun ping(host: String, count: Int = 5, timeoutMs: Int = 1000): PingStats = withContext(Dispatchers.IO) {
        val times = systemPing(host, count, timeoutMs) ?: fallbackPing(host, count, timeoutMs)
        stats(count, times)
    }

    private fun systemPing(host: String, count: Int, timeoutMs: Int): List<Double>? = try {
        val w = maxOf(1, timeoutMs / 1000)
        val p = ProcessBuilder("/system/bin/ping", "-c", count.toString(), "-i", "0.3", "-W", w.toString(), host)
            .redirectErrorStream(true).start()
        val finished = p.waitFor((count * (timeoutMs + 400L)) + 2000L, TimeUnit.MILLISECONDS)
        if (!finished) { p.destroy(); null } else {
            val text = p.inputStream.bufferedReader().readText()
            if (!text.contains("bytes from") && !text.contains("packets transmitted")) null
            else timeRe.findAll(text).map { it.groupValues[1].toDouble() }.toList()
        }
    } catch (e: Exception) {
        null
    }

    private fun fallbackPing(host: String, count: Int, timeoutMs: Int): List<Double> {
        val out = ArrayList<Double>()
        val addr = try { InetAddress.getByName(host) } catch (e: Exception) { return out }
        repeat(count) {
            val t0 = System.nanoTime()
            val ok = try { addr.isReachable(timeoutMs) } catch (e: Exception) { false }
            if (ok) out.add((System.nanoTime() - t0) / 1e6)
        }
        return out
    }

    /** Time to open a TCP connection; refused also counts as "reached". */
    fun tcpConnectMs(host: String, port: Int, timeoutMs: Int): Double? {
        val t0 = System.nanoTime()
        return try {
            Socket().use { it.connect(InetSocketAddress(host, port), timeoutMs) }
            (System.nanoTime() - t0) / 1e6
        } catch (e: java.net.ConnectException) {
            if (e.message?.contains("refused", ignoreCase = true) == true) (System.nanoTime() - t0) / 1e6 else null
        } catch (e: Exception) {
            null
        }
    }

    fun stats(sent: Int, times: List<Double>): PingStats {
        if (times.isEmpty()) return PingStats(sent, 0, null, null, null, null)
        val jitter = if (times.size < 2) 0.0 else times.zipWithNext { a, b -> kotlin.math.abs(a - b) }.average()
        return PingStats(sent, times.size, times.average(), times.min(), times.max(), jitter)
    }
}
