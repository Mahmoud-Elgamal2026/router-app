package com.elgamal.wifimanager.net

import android.content.Context
import com.elgamal.wifimanager.core.Mac
import com.elgamal.wifimanager.core.OuiParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * MAC vendor lookup ("this MAC belongs to Samsung"). The full IEEE list is ~5 MB, so it is downloaded once
 * from the phone (Settings > Update vendor list) and cached as a compact file.
 */
class OuiRepository(private val context: Context) {
    private val file = File(context.filesDir, "oui.tsv")
    @Volatile private var map: Map<String, String>? = null

    val isLoaded: Boolean get() = file.exists()
    val entryCount: Int get() = ensure().size

    private fun ensure(): Map<String, String> {
        map?.let { return it }
        val m = HashMap<String, String>()
        if (file.exists()) {
            try {
                file.forEachLine { line ->
                    val i = line.indexOf('\t')
                    if (i == 6) m[line.substring(0, 6)] = line.substring(7)
                }
            } catch (_: Exception) {}
        }
        map = m
        return m
    }

    fun vendorFor(mac: String?): String? {
        if (mac == null) return null
        if (Mac.isRandomized(mac)) return null
        val key = Mac.ouiKey(mac) ?: return null
        return ensure()[key]
    }

    /** Returns number of vendors saved. */
    suspend fun download(): Result<Int> = withContext(Dispatchers.IO) {
        val client = OkHttpClient.Builder().readTimeout(60, TimeUnit.SECONDS).build()
        val sources = listOf(
            "https://standards-oui.ieee.org/oui/oui.csv",
            "https://www.wireshark.org/download/automated/data/manuf"
        )
        var lastError: Exception? = null
        for (url in sources) {
            try {
                val req = Request.Builder().url(url).header("User-Agent", "Mozilla/5.0 (Android) WifiManagerApp").build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
                    val parsed = OuiParser.parse(resp.body!!.string())
                    if (parsed.size < 1000) throw IllegalStateException("list too short")
                    file.bufferedWriter().use { w -> parsed.forEach { (k, v) -> w.write("$k\t$v\n") } }
                    map = parsed
                    return@withContext Result.success(parsed.size)
                }
            } catch (e: Exception) {
                lastError = e
            }
        }
        Result.failure(lastError ?: IllegalStateException("download failed"))
    }
}
