package com.elgamal.wifimanager.data

import android.content.Context
import com.elgamal.wifimanager.core.Mac
import com.elgamal.wifimanager.router.RouterDevice
import org.json.JSONObject

/**
 * How much internet each device used today, worked out only from the router's own byte counter per device.
 * The router's counter starts from zero when a device connects, so each read adds what grew since the last read.
 * Nothing here comes from outside the router.
 */
object UsageToday {
    data class Row(val mac: String, val today: Long, val sinceConnect: Long)

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("usage_today", Context.MODE_PRIVATE)
    private fun day(): String = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US).format(java.util.Date())

    @Synchronized
    fun record(ctx: Context, devs: List<RouterDevice>) {
        val withCounter = devs.filter { it.rxBytes != null || it.txBytes != null }
        if (withCounter.isEmpty()) return
        val p = prefs(ctx)
        val today = day()
        val last = runCatching { JSONObject(p.getString("last", "{}")) }.getOrElse { JSONObject() }
        val used = if (p.getString("day", null) == today) runCatching { JSONObject(p.getString("used", "{}")) }.getOrElse { JSONObject() } else JSONObject()
        val since = JSONObject()
        for (d in withCounter) {
            val mac = Mac.normalize(d.mac) ?: continue
            val total = (d.rxBytes ?: 0L) + (d.txBytes ?: 0L)
            since.put(mac, total)
            val prev = if (last.has(mac)) last.optLong(mac) else null
            val grew = when {
                prev == null -> 0L          // first time this device is seen: nothing to compare with yet
                total >= prev -> total - prev
                else -> total               // the counter started over (device reconnected or router restarted)
            }
            if (grew > 0) used.put(mac, used.optLong(mac) + grew)
            last.put(mac, total)
        }
        p.edit().putString("day", today).putString("last", last.toString()).putString("used", used.toString())
            .putString("since", since.toString()).putLong("since_at", System.currentTimeMillis()).apply()
    }

    fun rows(ctx: Context): List<Row> {
        val p = prefs(ctx)
        val used = if (p.getString("day", null) == day()) runCatching { JSONObject(p.getString("used", "{}")) }.getOrElse { JSONObject() } else JSONObject()
        val since = runCatching { JSONObject(p.getString("since", "{}")) }.getOrElse { JSONObject() }
        val macs = (used.keys().asSequence() + since.keys().asSequence()).toSet()
        return macs.map { Row(it, used.optLong(it), since.optLong(it)) }.sortedWith(compareByDescending<Row> { it.today }.thenByDescending { it.sinceConnect })
    }

    fun lastReadAt(ctx: Context): Long = prefs(ctx).getLong("since_at", 0L)
}
