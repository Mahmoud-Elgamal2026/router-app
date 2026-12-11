package com.elgamal.wifimanager.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Small JSON-in-SharedPreferences store. Everything the app remembers lives here
 * (device names, speed history, routers, survey). Passwords are encrypted by [SecretBox] first.
 */
class Store(context: Context) {
    private val prefs = context.getSharedPreferences("wifi_manager_store", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private val _settings = MutableStateFlow(load("settings") ?: AppSettings())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private val _devices = MutableStateFlow(load<List<KnownDevice>>("devices") ?: emptyList())
    val devices: StateFlow<List<KnownDevice>> = _devices.asStateFlow()

    private val _speed = MutableStateFlow(load<List<SpeedResult>>("speed") ?: emptyList())
    val speedHistory: StateFlow<List<SpeedResult>> = _speed.asStateFlow()

    private val _routers = MutableStateFlow(load<List<RouterProfile>>("routers") ?: emptyList())
    val routers: StateFlow<List<RouterProfile>> = _routers.asStateFlow()

    private val _survey = MutableStateFlow(load("survey") ?: SurveyData())
    val survey: StateFlow<SurveyData> = _survey.asStateFlow()

    private val _snapshots = MutableStateFlow(load<List<WifiSnapshot>>("snapshots") ?: emptyList())
    val snapshots: StateFlow<List<WifiSnapshot>> = _snapshots.asStateFlow()

    private val _outages = MutableStateFlow(load<List<Outage>>("outages") ?: emptyList())
    val outages: StateFlow<List<Outage>> = _outages.asStateFlow()

    private inline fun <reified T> load(key: String): T? = try {
        prefs.getString(key, null)?.let { json.decodeFromString<T>(it) }
    } catch (e: Exception) {
        null
    }

    private inline fun <reified T> save(key: String, value: T) {
        prefs.edit().putString(key, json.encodeToString(value)).apply()
    }

    @Synchronized fun updateSettings(f: (AppSettings) -> AppSettings) {
        val v = f(_settings.value); _settings.value = v; save("settings", v)
    }

    @Synchronized fun updateDevices(f: (List<KnownDevice>) -> List<KnownDevice>) {
        val v = f(_devices.value); _devices.value = v; save("devices", v)
    }

    @Synchronized fun addSpeedResult(r: SpeedResult) {
        val v = (_speed.value + r).takeLast(1000); _speed.value = v; save("speed", v)
    }

    @Synchronized fun clearSpeedHistory() { _speed.value = emptyList(); save("speed", emptyList<SpeedResult>()) }

    @Synchronized fun updateRouters(f: (List<RouterProfile>) -> List<RouterProfile>) {
        val v = f(_routers.value); _routers.value = v; save("routers", v)
    }

    @Synchronized fun updateSurvey(f: (SurveyData) -> SurveyData) {
        val v = f(_survey.value); _survey.value = v; save("survey", v)
    }

    @Synchronized fun addSnapshot(s: WifiSnapshot) {
        // keep only the oldest snapshot per router+network: that is "the settings before the app changed anything"
        if (_snapshots.value.any { it.routerId == s.routerId && it.networkId == s.networkId }) return
        val v = _snapshots.value + s; _snapshots.value = v; save("snapshots", v)
    }

    @Synchronized fun removeSnapshots(routerId: String) {
        val v = _snapshots.value.filterNot { it.routerId == routerId }; _snapshots.value = v; save("snapshots", v)
    }

    @Synchronized fun updateOutages(f: (List<Outage>) -> List<Outage>) {
        val v = f(_outages.value).takeLast(200); _outages.value = v; save("outages", v)
    }

    fun getString(key: String): String? = prefs.getString("raw_$key", null)
    fun putString(key: String, value: String?) { prefs.edit().putString("raw_$key", value).apply() }

    private val _pause = MutableStateFlow(load<List<PauseRule>>("pause") ?: emptyList())
    val pauseRules: StateFlow<List<PauseRule>> = _pause.asStateFlow()
    @Synchronized fun updatePauseRules(f: (List<PauseRule>) -> List<PauseRule>) { _pause.value = f(_pause.value); save("pause", _pause.value) }

    private val _guest = MutableStateFlow(load<GuestSession>("guest"))
    val guest: StateFlow<GuestSession?> = _guest.asStateFlow()
    @Synchronized fun setGuest(g: GuestSession?) { _guest.value = g; if (g == null) prefs.edit().remove("guest").apply() else save("guest", g) }

    private val _priority = MutableStateFlow(load<PriorityDevice>("priority"))
    val priority: StateFlow<PriorityDevice?> = _priority.asStateFlow()
    @Synchronized fun setPriority(p: PriorityDevice?) { _priority.value = p; if (p == null) prefs.edit().remove("priority").apply() else save("priority", p) }
}
