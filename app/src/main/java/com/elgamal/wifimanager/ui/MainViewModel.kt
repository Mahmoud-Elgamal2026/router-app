@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.elgamal.wifimanager.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.elgamal.wifimanager.app.WifiApp
import com.elgamal.wifimanager.core.AccessPoint
import com.elgamal.wifimanager.core.Band
import com.elgamal.wifimanager.core.ChannelAnalyzer
import com.elgamal.wifimanager.core.ChannelReport
import com.elgamal.wifimanager.data.KnownDevice
import com.elgamal.wifimanager.data.SpeedResult
import com.elgamal.wifimanager.net.DataUsage
import com.elgamal.wifimanager.net.DataUsageInfo
import com.elgamal.wifimanager.net.Device
import com.elgamal.wifimanager.net.DiagnosticReport
import com.elgamal.wifimanager.net.Diagnostics
import com.elgamal.wifimanager.net.LinkSnapshot
import com.elgamal.wifimanager.net.ScanProgress
import com.elgamal.wifimanager.net.SpeedProgress
import com.elgamal.wifimanager.net.SpeedTester
import com.elgamal.wifimanager.net.WifiScanner
import com.elgamal.wifimanager.net.Pinger
import com.elgamal.wifimanager.router.RouterDevice
import com.elgamal.wifimanager.router.RouterException
import com.elgamal.wifimanager.router.RouterInfo
import com.elgamal.wifimanager.router.WanInfo
import com.elgamal.wifimanager.router.WifiConfig
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class TuneState(
    val busy: Boolean = false,
    val items: List<com.elgamal.wifimanager.router.TuneItem> = emptyList(),
    /** item id -> true when the router now holds the new value */
    val results: Map<String, Boolean> = emptyMap(),
    val error: RouterException? = null,
    val restored: Boolean? = null,
    val backupTime: Long? = null,
    val scanned: Boolean = false,
    /** item id -> which router page and value name refused the change, for the details under "not applied" */
    val failInfo: Map<String, String> = emptyMap()
)

data class RouterState(
    val busy: Boolean = false,
    val loggedIn: Boolean = false,
    val info: RouterInfo? = null,
    val wifi: List<WifiConfig> = emptyList(),
    val devices: List<RouterDevice> = emptyList(),
    val wan: WanInfo? = null,
    val error: RouterException? = null,
    val message: String? = null,
    /** Bumped on every sign-out so the screen always redraws and re-reads the sign-in state. */
    val rev: Int = 0
)

private typealias Capability = com.elgamal.wifimanager.router.Capability

class MainViewModel(app: Application) : AndroidViewModel(app) {
    val wa = app as WifiApp
    val store = wa.store
    private val wifiScanner = WifiScanner(app)

    private val _link = MutableStateFlow(LinkSnapshot.EMPTY)
    val link: StateFlow<LinkSnapshot> = _link.asStateFlow()

    private val _aps = MutableStateFlow<List<AccessPoint>>(emptyList())
    val aps: StateFlow<List<AccessPoint>> = _aps.asStateFlow()

    private val _scan = MutableStateFlow<ScanProgress?>(null)
    val scan: StateFlow<ScanProgress?> = _scan.asStateFlow()

    private val _speed = MutableStateFlow<SpeedProgress?>(null)
    val speed: StateFlow<SpeedProgress?> = _speed.asStateFlow()
    private val _speedError = MutableStateFlow<String?>(null)
    val speedError: StateFlow<String?> = _speedError.asStateFlow()

    private val _diag = MutableStateFlow<DiagnosticReport?>(null)
    val diag: StateFlow<DiagnosticReport?> = _diag.asStateFlow()
    private val _diagBusy = MutableStateFlow(false)
    val diagBusy: StateFlow<Boolean> = _diagBusy.asStateFlow()

    private val _router = MutableStateFlow(RouterState())
    val router: StateFlow<RouterState> = _router.asStateFlow()

    private val _live = MutableStateFlow<List<Int>>(emptyList())
    /** Live signal (dBm) for the room survey. */
    val live: StateFlow<List<Int>> = _live.asStateFlow()

    private var linkJob: Job? = null

    init { startLinkUpdates() }

    fun startLinkUpdates() {
        linkJob?.cancel()
        linkJob = viewModelScope.launch {
            while (isActive) {
                val s = wa.network.snapshot()
                _link.value = s
                s.rssi?.let { r -> _live.value = (_live.value + r).takeLast(60) }
                delay(2000)
            }
        }
    }

    fun refreshAps() = viewModelScope.launch { _aps.value = wifiScanner.scan() }

    fun channelReport(band: Band): ChannelReport? {
        val l = _link.value
        val list = _aps.value
        if (list.isEmpty()) return null
        return ChannelAnalyzer.analyze(list, l.ssid, band, if (l.band == band) l.channel else null)
    }

    fun accessPointsOfMyNetwork(): List<List<AccessPoint>> = ChannelAnalyzer.estimateAccessPoints(_aps.value, _link.value.ssid)

    // ---------- devices ----------
    private var scanJob: Job? = null

    fun scanDevices() {
        if (scanJob?.isActive == true) return
        scanJob = viewModelScope.launch {
            val link = wa.network.snapshot()
            _scan.value = ScanProgress(0, 1, emptyList(), false, "start")
            val routerDevs = try {
                wa.routers.current()?.takeIf { it.loggedIn }?.devices() ?: emptyList()
            } catch (e: Exception) { emptyList() }
            val found = wa.scanner.scan(link, { p -> _scan.value = p.copy(found = merge(p.found, routerDevs)) })
            val merged = merge(found, routerDevs)
            remember(merged)
            _scan.value = ScanProgress(1, 1, merged, true, "done")
        }
    }

    /** Joins what the network scan found with the router's own list (which has MAC addresses and names). */
    private fun merge(found: List<Device>, routerDevs: List<RouterDevice>): List<Device> {
        val known = store.devices.value.associateBy { it.key }
        val byIp = found.associateBy { it.ip }.toMutableMap()
        routerDevs.filter { it.active && it.ip != null }.forEach { r ->
            val d = byIp[r.ip!!]
            byIp[r.ip] = (d ?: Device(ip = r.ip)).copy(
                mac = d?.mac ?: r.mac, routerName = r.name, vendor = d?.vendor ?: wa.oui.vendorFor(r.mac),
                connection = r.conn.name, blocked = r.blocked == true
            )
        }
        return byIp.values.map { d ->
            val k = known[d.key] ?: known["ip:${d.ip}"]
            d.copy(customName = k?.customName, isNew = k == null && known.isNotEmpty())
        }.sortedWith(compareBy({ !it.isGateway }, { !it.isSelf }, { com.elgamal.wifimanager.core.Ipv4.sortKey(it.ip) }))
    }

    private fun remember(list: List<Device>) {
        val now = System.currentTimeMillis()
        store.updateDevices { old ->
            val m = old.associateBy { it.key }.toMutableMap()
            list.filterNot { it.isSelf }.forEach { d ->
                val o = m[d.key] ?: m.remove("ip:${d.ip}")
                m[d.key] = (o ?: KnownDevice(key = d.key, firstSeen = now)).copy(
                    ip = d.ip, mac = d.mac ?: o?.mac, lastName = d.bestName ?: o?.lastName, vendor = d.vendor ?: o?.vendor, lastSeen = now
                )
            }
            m.values.toList()
        }
    }

    fun rename(key: String, name: String?, ip: String? = null, mac: String? = null) {
        val n = name?.trim()?.ifBlank { null }
        store.updateDevices { l0 ->
            // Named by MAC now: drop the old entry kept by IP, so that name can't land on another device that later gets this IP.
            val l = if (!key.startsWith("ip:") && ip != null) l0.filterNot { it.key == "ip:$ip" } else l0
            if (l.none { it.key == key }) l + KnownDevice(key = key, ip = ip, mac = mac, customName = n, firstSeen = System.currentTimeMillis())
            else l.map { if (it.key == key) it.copy(customName = n, ip = it.ip ?: ip, mac = it.mac ?: mac) else it }
        }
        _scan.value = _scan.value?.let { s -> s.copy(found = s.found.map { if (it.key == key) it.copy(customName = n) else it }) }
    }

    fun setTrusted(key: String, trusted: Boolean) = store.updateDevices { l -> l.map { if (it.key == key) it.copy(trusted = trusted) else it } }

    suspend fun pingDevice(ip: String) = Pinger.ping(ip, 5, 1000)

    // ---------- speed ----------
    private var speedJob: Job? = null

    fun runSpeedTest() {
        if (speedJob?.isActive == true) return
        _speedError.value = null
        speedJob = viewModelScope.launch {
            try {
                val link = wa.network.snapshot()
                val gw = link.gateway?.let { Pinger.ping(it, 4, 800).avgMs }
                val r = SpeedTester().run { _speed.value = it }
                store.addSpeedResult(SpeedResult(System.currentTimeMillis(), r.downMbps ?: 0.0, r.upMbps ?: 0.0, r.pingMs ?: 0.0, r.jitterMs ?: 0.0, gw, r.server, link.ssid))
            } catch (e: Exception) {
                _speedError.value = e.message ?: "error"
                _speed.value = null
            }
        }
    }

    fun cancelSpeedTest() { speedJob?.cancel(); _speed.value = null }

    // ---------- diagnostics ----------
    fun runDiagnostics() = viewModelScope.launch {
        _diagBusy.value = true
        val l = wa.network.snapshot()
        if (_aps.value.isEmpty()) _aps.value = wifiScanner.scan()
        val cong = l.band?.let { channelReport(it)?.congestion }
        _diag.value = Diagnostics.run(l, cong)
        _diagBusy.value = false
    }

    fun dataUsage(): DataUsageInfo? = store.settings.value.let { DataUsage.mobileUsage(getApplication(), it.dataCycleStartDay, it.dataBundleGb.takeIf { g -> g > 0 } ?: 0.0) }

    // ---------- router ----------
    /** Changes on sign-out, so work that was still running can't put the old session back on screen. */
    private var routerGen = 0

    fun routerRun(block: suspend (RouterState) -> RouterState) = viewModelScope.launch {
        val gen = routerGen
        _router.value = _router.value.copy(busy = true, error = null, message = null)
        val next = try {
            // never leave the screen waiting forever: after 3 minutes the step ends with a message
            kotlinx.coroutines.withTimeout(180_000) {
                try { block(_router.value).copy(busy = false) }
                catch (e: RouterException) {
                    // the router closed the session by itself: sign in again quietly and do it once more
                    if (e.reason == com.elgamal.wifimanager.router.FailReason.SESSION_EXPIRED && wa.routers.ensureLoggedIn() != null) block(_router.value).copy(busy = false)
                    else throw e
                }
            }
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            _router.value.copy(busy = false, message = "الراوتر ما ردّش في الوقت. جرّب تاني.")
        } catch (e: RouterException) {
            _router.value.copy(busy = false, error = e, loggedIn = wa.routers.current()?.loggedIn == true)
        } catch (e: IllegalArgumentException) {
            _router.value.copy(busy = false, message = e.message)
        } catch (e: Exception) {
            _router.value.copy(busy = false, error = RouterException(com.elgamal.wifimanager.router.FailReason.HTTP_ERROR, e.message))
        }
        _router.value = if (gen == routerGen) next else _router.value.copy(busy = false, message = next.message)
    }

    // ---------- who is using the internet right now ----------
    private val lastTraffic = HashMap<String, Pair<Long, Long>>() // mac -> (total bytes, time ms)
    private val _rates = MutableStateFlow<Map<String, Double>>(emptyMap())
    /** Bytes per second each device moved through the router since the last read (by MAC). */
    val deviceRates: StateFlow<Map<String, Double>> = _rates.asStateFlow()
    private val _hasCounters = MutableStateFlow<Boolean?>(null)
    /** null = not read yet, false = this router doesn't report per-device traffic. */
    val routerHasCounters: StateFlow<Boolean?> = _hasCounters.asStateFlow()

    private val _blocked = MutableStateFlow<Set<String>>(emptySet())
    /** MACs the router blocks right now (read from the router). */
    val blockedMacs: StateFlow<Set<String>> = _blocked.asStateFlow()

    /** The on/off switch next to a device: off blocks its internet on the router, on unblocks it. */
    private val _toggleMsg = MutableStateFlow<Pair<Boolean, String>?>(null)
    /** Result of the last internet on/off switch: (worked, Arabic text). */
    val toggleMsg: StateFlow<Pair<Boolean, String>?> = _toggleMsg.asStateFlow()

    /** Who was switched off or back on, and when, newest first (kept on the phone, last 50). */
    data class CutOff(val time: Long, val name: String, val on: Boolean, val ok: Boolean)
    private val cutPrefs get() = getApplication<Application>().getSharedPreferences("cutoff_log", android.content.Context.MODE_PRIVATE)
    private fun readCutLog(): List<CutOff> = runCatching {
        val a = org.json.JSONArray(cutPrefs.getString("log", "[]"))
        (0 until a.length()).map { i -> a.getJSONObject(i).let { CutOff(it.getLong("t"), it.getString("n"), it.getBoolean("on"), it.optBoolean("ok", true)) } }
    }.getOrDefault(emptyList())
    private val _cutLog = MutableStateFlow(readCutLog())
    val cutLog: StateFlow<List<CutOff>> = _cutLog.asStateFlow()
    private fun addCutLog(name: String, on: Boolean, ok: Boolean) {
        val l = (listOf(CutOff(System.currentTimeMillis(), name, on, ok)) + _cutLog.value).take(50)
        _cutLog.value = l
        val a = org.json.JSONArray(); l.forEach { a.put(org.json.JSONObject().put("t", it.time).put("n", it.name).put("on", it.on).put("ok", it.ok)) }
        cutPrefs.edit().putString("log", a.toString()).apply()
    }

    /** One Off/On at a time; let go when it ends however it ends, and on its own after 60 seconds. */
    private val oneSwitch = com.elgamal.wifimanager.core.OneAtATime(60_000)
    private var lastSwitchLabel = ""

    /**
     * Off/On for one device. The user sees right away that the tap landed, the switch can't fire twice at once,
     * and within 45 seconds a message says what happened, even when the router never answers.
     */
    fun setDeviceInternet(mac: String, name: String?, on: Boolean): Job {
        val label = name ?: mac
        val ticket = oneSwitch.tryStart()
        if (ticket == null) {
            val secs = oneSwitch.runningSeconds() ?: 0
            _toggleMsg.value = false to "لسه شغّال على «$lastSwitchLabel» (بقالي $secs ثانية). النتيجة هتظهر هنا خلال ثواني، وبعدها اضغط تاني."
            return viewModelScope.launch {}
        }
        lastSwitchLabel = label
        _toggleMsg.value = true to (if (on) "برجّع النت لـ $label... ثواني وأتأكد من الراوتر." else "بقفل النت عن $label... ثواني وأتأكد من الراوتر.")
        return try {
            setDeviceInternetRun(mac, label, name, on).also { it.invokeOnCompletion { oneSwitch.done(ticket) } }
        } catch (t: Throwable) { oneSwitch.done(ticket); throw t }
    }

    private fun setDeviceInternetRun(mac: String, label: String, name: String?, on: Boolean) = routerRun { st ->
        val finished = kotlinx.coroutines.withTimeoutOrNull(45_000) { setDeviceInternetSteps(mac, label, name, on); true }
        if (finished == null) {
            addCutLog(label, on, false)
            _toggleMsg.value = false to "الراوتر ما ردّش خلال 45 ثانية، فمش متأكد إن الأمر اتنفّذ. جرّب تاني، ولو اتكرر افتح شاشة الراوتر ← «سجل المحاولات» ← «انسخ التقرير» وابعتهولي."
        }
        st
    }

    private suspend fun setDeviceInternetSteps(mac: String, label: String, name: String?, on: Boolean) {
        try {
            var a = wa.routers.ensureLoggedIn() ?: throw com.elgamal.wifimanager.router.RouterException(com.elgamal.wifimanager.router.FailReason.SESSION_EXPIRED)
            val m = com.elgamal.wifimanager.core.Mac.normalize(mac) ?: mac
            var now: Set<String>? = null
            var worked = false
            // Up to two rounds: if the router turns the command down, or the device still isn't on its list afterwards,
            // sign in again from scratch and send it once more before telling the user anything.
            for (round in 0..1) {
                try {
                    a.setBlocked(m, name, !on)
                } catch (e: com.elgamal.wifimanager.router.RouterException) {
                    val again = round == 0 && (e.reason == com.elgamal.wifimanager.router.FailReason.SESSION_EXPIRED || e.detail?.endsWith("refused") == true)
                    if (!again) throw e
                    a = wa.routers.freshSession() ?: throw e
                    continue
                }
                // Read the router's list back a few times: some routers apply the filter a few seconds later.
                for (wait in longArrayOf(800, 2000, 4000)) {
                    delay(wait)
                    val read = runCatching { a.blockedMacs() }.getOrNull()
                        ?: runCatching { wa.routers.ensureLoggedIn()?.blockedMacs() }.getOrNull()
                    if (read != null) {
                        now = read
                        if ((m in read) == !on) { worked = true; break }
                    }
                }
                if (worked || now == null || round == 1) break
                a = wa.routers.freshSession() ?: break
            }
            _blocked.value = now ?: (if (on) _blocked.value - m else _blocked.value + m)
            addCutLog(label, on, worked || now == null)
            _toggleMsg.value = (worked || now == null) to when {
                now == null -> if (on) "بعت للراوتر يرجّع النت لـ $label، بس مقدرتش أقرا قايمة الراوتر عشان أتأكد. شوف الجهاز نفسه."
                               else "بعت للراوتر يقطع النت عن $label، بس مقدرتش أقرا قايمة الراوتر عشان أتأكد. شوف الجهاز نفسه."
                !worked -> "الراوتر قبل الأمر بس الجهاز لسه مش ظاهر في قايمة المحظورين. جرّب تاني بعد دقيقة."
                on -> "اتأكدت: رجعت النت لـ $label."
                else -> "اتأكدت: فصلت النت عن $label. ممكن يفضل ظاهر متوصّل بالواي فاي، بس من غير نت. ترجّعه من نفس المفتاح."
            }
        } catch (e: com.elgamal.wifimanager.router.RouterException) {
            addCutLog(label, on, false)
            _toggleMsg.value = false to (when (e.reason) {
                com.elgamal.wifimanager.router.FailReason.SESSION_EXPIRED -> "الجلسة مع الراوتر خلصت. ادخل للراوتر تاني وجرّب."
                com.elgamal.wifimanager.router.FailReason.NOT_SUPPORTED -> "راوترك مش بيسمح للتطبيق يقطع النت عن جهاز معيّن."
                else -> if (e.detail?.endsWith("refused") == true)
                    "الراوتر رفض الأمر حتى بعد ما جرّبت تاني ومن صفحة تانية. لو صفحة الراوتر مفتوحة في كروم أو على جهاز تاني اقفلها، استنى دقيقة وجرّب."
                else "الراوتر ما نفّذش الأمر، وردّه كان: ${(e.detail ?: e.reason.name).take(200)}. صوّر الرسالة دي وابعتهالي، وتقدر تقفله دلوقتي من صفحة الراوتر من صفحة الجهاز."
            })
            throw e
        }
    }

    /** Reads the router's device list again and works out how fast each device is using data. */
    fun pollRouterDevices() = viewModelScope.launch {
        var a = wa.routers.current() ?: return@launch
        if (!a.loggedIn) a = wa.routers.ensureLoggedIn() ?: return@launch
        val devs = try { a.devices() } catch (e: Exception) {
            if (e is RouterException && e.reason == com.elgamal.wifimanager.router.FailReason.SESSION_EXPIRED) {
                a = wa.routers.ensureLoggedIn() ?: return@launch
                try { a.devices() } catch (e2: Exception) { return@launch }
            } else return@launch
        }
        runCatching { com.elgamal.wifimanager.data.UsageToday.record(getApplication<Application>(), devs) }
        val now = System.currentTimeMillis()
        val rates = HashMap<String, Double>()
        var any = false
        for (d in devs) {
            val total = (d.rxBytes ?: 0L) + (d.txBytes ?: 0L)
            if (d.rxBytes == null && d.txBytes == null) continue
            any = true
            val mac = com.elgamal.wifimanager.core.Mac.normalize(d.mac) ?: continue
            val prev = lastTraffic[mac]
            if (prev != null && now > prev.second && total >= prev.first) rates[mac] = (total - prev.first) * 1000.0 / (now - prev.second)
            lastTraffic[mac] = total to now
        }
        _hasCounters.value = any
        if (Capability.BLOCK in a.capabilities) runCatching { a.blockedMacs() }.getOrNull()?.let { _blocked.value = it }
        if (rates.isNotEmpty() || _rates.value.isEmpty()) _rates.value = rates
        if (devs.isNotEmpty()) _router.value = _router.value.copy(devices = withNames(devs))
    }

    private val netNames = java.util.concurrent.ConcurrentHashMap<String, String>() // ip -> name ("" = none)

    /** Devices the router gives no name for: ask the network (the router's own name lookup) once per address. */
    private suspend fun withNames(devs: List<com.elgamal.wifimanager.router.RouterDevice>): List<com.elgamal.wifimanager.router.RouterDevice> {
        val missing = devs.mapNotNull { d -> d.ip?.takeIf { d.name == null && !netNames.containsKey(it) } }.distinct().take(20)
        if (missing.isNotEmpty()) kotlinx.coroutines.coroutineScope {
            missing.map { ip ->
                async(kotlinx.coroutines.Dispatchers.IO) {
                    val n = kotlinx.coroutines.withTimeoutOrNull(2500) {
                        runCatching { java.net.InetAddress.getByName(ip).canonicalHostName }.getOrNull()
                    }
                    netNames[ip] = n?.takeIf { it != ip && !it.first().isDigit() }
                        ?.substringBefore('.')?.takeIf { it.isNotBlank() && !it.equals("localhost", true) } ?: ""
                }
            }.forEach { it.await() }
        }
        return devs.map { d -> if (d.name == null) d.ip?.let { netNames[it] }?.takeIf { it.isNotEmpty() }?.let { d.copy(name = it) } ?: d else d }
    }

    fun setRouterMessage(m: String?) { _router.value = _router.value.copy(message = m, error = null) }

    fun refreshRouter() = routerRun { s ->
        val a = wa.routers.current() ?: return@routerRun s
        if (!a.loggedIn) return@routerRun s.copy(loggedIn = false)
        val info = try { a.info() } catch (e: RouterException) { if (e.reason == com.elgamal.wifimanager.router.FailReason.SESSION_EXPIRED) throw e; null }
        val wifi = try { a.wifi() } catch (e: RouterException) { if (e.reason == com.elgamal.wifimanager.router.FailReason.SESSION_EXPIRED) throw e; emptyList() }
        val devs = try { a.devices() } catch (e: RouterException) { if (e.reason == com.elgamal.wifimanager.router.FailReason.SESSION_EXPIRED) throw e; emptyList() }
        val wan = try { a.wan() } catch (e: RouterException) { if (e.reason == com.elgamal.wifimanager.router.FailReason.SESSION_EXPIRED) throw e; null }
        s.copy(loggedIn = true, info = info, wifi = wifi, devices = withNames(devs), wan = wan)
    }

    /**
     * «خروج»: the screen goes back to the sign-in form right away, on a fresh connection. The router is told in the
     * background, so a slow router can't leave the screen stuck.
     */
    fun signOut() {
        val a = wa.routers.current()
        wa.routers.markSignedOut()
        wa.routers.reset()
        routerLoggedOut()
        if (a != null) viewModelScope.launch { runCatching { kotlinx.coroutines.withTimeoutOrNull(8000) { a.logout() } } }
    }

    /**
     * Sign in again by itself with the saved password (the way the router page does it), e.g. when the app opens
     * after the router closed the session. Runs in the view model so leaving the screen doesn't cut it off.
     */
    fun quietSignIn(onDone: (Boolean) -> Unit) = viewModelScope.launch {
        val ok = runCatching { wa.routers.signInWithSaved() != null }.getOrDefault(false)
        if (ok) refreshRouter()
        runCatching { onDone(ok) }
    }

    private var keepAliveJob: kotlinx.coroutines.Job? = null

    /**
     * Stays signed in to the router for as long as the app is open, until the user taps «تسجيل خروج»: a light read every
     * 30 seconds keeps the session open, and if the router closed it anyway, the app signs in again by itself.
     */
    fun startRouterKeepAlive() {
        if (keepAliveJob?.isActive == true) return
        keepAliveJob = viewModelScope.launch {
            while (true) {
                delay(30_000)
                if (wa.routers.signedOut || wa.routers.active() == null) continue
                if (com.elgamal.wifimanager.net.LanNet.surelyNoWifi(getApplication<Application>())) continue
                if (!_router.value.loggedIn) {
                    // signed in before and never signed out: come back in by itself
                    if (runCatching { wa.routers.ensureLoggedIn() }.getOrNull() != null && !wa.routers.signedOut) refreshRouter()
                    continue
                }
                val ok = runCatching { wa.routers.keepAlive() }.getOrDefault(true)
                if (!ok && !wa.routers.signedOut) _router.value = _router.value.copy(loggedIn = false)
            }
        }
    }

    fun routerLoggedOut() { routerGen++; _router.value = RouterState(rev = _router.value.rev + 1); _tune.value = TuneState(backupTime = tuneBackup().first) }

    // ---------- every router setting («كل إعدادات الراوتر») ----------
    data class AllSettingsState(
        val busy: Boolean = false,
        val loaded: Boolean = false,
        val pages: List<com.elgamal.wifimanager.router.SettingsPage> = emptyList(),
        val tune: List<com.elgamal.wifimanager.router.TuneItem> = emptyList(),
        val error: String? = null,
        /** true = the router now holds the new value (read back), false = it didn't change */
        val msg: Pair<Boolean, String>? = null,
        val writing: String? = null
    )
    private val _all = MutableStateFlow(AllSettingsState())
    val allSettings: StateFlow<AllSettingsState> = _all.asStateFlow()

    /** Reads every page of the router. Only reads: nothing on the router changes here. */
    fun loadAllSettings() = viewModelScope.launch {
        if (_all.value.busy) return@launch
        _all.value = _all.value.copy(busy = true, error = null, msg = null)
        try {
            var a = wa.routers.ensureLoggedIn() ?: throw RouterException(com.elgamal.wifimanager.router.FailReason.SESSION_EXPIRED)
            val pages = try { a.allSettings() } catch (e: RouterException) {
                if (e.reason != com.elgamal.wifimanager.router.FailReason.SESSION_EXPIRED) throw e
                a = wa.routers.freshSession() ?: throw e
                a.allSettings()
            }
            val tune = runCatching { tuneItems(a) }.getOrDefault(emptyList())
            _all.value = AllSettingsState(loaded = true, pages = pages, tune = tune)
        } catch (e: RouterException) {
            _all.value = _all.value.copy(busy = false, error = when (e.reason) {
                com.elgamal.wifimanager.router.FailReason.SESSION_EXPIRED -> "الجلسة مع الراوتر خلصت ومقدرتش أدخل تاني لوحدي. ادخل للراوتر من شاشة الراوتر وارجع هنا."
                com.elgamal.wifimanager.router.FailReason.NOT_SUPPORTED -> "الراوتر ده مش بيدّي التطبيق صفحاته كلها."
                else -> "مقدرتش أقرا صفحات الراوتر: ${(e.detail ?: e.reason.name).take(80)}"
            })
        } catch (e: Exception) {
            _all.value = _all.value.copy(busy = false, error = "مقدرتش أقرا صفحات الراوتر: ${(e.message ?: "").take(80)}")
        }
    }

    /**
     * One value the user picked on «كل إعدادات الراوتر». The old value is saved first (for «رجّع زي ما كان»), then the
     * page is read back from the router: the app only says it's done when the router really holds the new value.
     */
    fun writeSetting(page: com.elgamal.wifimanager.router.SettingsPage, obj: String, instId: String?, name: String, old: String, value: String, title: String) = viewModelScope.launch {
        if (_all.value.writing != null) return@launch
        _all.value = _all.value.copy(writing = "$obj/$instId/$name", msg = null)
        val field = com.elgamal.wifimanager.router.TuneField(page.view, page.tag, obj, instId, name, old)
        fun holds(p: com.elgamal.wifimanager.router.SettingsPage?) = p?.objects?.get(obj)?.firstOrNull { instId == null || it["_InstID"] == instId }?.get(name) == value
        var ok = false
        var why: String? = null
        var fresh: com.elgamal.wifimanager.router.SettingsPage? = null
        try {
            val backup = tuneBackup().second
            if (backup.none { it.sameSpot(field) }) saveTuneBackup(backup + field)
            var a = wa.routers.ensureLoggedIn() ?: throw RouterException(com.elgamal.wifimanager.router.FailReason.SESSION_EXPIRED)
            for (round in 0..1) {
                try { a.writeFields(listOf(field to value)) } catch (e: RouterException) {
                    if (round == 0 && (e.reason == com.elgamal.wifimanager.router.FailReason.SESSION_EXPIRED || e.detail?.endsWith("refused") == true)) {
                        a = wa.routers.freshSession() ?: throw e; continue
                    }
                    why = e.detail ?: e.reason.name
                }
                for (wait in longArrayOf(1200, 2500)) {
                    delay(wait)
                    fresh = runCatching { a.readSettingsPage(page.view, page.tag) }.getOrNull() ?: fresh
                    if (holds(fresh)) { ok = true; break }
                }
                if (ok || round == 1) break
                a = wa.routers.freshSession() ?: break
            }
        } catch (e: RouterException) {
            why = e.detail ?: e.reason.name
        } catch (e: Exception) { why = e.message }
        _all.value = _all.value.copy(
            writing = null,
            pages = fresh?.let { f -> _all.value.pages.map { if (it.view == f.view && it.tag == f.tag) f else it } } ?: _all.value.pages,
            msg = ok to if (ok) "اتنفّذ واتأكدت من الراوتر: $title بقت $value."
                else "الراوتر ما غيّرش $title، لسه زي ما كانت." + (why?.let { " ردّه: ${it.take(60)}" } ?: "")
        )
    }

    fun clearAllSettingsMsg() { _all.value = _all.value.copy(msg = null) }

    // ---------- best settings ----------
    private val _tune = MutableStateFlow(TuneState())
    val tune: StateFlow<TuneState> = _tune.asStateFlow()
    private val tunePrefs get() = getApplication<Application>().getSharedPreferences("tune_backup", android.content.Context.MODE_PRIVATE)

    /** Old values saved before the first change, so «رجّع زي ما كان» can put them back. Never holds a password. */
    private fun tuneBackup(): Pair<Long?, List<com.elgamal.wifimanager.router.TuneField>> {
        val time = tunePrefs.getLong("time", 0L).takeIf { it > 0 }
        val arr = try { org.json.JSONArray(tunePrefs.getString("fields", "[]")) } catch (e: Exception) { org.json.JSONArray() }
        val list = (0 until arr.length()).map { i -> arr.getJSONObject(i).let { o ->
            com.elgamal.wifimanager.router.TuneField(o.getString("view"), o.getString("tag"), o.getString("obj"), o.optString("inst").ifEmpty { null }, o.getString("name"), o.getString("value"))
        } }
        return time to list
    }

    private fun saveTuneBackup(fields: List<com.elgamal.wifimanager.router.TuneField>) {
        val arr = org.json.JSONArray()
        fields.forEach { f -> arr.put(org.json.JSONObject().put("view", f.view).put("tag", f.tag).put("obj", f.obj).put("inst", f.instId ?: "").put("name", f.name).put("value", f.value)) }
        tunePrefs.edit().putLong("time", if (fields.isEmpty()) 0L else System.currentTimeMillis()).putString("fields", arr.toString()).apply()
    }

    private suspend fun tuneRun(block: suspend () -> TuneState) {
        _tune.value = _tune.value.copy(busy = true, error = null, restored = null)
        _tune.value = try {
            try { block().copy(busy = false, backupTime = tuneBackup().first) }
            catch (e: RouterException) {
                if (e.reason == com.elgamal.wifimanager.router.FailReason.SESSION_EXPIRED && wa.routers.ensureLoggedIn() != null) block().copy(busy = false, backupTime = tuneBackup().first)
                else throw e
            }
        } catch (e: RouterException) {
            _tune.value.copy(busy = false, error = e)
        } catch (e: Exception) {
            _tune.value.copy(busy = false, error = RouterException(com.elgamal.wifimanager.router.FailReason.HTTP_ERROR, e.message))
        }
    }

    private suspend fun tuneItems(a: com.elgamal.wifimanager.router.RouterAdapter): List<com.elgamal.wifimanager.router.TuneItem> {
        val pages = a.tunePages()
        if (_aps.value.isEmpty()) _aps.value = wifiScanner.scan()
        val info = _router.value.info ?: try { a.info() } catch (e: RouterException) { if (e.reason == com.elgamal.wifimanager.router.FailReason.SESSION_EXPIRED) throw e; null }
        val wan = _router.value.wan ?: try { a.wan() } catch (e: RouterException) { if (e.reason == com.elgamal.wifimanager.router.FailReason.SESSION_EXPIRED) throw e; null }
        val adminWeak = wa.routers.active()?.let { wa.routers.savedPassword(it) }?.let { pw ->
            pw.equals("admin", true) || pw.equals("user", true) || com.elgamal.wifimanager.net.PasswordCheck.check(pw).strength.let {
                it == com.elgamal.wifimanager.net.PasswordCheck.Strength.VERY_WEAK || it == com.elgamal.wifimanager.net.PasswordCheck.Strength.WEAK }
        }
        return com.elgamal.wifimanager.router.RouterTuner.suggest(pages, info?.model, info?.firmware, wan?.dns, _aps.value, _link.value.ssid, adminWeak)
    }

    fun tuneScan() = viewModelScope.launch {
        tuneRun {
            val a = wa.routers.ensureLoggedIn() ?: throw com.elgamal.wifimanager.router.RouterException(com.elgamal.wifimanager.router.FailReason.SESSION_EXPIRED)
            _aps.value = wifiScanner.scan()
            runCatching { a.discoverPages() }.onFailure { if (it is com.elgamal.wifimanager.router.RouterException && it.reason == com.elgamal.wifimanager.router.FailReason.SESSION_EXPIRED) throw it }
            TuneState(items = tuneItems(a), scanned = true)
        }
    }

    /** Under "not applied": the page and value name, what the router still holds, and its answer if it refused. */
    private fun failLine(after: List<com.elgamal.wifimanager.router.TunePage>, changes: List<Pair<com.elgamal.wifimanager.router.TuneField, String>>, err: String?): String {
        val now = com.elgamal.wifimanager.router.RouterTuner.fields(after)
        return changes.joinToString(", ") { (f, _) ->
            val held = now.firstOrNull { it.sameSpot(f) }?.value
            "${f.tag} ${f.name}" + (held?.let { " = $it" } ?: "")
        } + (err?.let { " · ${it.take(60)}" } ?: "")
    }

    fun tuneApply(ids: Set<String>) = viewModelScope.launch {
        tuneRun {
            val a = wa.routers.ensureLoggedIn() ?: throw com.elgamal.wifimanager.router.RouterException(com.elgamal.wifimanager.router.FailReason.SESSION_EXPIRED)
            val chosen = _tune.value.items.filter { it.id in ids && it.status == com.elgamal.wifimanager.router.TuneStatus.CHANGE && it.field != null && it.suggested != null }
            if (chosen.isEmpty()) return@tuneRun _tune.value
            // keep the very first old value of each setting, so restoring goes back to before any change
            val old = tuneBackup().second
            saveTuneBackup(old + chosen.mapNotNull { it.field }.filter { f -> old.none { it.sameSpot(f) } })
            val results = HashMap<String, Boolean>()
            val errs = HashMap<String, String>()
            for (it in chosen) {
                try { a.writeFields(listOf(it.field!! to it.suggested!!)) } catch (e: RouterException) {
                    if (e.reason == com.elgamal.wifimanager.router.FailReason.SESSION_EXPIRED) throw e
                    results[it.id] = false
                    errs[it.id] = e.detail ?: e.reason.name
                }
            }
            delay(1500)
            val after = a.tunePages()
            chosen.forEach { c -> if (results[c.id] != false) results[c.id] = com.elgamal.wifimanager.router.RouterTuner.confirmed(after, c.field!!, c.suggested!!) }
            val info = chosen.filter { results[it.id] == false }.associate { it.id to failLine(after, listOf(it.field!! to it.suggested!!), errs[it.id]) }
            TuneState(items = tuneItems(a), results = results, scanned = true, failInfo = info)
        }
    }

    /** A value the user picked for one setting (or a few that go together, like two DNS servers). Old values are saved first. */
    fun tuneSet(item: com.elgamal.wifimanager.router.TuneItem, changes: List<Pair<com.elgamal.wifimanager.router.TuneField, String>>) = viewModelScope.launch {
        tuneRun {
            val a = wa.routers.ensureLoggedIn() ?: throw com.elgamal.wifimanager.router.RouterException(com.elgamal.wifimanager.router.FailReason.SESSION_EXPIRED)
            val old = tuneBackup().second
            saveTuneBackup(old + changes.map { it.first }.filter { f -> old.none { it.sameSpot(f) } })
            var ok = true
            var err: String? = null
            try { a.writeFields(changes) } catch (e: RouterException) {
                if (e.reason == com.elgamal.wifimanager.router.FailReason.SESSION_EXPIRED) throw e
                ok = false
                err = e.detail ?: e.reason.name
            }
            delay(1500)
            val after = a.tunePages()
            if (ok) ok = changes.all { (f, v) -> com.elgamal.wifimanager.router.RouterTuner.confirmed(after, f, v) }
            TuneState(items = tuneItems(a), results = mapOf(item.id to ok), scanned = true,
                failInfo = if (ok) emptyMap() else mapOf(item.id to failLine(after, changes, err)))
        }
    }

    fun tuneRestore() = viewModelScope.launch {
        tuneRun {
            val a = wa.routers.ensureLoggedIn() ?: throw com.elgamal.wifimanager.router.RouterException(com.elgamal.wifimanager.router.FailReason.SESSION_EXPIRED)
            val (_, fields) = tuneBackup()
            fields.forEach { f -> try { a.writeFields(listOf(f to f.value)) } catch (e: RouterException) { if (e.reason == com.elgamal.wifimanager.router.FailReason.SESSION_EXPIRED) throw e } }
            delay(1500)
            val after = a.tunePages()
            val ok = fields.all { com.elgamal.wifimanager.router.RouterTuner.confirmed(after, it, it.value) }
            if (ok) saveTuneBackup(emptyList())
            TuneState(items = tuneItems(a), restored = ok, scanned = true)
        }
    }

    init { _tune.value = TuneState(backupTime = tuneBackup().first); startRouterKeepAlive() }
}
