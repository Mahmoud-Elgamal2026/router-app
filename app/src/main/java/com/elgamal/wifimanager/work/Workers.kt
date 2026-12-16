package com.elgamal.wifimanager.work

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.elgamal.wifimanager.app.WifiApp
import com.elgamal.wifimanager.data.AppSettings
import com.elgamal.wifimanager.data.KnownDevice
import com.elgamal.wifimanager.data.Outage
import com.elgamal.wifimanager.data.PauseRule
import com.elgamal.wifimanager.data.SpeedResult
import com.elgamal.wifimanager.net.DataUsage
import com.elgamal.wifimanager.net.Diagnostics
import com.elgamal.wifimanager.net.SpeedTester
import com.elgamal.wifimanager.router.Capability
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

object Scheduler {
    private const val MONITOR = "monitor"
    private const val SPEED = "speed"

    fun apply(context: Context, s: AppSettings) {
        val wm = WorkManager.getInstance(context)
        val net = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
        val needMonitor = s.newDeviceAlerts || s.internetDownAlerts || s.dataBundleGb > 0 ||
            (context.applicationContext as WifiApp).let { it.store.pauseRules.value.any { r -> r.enabled } || it.store.guest.value?.closed == false }
        if (needMonitor) {
            wm.enqueueUniquePeriodicWork(
                MONITOR, ExistingPeriodicWorkPolicy.UPDATE,
                PeriodicWorkRequestBuilder<MonitorWorker>(s.monitorEveryMinutes.coerceAtLeast(15).toLong(), TimeUnit.MINUTES).build()
            )
        } else wm.cancelUniqueWork(MONITOR)
        if (s.scheduledSpeedTests) {
            wm.enqueueUniquePeriodicWork(
                SPEED, ExistingPeriodicWorkPolicy.UPDATE,
                PeriodicWorkRequestBuilder<SpeedWorker>(s.speedTestEveryHours.coerceIn(1, 24).toLong(), TimeUnit.HOURS)
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).build()).build()
            )
        } else wm.cancelUniqueWork(SPEED)
    }
}

private fun ar(s: AppSettings) = s.language != "en"
private fun t(s: AppSettings, a: String, e: String) = if (ar(s)) a else e

/** Every 15 minutes or more: internet down, new devices, data bundle, guest expiry, pause schedules. */
class MonitorWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as WifiApp
        val store = app.store
        val s = store.settings.value
        try { checkInternet(app, s) } catch (_: Exception) {}
        try { if (s.newDeviceAlerts) checkDevices(app, s) } catch (_: Exception) {}
        try { checkData(app, s) } catch (_: Exception) {}
        try { checkGuest(app, s) } catch (_: Exception) {}
        try { checkPause(app, s) } catch (_: Exception) {}
        return Result.success()
    }

    private suspend fun checkInternet(app: WifiApp, s: AppSettings) {
        if (!s.internetDownAlerts) return
        val link = app.network.snapshot()
        if (!link.isWifi) return
        val up = Diagnostics.internetReachable()
        val store = app.store
        val open = store.outages.value.lastOrNull()?.takeIf { it.end == null }
        val fmt = SimpleDateFormat("HH:mm", Locale.US)
        if (!up && open == null) {
            store.updateOutages { (it + Outage(System.currentTimeMillis())).takeLast(200) }
            Notifier.notify(app, Notifier.CH_INTERNET, 2001,
                t(s, "الإنترنت فصل", "Internet is down"),
                t(s, "الواي فاي شغال لكن مفيش إنترنت على ${link.ssid ?: "الشبكة"}.", "Wi-Fi works but there is no internet on ${link.ssid ?: "the network"}."),
                "diagnostics")
        } else if (up && open != null) {
            val end = System.currentTimeMillis()
            store.updateOutages { l -> l.dropLast(1) + open.copy(end = end) }
            val mins = ((end - open.start) / 60000).coerceAtLeast(1)
            Notifier.alert(app, s, Notifier.CH_INTERNET, 2002,
                t(s, "الإنترنت رجع", "Internet is back"),
                t(s, "كان فاصل من ${fmt.format(Date(open.start))} لحد ${fmt.format(Date(end))} (حوالي $mins دقيقة).",
                    "It was down from ${fmt.format(Date(open.start))} to ${fmt.format(Date(end))} (about $mins min)."))
        }
    }

    private suspend fun checkDevices(app: WifiApp, s: AppSettings) {
        val link = app.network.snapshot()
        if (!link.isWifi) return
        val store = app.store
        val known = store.devices.value.associateBy { it.key }
        val firstRun = known.isEmpty()
        val now = System.currentTimeMillis()
        data class Seen(val key: String, val ip: String?, val mac: String?, val name: String?, val vendor: String?)
        val seen = LinkedHashMap<String, Seen>()
        app.routers.withBackgroundSession { a ->
            if (Capability.DEVICES in a.capabilities) try {
                a.devices().also { com.elgamal.wifimanager.data.UsageToday.record(app, it) }.filter { it.active }.forEach { d -> seen[d.mac] = Seen(d.mac, d.ip, d.mac, d.name, app.oui.vendorFor(d.mac)) }
            } catch (_: Exception) {}
        }
        app.scanner.scan(link, {}, quick = true).filterNot { it.isSelf }.forEach { d ->
            if (!seen.containsKey(d.key) && seen.values.none { it.ip == d.ip && d.mac == null }) seen[d.key] = Seen(d.key, d.ip, d.mac, d.bestName, d.vendor)
        }
        val newOnes = seen.values.filter { it.key !in known }
        store.updateDevices { list ->
            val m = list.associateBy { it.key }.toMutableMap()
            seen.values.forEach { v ->
                val old = m[v.key]
                m[v.key] = (old ?: KnownDevice(key = v.key, firstSeen = now)).copy(
                    ip = v.ip ?: old?.ip, mac = v.mac ?: old?.mac, lastName = v.name ?: old?.lastName, vendor = v.vendor ?: old?.vendor, lastSeen = now
                )
            }
            m.values.toList()
        }
        if (firstRun) return
        newOnes.take(5).forEachIndexed { i, d ->
            val label = d.name ?: d.vendor ?: d.ip ?: d.key
            Notifier.alert(app, s, Notifier.CH_DEVICES, 3000 + (d.key.hashCode() and 0xfff),
                t(s, "جهاز جديد دخل على الواي فاي", "New device joined your Wi-Fi"),
                t(s, "$label (${d.ip ?: "-"}) على ${link.ssid ?: "شبكتك"}. لو مش تبعك، اضغط «اقفل النت عنه».",
                    "$label (${d.ip ?: "-"}) on ${link.ssid ?: "your network"}. If it isn't yours, tap \"Block it\"."),
                "devices",
                com.elgamal.wifimanager.core.Mac.normalize(d.mac)?.let { m ->
                    listOf(t(s, "اقفل النت عنه", "Block it") to "block/" + m.replace(":", "-"))
                } ?: emptyList())
        }
    }

    private fun checkData(app: WifiApp, s: AppSettings) {
        if (s.dataBundleGb <= 0) return
        val info = DataUsage.mobileUsage(app, s.dataCycleStartDay, s.dataBundleGb) ?: return
        val cycleKey = info.cycleStart.toString()
        if (info.percent >= s.dataWarnPercent && s.lastDataWarnCycle != cycleKey) {
            app.store.updateSettings { it.copy(lastDataWarnCycle = cycleKey) }
            Notifier.notify(app, Notifier.CH_GENERAL, 4001,
                t(s, "باقة الموبايل قربت تخلص", "Mobile data bundle almost used"),
                t(s, "استهلكت ${info.percent}% من باقتك، وفاضل ${info.daysLeft} يوم على التجديد.", "You used ${info.percent}% of your bundle, ${info.daysLeft} days until renewal."),
                "data")
        }
    }

    private suspend fun checkGuest(app: WifiApp, s: AppSettings) {
        val g = app.store.guest.value ?: return
        if (g.closed || System.currentTimeMillis() < g.expiresAt) return
        val changed = app.routers.expireGuest()
        Notifier.notify(app, Notifier.CH_GENERAL, 5001,
            t(s, "وقت شبكة الضيوف خلص", "Guest Wi-Fi time is over"),
            if (changed) t(s, "قفلت شبكة الضيوف \"${g.ssid}\" وغيّرت كلمة السر.", "I turned off guest network \"${g.ssid}\" and changed its password.")
            else t(s, "اضغط هنا عشان تقفل شبكة الضيوف \"${g.ssid}\" من صفحة الراوتر.", "Tap to turn off guest network \"${g.ssid}\" on the router page."),
            "router")
    }

    private suspend fun checkPause(app: WifiApp, s: AppSettings) {
        val rules = app.store.pauseRules.value.filter { it.enabled }
        if (rules.isEmpty()) return
        if (rules.none { PauseSchedule.isPausedNow(it) != it.appliedPaused }) return
        // ZTE routers allow one admin session, so there is no separate background sign-in: use the app's session,
        // and if it closed, sign in again the way the app does (unless the user tapped «خروج»).
        val done = app.routers.withBackgroundSession { a -> applyPause(app, s, rules, a); true }
        if (done == true) return
        val a = if (!app.routers.signedOut) runCatching { app.routers.ensureLoggedIn() }.getOrNull() else null
        applyPause(app, s, rules, a)
    }

    private suspend fun applyPause(app: WifiApp, s: AppSettings, rules: List<com.elgamal.wifimanager.data.PauseRule>, a: com.elgamal.wifimanager.router.RouterAdapter?) {
        val canBlock = a != null && (Capability.PAUSE in a.capabilities || Capability.BLOCK in a.capabilities)
        for (r in rules) {
            val want = PauseSchedule.isPausedNow(r)
            if (r.appliedPaused == want) continue
            var done = false
            if (canBlock) done = try { a!!.setBlocked(r.mac, r.name, want); true } catch (e: Exception) { false }
            if (done) app.store.updatePauseRules { l -> l.map { if (it.id == r.id) it.copy(appliedPaused = want) else it } }
            // When it didn't work, try again on the next check (about 15 minutes), but tell the user only once.
            val failKey = "pausefail_${r.id}_$want"
            if (done) app.store.putString(failKey, null)
            else if (app.store.getString(failKey) != null) continue
            else app.store.putString(failKey, "1")
            Notifier.notify(app, Notifier.CH_GENERAL, 6000 + (r.id.hashCode() and 0xfff),
                if (want) t(s, "وقت إيقاف ${r.name}", "Time to pause ${r.name}") else t(s, "وقت رجوع ${r.name}", "Time to resume ${r.name}"),
                when {
                    done && want -> t(s, "وقفت الإنترنت عن ${r.name}.", "Internet paused for ${r.name}.")
                    done -> t(s, "رجّعت الإنترنت لـ ${r.name}.", "Internet resumed for ${r.name}.")
                    a == null -> t(s, "ما قدرتش أدخل الراوتر في الوقت ده، فما غيّرتش حاجة. هحاول تاني كل ربع ساعة، أو افتح التطبيق وادخل الراوتر.", "Couldn't sign in to the router at this time, so nothing changed. I'll try again every 15 minutes, or open the app and sign in.")
                    else -> t(s, "الراوتر ما نفّذش التغيير. هحاول تاني كل ربع ساعة.", "The router didn't make the change. I'll try again every 15 minutes.")
                },
                "devices")
        }
    }
}

object PauseSchedule {
    fun isPausedNow(r: PauseRule, cal: Calendar = Calendar.getInstance()): Boolean {
        val dow = ((cal.get(Calendar.DAY_OF_WEEK) + 5) % 7) + 1 // Monday = 1
        val minute = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        return if (r.startMinute <= r.endMinute) {
            dow in r.days && minute >= r.startMinute && minute < r.endMinute
        } else {
            // crosses midnight: e.g. 22:00 -> 07:00; the morning part belongs to the previous day's rule
            val prevDow = if (dow == 1) 7 else dow - 1
            (dow in r.days && minute >= r.startMinute) || (prevDow in r.days && minute < r.endMinute)
        }
    }
}

/** Scheduled speed test, to see if the internet gets slower at certain hours. */
class SpeedWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as WifiApp
        val link = app.network.snapshot()
        if (!link.isWifi) return Result.success()
        return try {
            val r = SpeedTester().run(downloadSeconds = 6, uploadSeconds = 5, streams = 4) {}
            val gw = link.gateway?.let { com.elgamal.wifimanager.net.Pinger.ping(it, 4, 800).avgMs }
            app.store.addSpeedResult(SpeedResult(System.currentTimeMillis(), r.downMbps ?: 0.0, r.upMbps ?: 0.0, r.pingMs ?: 0.0, r.jitterMs ?: 0.0, gw, r.server, link.ssid, scheduled = true))
            Result.success()
        } catch (e: Exception) {
            Result.retry()
        }
    }
}
