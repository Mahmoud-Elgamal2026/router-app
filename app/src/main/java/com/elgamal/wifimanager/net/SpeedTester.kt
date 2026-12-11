package com.elgamal.wifimanager.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink
import java.util.Collections
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

enum class SpeedPhase { PING, DOWNLOAD, UPLOAD, DONE }

data class SpeedProgress(
    val phase: SpeedPhase,
    val currentMbps: Double = 0.0,
    val pingMs: Double? = null,
    val jitterMs: Double? = null,
    val downMbps: Double? = null,
    val upMbps: Double? = null,
    val fraction: Float = 0f,
    val server: String? = null,
    val clientIp: String? = null
)

/**
 * Internet speed test against Cloudflare's public speed endpoints (the same ones speed.cloudflare.com uses).
 * Several parallel streams for a fixed time, so a fast line is measured properly.
 */
class SpeedTester {
    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)
        .build()

    private val base = "https://speed.cloudflare.com"

    suspend fun run(
        downloadSeconds: Int = 10,
        uploadSeconds: Int = 8,
        streams: Int = 4,
        onProgress: (SpeedProgress) -> Unit
    ): SpeedProgress = withContext(Dispatchers.IO) {
        val (server, clientIp) = trace()
        onProgress(SpeedProgress(SpeedPhase.PING, server = server, clientIp = clientIp))

        // Latency: small requests over a warm connection
        val pings = ArrayList<Double>()
        repeat(12) { i ->
            val t0 = System.nanoTime()
            try {
                client.newCall(Request.Builder().url("$base/__down?bytes=0").build()).execute().use { it.body?.bytes() }
                if (i > 1) pings.add((System.nanoTime() - t0) / 1e6)
            } catch (_: Exception) {}
            onProgress(SpeedProgress(SpeedPhase.PING, fraction = (i + 1) / 12f, server = server, clientIp = clientIp))
        }
        val ping = Pinger.stats(10, pings)
        val pingMs = ping.minMs?.let { min -> pings.sorted().take(maxOf(1, pings.size / 2)).average().coerceAtLeast(min) }

        val down = measure(true, downloadSeconds, streams) {
            onProgress(SpeedProgress(SpeedPhase.DOWNLOAD, it.first, pingMs, ping.jitterMs, fraction = it.second, server = server, clientIp = clientIp))
        }
        val up = measure(false, uploadSeconds, streams) {
            onProgress(SpeedProgress(SpeedPhase.UPLOAD, it.first, pingMs, ping.jitterMs, down, fraction = it.second, server = server, clientIp = clientIp))
        }
        val result = SpeedProgress(SpeedPhase.DONE, 0.0, pingMs, ping.jitterMs, down, up, 1f, server, clientIp)
        onProgress(result)
        result
    }

    /** Returns Mbps, skipping the first 1.5 s (TCP ramp-up). */
    private suspend fun measure(download: Boolean, seconds: Int, streams: Int, tick: (Pair<Double, Float>) -> Unit): Double = coroutineScope {
        val bytes = AtomicLong(0)
        val calls = Collections.synchronizedList(ArrayList<Call>())
        val start = System.nanoTime()
        val endAt = start + seconds * 1_000_000_000L
        val workers = (0 until streams).map {
            async(Dispatchers.IO) {
                while (isActive && System.nanoTime() < endAt) {
                    try {
                        val call = if (download) {
                            client.newCall(Request.Builder().url("$base/__down?bytes=50000000").build())
                        } else {
                            client.newCall(Request.Builder().url("$base/__up").post(CountingBody(8_000_000, bytes, endAt)).build())
                        }
                        calls.add(call)
                        call.execute().use { resp ->
                            if (download) {
                                val src = resp.body?.byteStream() ?: return@use
                                val buf = ByteArray(64 * 1024)
                                while (System.nanoTime() < endAt) {
                                    val n = src.read(buf)
                                    if (n < 0) break
                                    bytes.addAndGet(n.toLong())
                                }
                            }
                        }
                    } catch (_: Exception) {
                        if (System.nanoTime() >= endAt) break
                        delay(200)
                    }
                }
            }
        }
        var rampBytes = 0L
        var rampTime = 0L
        var lastBytes = 0L
        var lastT = start
        val ticker = launch {
            while (isActive && System.nanoTime() < endAt) {
                delay(250)
                val now = System.nanoTime()
                val b = bytes.get()
                if (rampTime == 0L && now - start > 1_500_000_000L) { rampTime = now; rampBytes = b }
                val inst = (b - lastBytes) * 8.0 / ((now - lastT) / 1e9) / 1e6
                lastBytes = b; lastT = now
                tick(inst to ((now - start).toFloat() / (endAt - start)).coerceIn(0f, 1f))
            }
        }
        workers.forEach { it.await() }
        synchronized(calls) { calls.forEach { it.cancel() } }
        ticker.cancel()
        val end = System.nanoTime()
        val total = bytes.get()
        if (rampTime == 0L || end <= rampTime) total * 8.0 / ((end - start) / 1e9) / 1e6
        else (total - rampBytes) * 8.0 / ((end - rampTime) / 1e9) / 1e6
    }

    private class CountingBody(val size: Long, val counter: AtomicLong, val endAt: Long) : RequestBody() {
        override fun contentType() = "application/octet-stream".toMediaType()
        override fun contentLength() = size
        override fun writeTo(sink: BufferedSink) {
            val chunk = ByteArray(32 * 1024)
            var left = size
            while (left > 0) {
                if (System.nanoTime() > endAt) throw java.io.IOException("time up")
                val n = minOf(left, chunk.size.toLong()).toInt()
                sink.write(chunk, 0, n)
                sink.flush()
                counter.addAndGet(n.toLong())
                left -= n
            }
        }
    }

    /** Cloudflare trace: colo (server city code) and our public IP. */
    private fun trace(): Pair<String?, String?> = try {
        client.newCall(Request.Builder().url("$base/cdn-cgi/trace").build()).execute().use { r ->
            val m = r.body?.string().orEmpty().lines().mapNotNull {
                val i = it.indexOf('='); if (i > 0) it.substring(0, i) to it.substring(i + 1) else null
            }.toMap()
            Pair(m["colo"]?.let { "Cloudflare $it" }, m["ip"])
        }
    } catch (e: Exception) {
        Pair(null, null)
    }
}
