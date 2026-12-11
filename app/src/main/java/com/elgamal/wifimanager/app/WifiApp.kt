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
        store = Store(this)
        oui = OuiRepository(this)
        network = NetworkInfoProvider(this)
        scanner = DeviceScanner(this, oui)
        routers = RouterManager(this, store)
        Notifier.createChannels(this)
        Scheduler.apply(this, store.settings.value)
    }

    companion object {
        lateinit var instance: WifiApp; private set
    }
}
