package com.elgamal.wifimanager.app

import android.app.Application
import com.elgamal.wifimanager.data.Store
import com.elgamal.wifimanager.net.DeviceScanner
import com.elgamal.wifimanager.net.NetworkInfoProvider
import com.elgamal.wifimanager.net.OuiRepository
import com.elgamal.wifimanager.work.Notifier
import com.elgamal.wifimanager.work.Scheduler

class WifiApp : Application() {
    lateinit var store: Store; private set
    lateinit var oui: OuiRepository; private set
    lateinit var scanner: DeviceScanner; private set
    lateinit var network: NetworkInfoProvider; private set
    lateinit var routers: RouterManager; private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        CrashLog.install(this)
        store = Store(this)
        oui = OuiRepository(this)
        network = NetworkInfoProvider(this)
        scanner = DeviceScanner(this, oui)
        routers = RouterManager(this, store)
        Notifier.createChannels(this)
        com.elgamal.wifimanager.ui.screens.WebExec.install(this)
        Scheduler.apply(this, store.settings.value)
    }

    companion object {
        lateinit var instance: WifiApp; private set
    }
}

/** Keeps the last crash's details on the phone so the user can copy them and send them; nothing is sent by itself. */
object CrashLog {
    private const val FILE = "last_crash.txt"
    fun install(app: Application) {
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { th, e ->
            runCatching {
                val v = runCatching { app.packageManager.getPackageInfo(app.packageName, 0).versionName }.getOrNull()
                val text = "راوتري $v · Android ${android.os.Build.VERSION.SDK_INT} · ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}\n" +
                    "${java.util.Date()} · thread ${th.name}\n" + android.util.Log.getStackTraceString(e)
                java.io.File(app.filesDir, FILE).writeText(text.take(12000))
            }
            prev?.uncaughtException(th, e)
        }
    }
    fun read(app: android.content.Context): String? = runCatching { java.io.File(app.filesDir, FILE).takeIf { it.exists() }?.readText() }.getOrNull()
    fun clear(app: android.content.Context) { runCatching { java.io.File(app.filesDir, FILE).delete() } }
}
