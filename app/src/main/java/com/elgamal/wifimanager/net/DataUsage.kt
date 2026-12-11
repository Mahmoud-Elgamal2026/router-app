package com.elgamal.wifimanager.net

import android.app.AppOpsManager
import android.app.usage.NetworkStatsManager
import android.content.Context
import android.net.ConnectivityManager
import android.os.Build
import android.os.Process
import java.util.Calendar

data class DataUsageInfo(val usedBytes: Long, val cycleStart: Long, val cycleEnd: Long, val bundleBytes: Long) {
    val percent: Int get() = if (bundleBytes <= 0) 0 else ((usedBytes * 100) / bundleBytes).toInt()
    val daysLeft: Int get() = (((cycleEnd - System.currentTimeMillis()) / 86_400_000L).toInt()).coerceAtLeast(0)
}

/** This phone's mobile data use in the current bundle cycle (needs "Usage access" permission). */
object DataUsage {
    fun hasAccess(context: Context): Boolean {
        val ops = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        @Suppress("DEPRECATION")
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
            ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        else ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        return mode == AppOpsManager.MODE_ALLOWED
    }

    fun cycle(startDay: Int, now: Long = System.currentTimeMillis()): Pair<Long, Long> {
        val c = Calendar.getInstance().apply { timeInMillis = now }
        val day = startDay.coerceIn(1, 28)
        val start = Calendar.getInstance().apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            set(Calendar.DAY_OF_MONTH, day)
            if (c.get(Calendar.DAY_OF_MONTH) < day) add(Calendar.MONTH, -1)
        }
        val end = (start.clone() as Calendar).apply { add(Calendar.MONTH, 1) }
        return start.timeInMillis to end.timeInMillis
    }

    @Suppress("DEPRECATION")
    fun mobileUsage(context: Context, startDay: Int, bundleGb: Double): DataUsageInfo? {
        if (!hasAccess(context)) return null
        val (start, end) = cycle(startDay)
        return try {
            val nsm = context.getSystemService(Context.NETWORK_STATS_SERVICE) as NetworkStatsManager
            val b = nsm.querySummaryForDevice(ConnectivityManager.TYPE_MOBILE, null, start, System.currentTimeMillis())
            DataUsageInfo(b.rxBytes + b.txBytes, start, end, (bundleGb * 1024 * 1024 * 1024).toLong())
        } catch (e: Exception) {
            null
        }
    }
}
