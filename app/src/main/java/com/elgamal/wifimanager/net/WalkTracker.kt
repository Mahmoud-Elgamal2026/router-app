package com.elgamal.wifimanager.net

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.elgamal.wifimanager.app.WifiApp
import com.elgamal.wifimanager.core.WalkAnalysis
import com.elgamal.wifimanager.core.WalkSample
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

data class WalkState(
    val running: Boolean = false,
    val samples: List<WalkSample> = emptyList(),
    val x: Double = 0.0,
    val y: Double = 0.0,
    /** radians, 0 = the way the phone faced at start, positive = turned right */
    val heading: Double = 0.0,
    val steps: Int = 0,
    val rssi: Int? = null,
    val sourceKey: String? = null,
    val ssid: String? = null,
    val scans: Int = 0,
    val stepSensor: Boolean = true,
    val noCompass: Boolean = false,
    val notOnWifi: Boolean = false
)

/**
 * Pedestrian dead reckoning plus Wi-Fi readings: every step moves the position
 * [stepMeters] along the current heading; every second records the phone's own
 * connection strength there; a scan runs whenever Android allows it (about every
 * 30 s) to hear the router and each access point separately.
 */
class WalkTracker(private val context: Context, private val stepMeters: Double = 0.7) : SensorEventListener {
    private val sm = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val scanner = WifiScanner(context)
    private val _state = MutableStateFlow(WalkState())
    val state: StateFlow<WalkState> = _state.asStateFlow()

    private var scope: CoroutineScope? = null
    private var startAzimuth: Double? = null
    private var heading = 0.0
    private var x = 0.0
    private var y = 0.0
    private var steps = 0
    private var peak: WalkAnalysis.PeakStepDetector? = null
    private val rot = FloatArray(9)
    private val ori = FloatArray(3)
    private val ssids = LinkedHashSet<String>()
    private var lastHeard: Map<String, Int> = emptyMap()

    fun hasStepPermission(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACTIVITY_RECOGNITION) == PackageManager.PERMISSION_GRANTED

    fun start() {
        stop()
        synchronized(this) { x = 0.0; y = 0.0; steps = 0; heading = 0.0; startAzimuth = null; ssids.clear(); lastHeard = emptyMap() }
        val stepSensor = sm.getDefaultSensor(Sensor.TYPE_STEP_DETECTOR)?.takeIf { hasStepPermission() }
        val rotation = sm.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR) ?: sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        if (stepSensor != null) {
            peak = null
            sm.registerListener(this, stepSensor, SensorManager.SENSOR_DELAY_FASTEST)
        } else {
            peak = WalkAnalysis.PeakStepDetector()
            sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
        }
        rotation?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
        _state.value = WalkState(running = true, stepSensor = stepSensor != null, noCompass = rotation == null)

        val s = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        scope = s
        s.launch { while (isActive) { record(); delay(1000) } }
        s.launch { scanLoop() }
    }

    fun stop() {
        sm.unregisterListener(this)
        scope?.cancel()
        scope = null
        _state.value = _state.value.copy(running = false)
    }

    private suspend fun scanLoop() {
        delay(1500)
        while (scope?.isActive == true) {
            val res = try { scanner.scanFresh() } catch (_: Exception) { null }
            if (res != null && ssids.isNotEmpty()) {
                lastHeard = WalkAnalysis.heardFromScan(res, ssids)
                _state.value = _state.value.copy(scans = _state.value.scans + 1)
                record(withScan = true)
                delay(30_000)
            } else delay(10_000)
        }
    }

    @Synchronized
    private fun record(withScan: Boolean = false) {
        val link = try { WifiApp.instance.network.snapshot() } catch (_: Exception) { null }
        val onWifi = link?.isWifi == true
        val ssid = link?.ssid?.takeIf { onWifi && it.isNotBlank() && it != "<unknown ssid>" }
        ssid?.let { ssids.add(it) }
        val rssi = link?.rssi?.takeIf { onWifi && it in -110..-1 }
        val key = if (onWifi) WalkAnalysis.sourceKey(link?.bssid) else null
        val sample = WalkSample(x, y, System.currentTimeMillis(), rssi, key, if (withScan) lastHeard else emptyMap())
        val st = _state.value
        _state.value = st.copy(samples = st.samples + sample, x = x, y = y, heading = heading, steps = steps,
            rssi = rssi, sourceKey = key, ssid = ssid ?: st.ssid, notOnWifi = !onWifi)
    }

    @Synchronized
    private fun step() {
        steps++
        x += stepMeters * sin(heading)
        y += stepMeters * cos(heading)
        _state.value = _state.value.copy(x = x, y = y, steps = steps, heading = heading)
    }

    override fun onSensorChanged(e: SensorEvent) {
        when (e.sensor.type) {
            Sensor.TYPE_STEP_DETECTOR -> step()
            Sensor.TYPE_ACCELEROMETER -> {
                val m = sqrt((e.values[0] * e.values[0] + e.values[1] * e.values[1] + e.values[2] * e.values[2]).toDouble())
                if (peak?.onSample(m, e.timestamp / 1_000_000) == true) step()
            }
            Sensor.TYPE_GAME_ROTATION_VECTOR, Sensor.TYPE_ROTATION_VECTOR -> {
                SensorManager.getRotationMatrixFromVector(rot, e.values)
                SensorManager.getOrientation(rot, ori)
                val az = ori[0].toDouble()
                val start = startAzimuth ?: az.also { startAzimuth = it }
                heading = WalkAnalysis.angleDiff(az, start)
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
}
