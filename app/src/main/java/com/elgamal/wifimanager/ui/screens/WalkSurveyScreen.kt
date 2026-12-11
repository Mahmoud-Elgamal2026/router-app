@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.elgamal.wifimanager.ui.screens

import android.Manifest
import android.content.Context
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.elgamal.wifimanager.core.Direction
import com.elgamal.wifimanager.core.FloorPlan
import com.elgamal.wifimanager.core.FloorPlanner
import com.elgamal.wifimanager.core.SignalSource
import com.elgamal.wifimanager.core.SourceIp
import com.elgamal.wifimanager.core.ScanComparer
import com.elgamal.wifimanager.core.CompareVerdict
import com.elgamal.wifimanager.core.WalkVerdict
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.elgamal.wifimanager.core.Strength
import com.elgamal.wifimanager.core.WalkAnalysis
import com.elgamal.wifimanager.core.WalkSample
import com.elgamal.wifimanager.core.WalkRoom
import com.elgamal.wifimanager.core.WalkSpot
import com.elgamal.wifimanager.net.WalkTracker
import com.elgamal.wifimanager.ui.AppCard
import com.elgamal.wifimanager.ui.MainViewModel
import com.elgamal.wifimanager.ui.PrimaryButton
import com.elgamal.wifimanager.ui.SectionTitle
import com.elgamal.wifimanager.ui.SubScreen
import com.elgamal.wifimanager.ui.t
import com.elgamal.wifimanager.ui.theme.Danger
import com.elgamal.wifimanager.ui.theme.Good
import com.elgamal.wifimanager.ui.theme.Warn
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.roundToInt

private fun strengthColor(s: Strength) = when (s) { Strength.STRONG -> Good; Strength.MEDIUM -> Warn; Strength.WEAK -> Danger }

private const val AR_DIGITS = "٠١٢٣٤٥٦٧٨٩"
private fun arNum(n: Int) = n.toString().map { c -> if (c in '0'..'9') AR_DIGITS[c - '0'] else c }.joinToString("")

/** Nicknames the user gives the router / access points, by source key. */
private class WalkNames(ctx: Context) {
    private val p = ctx.getSharedPreferences("walk_names", Context.MODE_PRIVATE)
    fun get(key: String): String? = p.getString(key, null)?.ifBlank { null }
    fun set(key: String, name: String) { p.edit().putString(key, name.trim()).apply() }
    /** LAN address of each source, and the name the user gave that device in the device list */
    var ips: Map<String, String> = emptyMap()
    var deviceNames: Map<String, String> = emptyMap()
}

/** Saved walks with their date, newest last, so a new walk can be compared with the one before. */
private class WalkHistory(ctx: Context) {
    private val file = java.io.File(ctx.filesDir, "walk_scans.json")
    data class Scan(val time: Long, val samples: List<WalkSample>)

    fun list(): List<Scan> = try {
        val arr = org.json.JSONArray(file.readText())
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            val ss = o.getJSONArray("s")
            Scan(o.getLong("time"), (0 until ss.length()).map { j ->
                val a = ss.getJSONArray(j)
                val h = a.optJSONObject(5)
                WalkSample(a.getDouble(0), a.getDouble(1), a.getLong(2), if (a.isNull(3)) null else a.getInt(3), if (a.isNull(4)) null else a.getString(4),
                    h?.keys()?.asSequence()?.associateWith { k -> h.getInt(k) } ?: emptyMap())
            })
        }
    } catch (e: Exception) { emptyList() }

    fun save(samples: List<WalkSample>) {
        if (samples.isEmpty()) return
        val start = samples.first().time
        val all = list().filter { it.samples.firstOrNull()?.time != start } + Scan(System.currentTimeMillis(), samples)
        val arr = org.json.JSONArray()
        all.takeLast(6).forEach { sc ->
            val ss = org.json.JSONArray()
            sc.samples.forEach { w ->
                ss.put(org.json.JSONArray().put(w.x).put(w.y).put(w.time).put(w.rssi ?: org.json.JSONObject.NULL).put(w.sourceKey ?: org.json.JSONObject.NULL)
                    .put(org.json.JSONObject(w.heard as Map<*, *>)))
            }
            arr.put(org.json.JSONObject().put("time", sc.time).put("s", ss))
        }
        file.writeText(arr.toString())
    }
}

private data class MapMove(val fromX: Double, val fromY: Double, val toX: Double, val toY: Double, val isRouter: Boolean, val newAp: Boolean = false, val key: String? = null)

@Composable
private fun sourceLabel(src: SignalSource?, names: WalkNames, version: Int): String {
    if (src == null) return t("مش معروف", "unknown")
    val base = if (src.isRouter) t("الراوتر", "Router") else t("أكسس بوينت ${arNum(src.index)}", "Access point ${src.index}")
    val custom = (if (version >= 0) names.get(src.key) else null) ?: names.deviceNames[src.key]
    val ip = names.ips[src.key]
    val named = custom?.let { "$it ($base)" } ?: base
    return if (ip != null) "$named · $ip" else named
}

@Composable
private fun dirText(d: Direction): String = when (d) {
    Direction.FRONT -> t("قدّام", "ahead")
    Direction.BACK -> t("ورا", "behind")
    Direction.RIGHT -> t("على اليمين", "to the right")
    Direction.LEFT -> t("على الشمال", "to the left")
    Direction.FRONT_RIGHT -> t("قدّام على اليمين", "ahead to the right")
    Direction.FRONT_LEFT -> t("قدّام على الشمال", "ahead to the left")
    Direction.BACK_RIGHT -> t("ورا على اليمين", "behind to the right")
    Direction.BACK_LEFT -> t("ورا على الشمال", "behind to the left")
    Direction.HERE -> t("جنب الراوتر", "next to the router")
}

@Composable
private fun spotText(s: WalkSpot): String =
    if (s.direction == Direction.HERE) t("جنب مكان الراوتر", "next to the router")
    else t("حوالي ${arNum(s.meters)} متر ${dirText(s.direction)} من الراوتر", "about ${s.meters} m ${dirText(s.direction)} of the router")

@Composable
fun WalkSurveyScreen(vm: MainViewModel, back: () -> Unit) {
    val ctx = LocalContext.current
    val tracker = remember { WalkTracker(ctx.applicationContext) }
    val names = remember { WalkNames(ctx) }
    var namesVersion by remember { mutableIntStateOf(0) }
    var renaming by remember { mutableStateOf<SignalSource?>(null) }
    val st by tracker.state.collectAsState()
    val view = LocalView.current

    DisposableEffect(Unit) { onDispose { tracker.stop(); view.keepScreenOn = false } }
    DisposableEffect(st.running) { view.keepScreenOn = st.running; onDispose { } }

    val stepPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { tracker.start() }
    val start: () -> Unit = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !tracker.hasStepPermission()) stepPerm.launch(Manifest.permission.ACTIVITY_RECOGNITION)
        else tracker.start()
    }

    val samples = st.samples
    val sources = remember(samples.size) { WalkAnalysis.sources(samples) }
    val plan = remember(samples.size) { FloorPlanner.plan(samples) }
    val history = remember { WalkHistory(ctx.applicationContext) }
    var saved by remember { mutableStateOf<List<WalkHistory.Scan>>(emptyList()) }
    var showOld by remember { mutableStateOf(false) }
    var comparing by remember { mutableStateOf(false) }
    LaunchedEffect(st.running, samples.size) {
        saved = withContext(Dispatchers.IO) {
            if (!st.running && samples.size >= 10) history.save(samples)
            history.list()
        }
    }
    val previous = saved.lastOrNull { it.samples.firstOrNull()?.time != samples.firstOrNull()?.time }

    // which LAN address each router / access point has, from every device list the app knows
    val routerState by vm.router.collectAsState()
    val known by vm.store.devices.collectAsState()
    val scanState by vm.scan.collectAsState()
    val link by vm.link.collectAsState()
    val candidates = remember(routerState.devices, known, scanState) {
        (routerState.devices.mapNotNull { d -> d.ip?.let { it to d.mac } } +
            known.mapNotNull { k -> if (k.ip != null && k.mac != null) k.ip to k.mac else null } +
            (scanState?.found ?: emptyList()).mapNotNull { d -> d.mac?.let { d.ip to it } }).distinct()
    }
    val ipBySource = remember(sources, candidates, link.gateway) {
        sources.mapNotNull { s -> (if (s.isRouter) link.gateway else SourceIp.match(s.key, candidates.filter { it.first != link.gateway }))?.let { s.key to it } }.toMap()
    }
    names.ips = ipBySource
    names.deviceNames = remember(ipBySource, known) {
        ipBySource.mapNotNull { (k, ip) -> known.firstOrNull { it.ip == ip }?.customName?.let { k to it } }.toMap()
    }
    val verdict = remember(samples.size) { WalkAnalysis.verdict(samples) }
    val moves = remember(verdict) {
        if (verdict.tooShort) emptyList() else
            verdict.apAdvice.mapNotNull { a -> a.moveTo?.let { MapMove(a.source.x, a.source.y, it.x, it.y, false, key = a.source.key) } } +
                listOfNotNull(verdict.routerMove?.let { MapMove(0.0, 0.0, it.x, it.y, true) }, verdict.newApSpot?.let { MapMove(it.x, it.y, it.x, it.y, false, newAp = true) })
    }
    val roomNames = remember { RoomNames(ctx) }
    var roomVersion by remember { mutableIntStateOf(0) }
    var renamingRoom by remember { mutableStateOf<WalkRoom?>(null) }

    SubScreen(t("أحسن مكان للراوتر", "Best router spot"), back) {
        if (!st.running && samples.isEmpty()) {
            AppCard {
                Text(t("امسح الشقة بالمشي", "Scan your home by walking"), fontWeight = FontWeight.Bold, fontSize = 18.sp)
                Spacer(Modifier.height(6.dp))
                Text(t("١. اقف جنب الراوتر، والموبايل في إيدك قدامك.\n٢. اضغط «ابدأ المسح».\n٣. امشي براحة في كل أوضة وطرقة، وادخل الأركان البعيدة.\n٤. لما تخلص اضغط «خلّصت».",
                    "1. Stand next to the router with the phone in front of you.\n2. Tap Start scan.\n3. Walk slowly through every room and hallway, including the far corners.\n4. Tap Done when finished."))
                Spacer(Modifier.height(6.dp))
                Text(t("هرسم الخريطة لوحدي من خطواتك، وهقولك قوة الإشارة في كل مربع إنت فيه، وجاية من الراوتر ولا من أنهي أكسس بوينت. «قدّام» في النتيجة يعني الاتجاه اللي كنت باصص له وإنت بتبدأ.",
                    "I draw the map myself from your steps, and show the signal in each square you stand in and whether it comes from the router or which access point. \"Ahead\" in the result means the way you faced when you started."),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(10.dp))
                PrimaryButton(t("ابدأ المسح", "Start scan"), Modifier.fillMaxWidth()) { start() }
            }
            return@SubScreen
        }

        if (st.running) LiveCard(st.rssi, sources.firstOrNull { it.key == st.sourceKey }, names, namesVersion, st.steps, st.notOnWifi)

        val old = previous?.takeIf { showOld && !st.running }
        if (!st.running && previous != null && comparing) Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(!showOld, { showOld = false }, { Text(t("المسح ده", "This scan")) })
            FilterChip(showOld, { showOld = true }, { Text(t("المسح اللي قبله", "Previous scan")) })
        }
        if (old != null) {
            val oldPlan = remember(old.time) { FloorPlanner.plan(old.samples) }
            val oldSources = remember(old.time) { WalkAnalysis.sources(old.samples) }
            WalkMap(oldPlan, old.samples, oldSources, null, names, namesVersion, roomNames, -1, null, emptyList())
        } else WalkMap(plan, samples, sources, if (st.running) Triple(st.x, st.y, st.heading) else null,
            names, namesVersion, roomNames, roomVersion, if (st.running) null else { r -> renamingRoom = r }, if (st.running) emptyList() else moves)
        Legend()
        if (!st.running && samples.isNotEmpty()) MovePlan(verdict, moves, plan, sources, names, namesVersion, roomNames, roomVersion)

        if (st.running) {
            if (!st.stepSensor) Text(t("الموبايل ما فيهوش عدّاد خطوات أو الإذن مقفول، فبعدّ الخطوات من الحركة. امشي بخطوات واضحة.", "No step counter or permission, so steps come from motion. Walk with clear steps."),
                Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall, color = Warn)
            if (st.noCompass) Text(t("الموبايل ما فيهوش حساس اتجاه، فالخريطة هتبقى خط مستقيم.", "No orientation sensor, so the map is a straight line."),
                Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall, color = Warn)
            Row(Modifier.padding(16.dp)) {
                PrimaryButton(t("خلّصت", "Done"), Modifier.weight(1f)) { tracker.stop() }
            }
            return@SubScreen
        }

        if (plan.rooms.isNotEmpty()) {
            SectionTitle(t("الأوض", "Rooms"))
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                plan.rooms.forEach { r ->
                    AssistChip(onClick = { renamingRoom = r }, label = { Text(roomName(r, roomNames, roomVersion) + " · " + strengthWord(r.strength) + " ✎") },
                        leadingIcon = { Box(Modifier.size(10.dp).background(strengthColor(r.strength), CircleShape)) })
                }
            }
            Text(t("اضغط على أي أوضة في الرسمة أو هنا عشان تسمّيها (مثلاً: الصالة، أوضة النوم).", "Tap a room on the drawing or here to name it (for example: living room, bedroom)."),
                Modifier.padding(horizontal = 16.dp, vertical = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (sources.isNotEmpty()) {
            SectionTitle(t("مصادر الإشارة", "Signal sources"))
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                sources.forEach { s -> AssistChip(onClick = { renaming = s }, label = { Text(sourceLabel(s, names, namesVersion) + " ✎") }) }
            }
            Text(t("اضغط على أي واحد عشان تسمّيه (مثلاً: أكسس الصالة).", "Tap one to rename it (for example: living room AP)."),
                Modifier.padding(horizontal = 16.dp, vertical = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (previous != null) {
            SectionTitle(t("قبل وبعد", "Before and after"))
            if (!comparing) AppCard {
                val d = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT).format(java.util.Date(previous.time))
                Text(t("عندي مسح قبل كده يوم $d. لو حرّكت حاجة، قارن عشان تعرف الإشارة اتحسنت ولا لأ.", "There's an earlier scan from $d. If you moved something, compare to see whether the signal improved."))
                Spacer(Modifier.height(8.dp))
                PrimaryButton(t("قارن بالمسح اللي قبله", "Compare with the previous scan"), Modifier.fillMaxWidth()) { comparing = true }
            } else Compare(previous, samples, sources, names, namesVersion, roomNames, roomVersion)
        }
        Verdict(samples, sources, names, namesVersion, st.scans)
        Row(Modifier.padding(16.dp)) {
            PrimaryButton(t("امسح تاني", "Scan again"), Modifier.weight(1f)) { roomNames.clear(); roomVersion++; comparing = false; showOld = false; start() }
        }
    }

    renamingRoom?.let { r ->
        var text by remember(r.index) { mutableStateOf(roomNames.get(r.index) ?: "") }
        AlertDialog(onDismissRequest = { renamingRoom = null },
            title = { Text(t("سمّي ${roomName(r, roomNames, roomVersion)}", "Name ${roomName(r, roomNames, roomVersion)}")) },
            text = { OutlinedTextField(text, { text = it }, singleLine = true, label = { Text(t("مثلاً: الصالة", "e.g. Living room")) }) },
            confirmButton = { Button(onClick = { roomNames.set(r.index, text); roomVersion++; renamingRoom = null }) { Text(t("حفظ", "Save")) } },
            dismissButton = { TextButton(onClick = { renamingRoom = null }) { Text(t("إلغاء", "Cancel")) } })
    }

    renaming?.let { s ->
        var text by remember(s.key) { mutableStateOf(names.get(s.key) ?: "") }
        AlertDialog(onDismissRequest = { renaming = null },
            title = { Text(t("سمّيه", "Rename")) },
            text = { OutlinedTextField(text, { text = it }, singleLine = true, label = { Text(sourceLabel(s, names, namesVersion)) }) },
            confirmButton = { Button(onClick = { names.set(s.key, text); namesVersion++; renaming = null }) { Text(t("حفظ", "Save")) } },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text(t("إلغاء", "Cancel")) } })
    }
}

@Composable
private fun LiveCard(rssi: Int?, src: SignalSource?, names: WalkNames, version: Int, steps: Int, notOnWifi: Boolean) {
    AppCard {
        if (notOnWifi || rssi == null) {
            Text(t("مش واصل بالواي فاي هنا", "Not on Wi-Fi here"), color = Danger, fontWeight = FontWeight.Bold, fontSize = 22.sp)
        } else {
            val s = WalkAnalysis.strength(rssi)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(18.dp).background(strengthColor(s), CircleShape))
                Spacer(Modifier.width(10.dp))
                Text(when (s) { Strength.STRONG -> t("قوية", "Strong"); Strength.MEDIUM -> t("متوسطة", "Medium"); Strength.WEAK -> t("ضعيفة", "Weak") },
                    color = strengthColor(s), fontWeight = FontWeight.Bold, fontSize = 26.sp)
                Spacer(Modifier.width(10.dp))
                Text("$rssi dBm", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(t("جاية من: ", "From: ") + sourceLabel(src, names, version), fontWeight = FontWeight.Medium)
        }
        Text(t("الخطوات: ${arNum(steps)}", "Steps: $steps"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Legend() {
    Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        listOf(Strength.STRONG to t("قوية", "Strong"), Strength.MEDIUM to t("متوسطة", "Medium"), Strength.WEAK to t("ضعيفة", "Weak")).forEach { (s, l) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(12.dp).background(strengthColor(s), RoundedCornerShape(3.dp)))
                Spacer(Modifier.width(4.dp))
                Text(l, style = MaterialTheme.typography.bodySmall)
            }
        }
        Text(t("↑ الاتجاه اللي بدأت باصص له", "↑ the way you faced at start"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Nicknames for the rooms of the last scan, by room number. */
private class RoomNames(ctx: Context) {
    private val p = ctx.getSharedPreferences("walk_rooms", Context.MODE_PRIVATE)
    fun get(index: Int): String? = p.getString(index.toString(), null)?.ifBlank { null }
    fun set(index: Int, name: String) { p.edit().putString(index.toString(), name.trim()).apply() }
    fun clear() { p.edit().clear().apply() }
}

@Composable
private fun roomName(r: WalkRoom, names: RoomNames, version: Int): String =
    (if (version >= 0) names.get(r.index) else null) ?: t("أوضة ${arNum(r.index)}", "Room ${r.index}")

@Composable
private fun strengthWord(s: Strength) = when (s) { Strength.STRONG -> t("قوية", "strong"); Strength.MEDIUM -> t("متوسطة", "medium"); Strength.WEAK -> t("ضعيفة", "weak") }

/** Map transform: meters ↔ canvas pixels, ahead = up. */
private class MapFrame(val minX: Double, val maxY: Double, val scale: Float, val ox: Float, val oy: Float) {
    fun px(x: Double) = ox + ((x - minX) * scale).toFloat()
    fun py(y: Double) = oy + ((maxY - y) * scale).toFloat()
    fun mx(px: Float) = minX + (px - ox) / scale
    fun my(py: Float) = maxY - (py - oy) / scale
}

@Composable
private fun WalkMap(
    plan: FloorPlan, samples: List<WalkSample>, sources: List<SignalSource>, me: Triple<Double, Double, Double>?,
    names: WalkNames, namesVersion: Int, roomNames: RoomNames, roomVersion: Int, onRoomTap: ((WalkRoom) -> Unit)?,
    moves: List<MapMove>
) {
    var minX = -2.0; var maxX = 2.0; var minY = -2.0; var maxY = 2.0
    plan.rooms.forEach { r -> minX = min(minX, r.minX - 0.5); maxX = max(maxX, r.maxX + 0.5); minY = min(minY, r.minY - 0.5); maxY = max(maxY, r.maxY + 0.5) }
    samples.forEach { s -> minX = min(minX, s.x - 1); maxX = max(maxX, s.x + 1); minY = min(minY, s.y - 1); maxY = max(maxY, s.y + 1) }
    moves.forEach { mv -> minX = min(minX, mv.toX - 1.5); maxX = max(maxX, mv.toX + 1.5); minY = min(minY, mv.toY - 1.5); maxY = max(maxY, mv.toY + 1.5) }
    me?.let { minX = min(minX, it.first - 1.5); maxX = max(maxX, it.first + 1.5); minY = min(minY, it.second - 1.5); maxY = max(maxY, it.second + 1.5) }
    val w = maxX - minX
    val h = maxY - minY
    val aspect = (w / h).toFloat().coerceIn(0.6f, 1.8f)
    val wall = MaterialTheme.colorScheme.onSurface
    val surface = MaterialTheme.colorScheme.surface
    val meColor = Color(0xFF1E88E5)
    val labels = plan.rooms.associate { it.index to (roomName(it, roomNames, roomVersion) to strengthWord(it.strength)) }
    val srcLabels = sources.associate { it.key to (if (it.isRouter) t("الراوتر", "Router") else (if (namesVersion >= 0) names.get(it.key) else null) ?: names.deviceNames[it.key] ?: t("أكسس ${arNum(it.index)}", "AP ${it.index}")) }
    val newApLabel = t("أكسس جديد هنا", "New AP here")
    val youLabel = t("إنت", "You")
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    fun frame(sz: IntSize): MapFrame {
        val scale = min(sz.width / w, sz.height / h).toFloat()
        return MapFrame(minX, maxY, scale, (sz.width - w.toFloat() * scale) / 2, (sz.height - h.toFloat() * scale) / 2)
    }
    AppCard {
        Canvas(
            Modifier.fillMaxWidth().aspectRatio(aspect).onSizeChanged { canvasSize = it }
                .then(if (onRoomTap != null) Modifier.pointerInput(plan) {
                    detectTapGestures { o ->
                        val f = frame(canvasSize)
                        val x = f.mx(o.x); val y = f.my(o.y)
                        plan.rooms.filter { it.contains(x, y) }.minByOrNull { (it.maxX - it.minX) * (it.maxY - it.minY) }?.let(onRoomTap)
                    }
                } else Modifier)
        ) {
            val f = frame(IntSize(size.width.toInt(), size.height.toInt()))
            val m = f.scale
            // corridors: the walked path, wide and coloured by the signal at each point
            samples.zipWithNext { a, b ->
                val r = b.rssi ?: a.rssi ?: -92
                drawLine(strengthColor(WalkAnalysis.strength(r)).copy(alpha = 0.35f), Offset(f.px(a.x), f.py(a.y)), Offset(f.px(b.x), f.py(b.y)),
                    strokeWidth = max(0.9f * m, 10f), cap = StrokeCap.Round)
            }
            // rooms
            val corner = CornerRadius(0.5f * m, 0.5f * m)
            plan.rooms.forEach { r ->
                val tl = Offset(f.px(r.minX), f.py(r.maxY))
                val sz = Size(((r.maxX - r.minX) * m).toFloat(), ((r.maxY - r.minY) * m).toFloat())
                drawRoundRect(strengthColor(r.strength).copy(alpha = 0.45f), tl, sz, corner)
                drawRoundRect(wall.copy(alpha = 0.75f), tl, sz, corner, style = Stroke(width = 3.dp.toPx()))
            }
            // thin line of the exact path on top
            if (samples.size > 1) {
                val p = Path()
                samples.forEachIndexed { i, s -> if (i == 0) p.moveTo(f.px(s.x), f.py(s.y)) else p.lineTo(f.px(s.x), f.py(s.y)) }
                drawPath(p, wall.copy(alpha = 0.25f), style = Stroke(width = 1.5.dp.toPx()))
            }
            val nc = drawContext.canvas.nativeCanvas
            val title = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = wall.toArgb(); textSize = 14.sp.toPx(); textAlign = android.graphics.Paint.Align.CENTER; isFakeBoldText = true
            }
            val sub = android.graphics.Paint(title).apply { isFakeBoldText = false; textSize = 12.sp.toPx() }
            plan.rooms.forEach { r ->
                val (name, word) = labels[r.index] ?: return@forEach
                val cx = f.px(r.cx); val cy = f.py(r.cy)
                nc.drawText(name, cx, cy - 2.sp.toPx(), title)
                nc.drawText(word, cx, cy + 13.sp.toPx(), sub)
            }
            // router and access points where they are
            val iconText = android.graphics.Paint(title).apply { color = Color.White.toArgb(); textSize = 12.sp.toPx() }
            val tag = android.graphics.Paint(sub).apply { isFakeBoldText = true; textSize = 11.sp.toPx() }
            sources.forEach { s ->
                val c = Offset(f.px(s.x), f.py(s.y))
                val r = 13.dp.toPx()
                drawCircle(surface, r + 3.dp.toPx(), c)
                drawCircle(if (s.isRouter) Color(0xFF6C4DF6) else Color(0xFF00897B), r, c)
                nc.drawText(if (s.isRouter) "📶" else arNum(s.index), c.x, c.y + 4.sp.toPx(), iconText)
                val label = srcLabels[s.key] ?: ""
                val tw = tag.measureText(label)
                drawRoundRect(surface.copy(alpha = 0.9f), Offset(c.x - tw / 2 - 4.dp.toPx(), c.y + r + 2.dp.toPx()), Size(tw + 8.dp.toPx(), 15.sp.toPx()), CornerRadius(4.dp.toPx()))
                nc.drawText(label, c.x, c.y + r + 2.dp.toPx() + 11.sp.toPx(), tag)
            }
            // suggested moves: dashed arrow from where it is to where it should go
            moves.forEach { mv ->
                val col = if (mv.isRouter) Color(0xFF6C4DF6) else Color(0xFF00897B)
                val to = Offset(f.px(mv.toX), f.py(mv.toY))
                val ring = 12.dp.toPx()
                drawCircle(col, ring, to, style = Stroke(width = 3.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))))
                if (mv.newAp) {
                    nc.drawText(newApLabel, to.x, to.y - ring - 4.dp.toPx(), android.graphics.Paint(tag).apply { color = col.toArgb() })
                    return@forEach
                }
                val from = Offset(f.px(mv.fromX), f.py(mv.fromY))
                val dx = to.x - from.x; val dy = to.y - from.y
                val len = kotlin.math.hypot(dx, dy)
                if (len < ring * 2) return@forEach
                val ux = dx / len; val uy = dy / len
                val start = Offset(from.x + ux * 18.dp.toPx(), from.y + uy * 18.dp.toPx())
                val end = Offset(to.x - ux * ring, to.y - uy * ring)
                drawLine(col, start, end, strokeWidth = 3.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 10f)), cap = StrokeCap.Round)
                val head = 10.dp.toPx()
                val p = Path().apply {
                    moveTo(end.x, end.y)
                    lineTo(end.x - ux * head - uy * head * 0.6f, end.y - uy * head + ux * head * 0.6f)
                    lineTo(end.x - ux * head + uy * head * 0.6f, end.y - uy * head - ux * head * 0.6f)
                    close()
                }
                drawPath(p, col)
            }
            // you
            me?.let { (x, y, hd) ->
                val c = Offset(f.px(x), f.py(y))
                drawCircle(meColor.copy(alpha = 0.2f), 18.dp.toPx(), c)
                drawLine(meColor, c, Offset(c.x + (sin(hd) * 24.dp.toPx()).toFloat(), c.y - (cos(hd) * 24.dp.toPx()).toFloat()), strokeWidth = 4.dp.toPx(), cap = StrokeCap.Round)
                drawCircle(meColor, 9.dp.toPx(), c)
                drawCircle(Color.White, 9.dp.toPx(), c, style = Stroke(3f))
                nc.drawText(youLabel, c.x, c.y - 14.dp.toPx(), android.graphics.Paint(tag).apply { color = meColor.toArgb() })
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(t("الرسمة تقريبية: الأوض متقدّرة من مشيك، الأماكن اللي لفّيت فيها أو وقفت فيها بتبقى أوضة، والمشي بينها طرقة. اللون = قوة الإشارة اللي قستها هناك.",
            "The drawing is approximate: rooms are worked out from your walk. Where you turned around or stopped becomes a room, the walk between them a corridor. Colour = the signal measured there."),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (me != null) Text(t("النقطة الزرقا «إنت» هي مكانك دلوقتي، والخط اللي طالع منها هو الاتجاه اللي إنت باصص له.", "The blue «You» dot is where you are now; its line points the way you face."),
            style = MaterialTheme.typography.bodySmall, color = meColor)
    }
}

@Composable
private fun MovePlan(v: WalkVerdict, moves: List<MapMove>, plan: FloorPlan, sources: List<SignalSource>, names: WalkNames, nv: Int, roomNames: RoomNames, rv: Int) {
    if (v.tooShort) return
    SectionTitle(t("تحرّك إيه وفين", "What to move where"))
    AppCard {
        if (moves.isEmpty()) {
            Text(t("مش محتاج تحرّك حاجة: الأماكن اللي مشيت فيها واخدة إشارة كويسة.", "Nothing needs moving: the places you walked get good signal."), color = Good, fontWeight = FontWeight.Medium)
            return@AppCard
        }
        moves.forEach { mv ->
            val src = if (mv.isRouter) sources.firstOrNull { it.isRouter } else sources.firstOrNull { it.key == mv.key }
            val room = FloorPlanner.roomAt(plan, mv.toX, mv.toY)
            val roomText = room?.let { roomName(it, roomNames, rv) }
            val meters = kotlin.math.hypot(mv.toX - mv.fromX, mv.toY - mv.fromY).roundToInt().coerceAtLeast(1)
            val line = when {
                mv.newAp -> t("لو هتجيب أكسس بوينت جديد، حطه في ${roomText ?: "المكان المعلّم"} (الدايرة المتقطعة على الرسمة).", "If you add an access point, put it in ${roomText ?: "the marked spot"} (the dashed circle on the drawing).")
                else -> t("حرّك ${sourceLabel(src, names, nv)} حوالي ${arNum(meters)} متر ناحية ${roomText ?: "السهم"}.", "Move ${sourceLabel(src, names, nv)} about $meters m toward ${roomText ?: "the arrow"}.")
            }
            Text("• $line", fontWeight = FontWeight.Medium, modifier = Modifier.padding(vertical = 3.dp))
        }
        Spacer(Modifier.height(4.dp))
        Text(t("المسافات تقريبية. الأسهم المتقطعة على الرسمة بتوريك من فين لفين. بعد ما تحرّك، اقف جنب الراوتر وبص نفس الاتجاه وامسح تاني، وهقارن لك قبل وبعد.",
            "Distances are approximate. The dashed arrows on the drawing show from where to where. After moving, stand by the router facing the same way and scan again; I'll compare before and after."),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (sources.any { !it.isRouter && names.ips[it.key] == null }) Text(t("فيه أكسس بوينت ما عرفتش الـ IP بتاعه. افتح «الأجهزة» واعمل بحث، أو ادخل على الراوتر، وبعدين ارجع هنا.",
            "I couldn't find the IP of an access point. Open Devices and scan, or sign in to the router, then come back."), style = MaterialTheme.typography.bodySmall, color = Warn)
    }
}

@Composable
private fun Compare(prev: WalkHistory.Scan, samples: List<WalkSample>, sources: List<SignalSource>, names: WalkNames, nv: Int, roomNames: RoomNames, rv: Int) {
    val c = remember(prev.time, samples.size) { ScanComparer.compare(prev.samples, samples, sources.map { it.key }) }
    AppCard {
        val (headline, color) = when (c.verdict) {
            CompareVerdict.BETTER -> t("الإشارة اتحسنت 👍", "The signal improved 👍") to Good
            CompareVerdict.WORSE -> t("الإشارة بقت أوحش", "The signal got worse") to Danger
            CompareVerdict.SAME -> t("مفيش فرق حقيقي", "No real change") to Warn
        }
        Text(headline, fontWeight = FontWeight.Bold, fontSize = 20.sp, color = color)
        Spacer(Modifier.height(6.dp))
        Text(t("الأماكن القوية: ${arNum(c.oldStrongPct)}٪ ← ${arNum(c.newStrongPct)}٪", "Strong areas: ${c.oldStrongPct}% → ${c.newStrongPct}%"))
        Text(t("الأماكن الضعيفة: ${arNum(c.oldWeakPct)}٪ ← ${arNum(c.newWeakPct)}٪", "Weak areas: ${c.oldWeakPct}% → ${c.newWeakPct}%"))
        Text(t("متوسط الإشارة: ${c.oldAvg} ← ${c.newAvg} dBm", "Average signal: ${c.oldAvg} → ${c.newAvg} dBm"))
        if (c.rooms.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text(t("كل أوضة", "Each room"), fontWeight = FontWeight.Bold)
            c.rooms.forEach { r ->
                val before = r.old?.let { strengthWord(it) } ?: t("ما مشيتش فيها المرة اللي فاتت", "not walked last time")
                val up = r.oldRssi != null && r.room.rssi - r.oldRssi >= 3
                val down = r.oldRssi != null && r.oldRssi - r.room.rssi >= 3
                Text("• ${roomName(r.room, roomNames, rv)}: $before ← ${strengthWord(r.room.strength)}", color = if (up) Good else if (down) Danger else Color.Unspecified)
            }
        }
        val src = c.sources.filter { it.oldRssi != null || it.newRssi != null }
        if (src.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text(t("كل جهاز", "Each device"), fontWeight = FontWeight.Bold)
            src.forEach { sc ->
                val s = sources.firstOrNull { it.key == sc.key }
                Text("• ${sourceLabel(s, names, nv)}: ${sc.oldRssi?.toString() ?: "—"} ← ${sc.newRssi?.toString() ?: "—"} dBm")
            }
        }
        Spacer(Modifier.height(6.dp))
        when (c.verdict) {
            CompareVerdict.WORSE -> Text(t("رجّع الجهاز مكانه القديم، أو جرّب المكان المقترح التاني تحت «تحرّك إيه وفين».", "Move the device back, or try the other suggested spot under What to move where."), color = Danger)
            CompareVerdict.SAME -> Text(t("الفرق صغير ومش باين. جرّب تحرّكه أكتر ناحية السهم، أو وصّله بكابل شبكة.", "The difference is small. Try moving it further along the arrow, or connect it with a network cable."))
            CompareVerdict.BETTER -> Text(t("المكان الجديد أحسن، سيبه كده.", "The new spot is better; keep it."), color = Good)
        }
        Text(t("المقارنة تبقى أدق لما تمشي نفس المشوار في المرتين وتبدأ من جنب الراوتر باصص نفس الاتجاه.", "The comparison is more accurate when you walk the same route both times, starting next to the router facing the same way."),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Verdict(samples: List<WalkSample>, sources: List<SignalSource>, names: WalkNames, version: Int, scans: Int) {
    val v = remember(samples.size) { WalkAnalysis.verdict(samples) }
    SectionTitle(t("النتيجة", "Result"))
    AppCard {
        if (v.tooShort) {
            Text(t("المشي كان قصير ومش كفاية أحكم. امشي في كل الأوض والطرقات وبعدين اضغط «خلّصت».", "The walk was too short to judge. Walk through every room and hallway, then tap Done."), color = Warn)
        } else {
            Text(t("مشيت حوالي ${arNum(v.meters)} متر. الإشارة قوية في ${arNum(v.strongPct)}٪ من الأماكن، متوسطة في ${arNum(v.mediumPct)}٪، وضعيفة في ${arNum(v.weakPct)}٪.",
                "You walked about ${v.meters} m. Signal is strong in ${v.strongPct}% of places, medium in ${v.mediumPct}% and weak in ${v.weakPct}%."))
            if (v.weakZones.isEmpty()) {
                Spacer(Modifier.height(6.dp))
                Text(t("التغطية كويسة في كل حتة مشيت فيها، مش محتاج تحرّك حاجة.", "Coverage is fine everywhere you walked. Nothing needs moving."), color = Good, fontWeight = FontWeight.Medium)
            }
        }
    }
    if (v.tooShort) return

    if (v.weakZones.isNotEmpty()) AppCard {
        Text(t("الأماكن الضعيفة", "Weak areas"), fontWeight = FontWeight.Bold, color = Danger)
        v.weakZones.forEach { z -> Text("• " + spotText(z.center) + t(" (أضعف قراية ${z.worstRssi} dBm)", " (weakest ${z.worstRssi} dBm)")) }
    }

    v.routerMove?.let { s ->
        AppCard {
            Text(t("الراوتر", "Router"), fontWeight = FontWeight.Bold)
            Text(t("الراوتر في طرف المكان اللي مشيت فيه. لو تقدر، حرّكه لـ ${spotText(s)} عشان يبقى أقرب للنص. ده ممكن يحتاج سلك تليفون أطول.",
                "The router sits at one end of the area you walked. If you can, move it to ${spotText(s)} so it is nearer the middle. That may need a longer phone cable."))
        }
    }

    v.apAdvice.forEach { a ->
        val move = a.moveTo
        AppCard {
            Text(sourceLabel(a.source, names, version), fontWeight = FontWeight.Bold)
            when {
                a.backhaulWeak && a.routerSignalThere == null -> Text(t("ما سمعتش الراوتر جنبه، يعني غالبًا بعيد عنه أوي.", "I didn't hear the router next to it, so it is probably too far from it."))
                a.backhaulWeak -> Text(t("إشارة الراوتر عنده ${a.routerSignalThere} dBm، ودي ضعيفة، فهو بياخد نت ضعيف وبيوزّعه.", "Router signal there is ${a.routerSignalThere} dBm, which is weak, so it passes on a weak connection."))
                else -> Text(t("واصل للراوتر كويس (${a.routerSignalThere} dBm).", "Well connected to the router (${a.routerSignalThere} dBm)."))
            }
            when {
                move != null && a.backhaulWeak -> Text(t("قرّبه لـ ${spotText(move)}: هناك الراوتر لسه قوي، وهيفضل قريب من المكان الضعيف. أو سيبه مكانه ووصّله بالراوتر بكابل شبكة، ودي أحسن حاجة.",
                    "Move it to ${spotText(move)}, where the router is still strong and it stays close to the weak area. Or keep it where it is and connect it to the router with a network cable, which is best."), color = Warn)
                a.backhaulWeak -> Text(t("أحسن حل إنك توصّله بالراوتر بكابل شبكة.", "Best fix: connect it to the router with a network cable."), color = Warn)
                move != null -> Text(t("حرّكه لـ ${spotText(move)} عشان يغطي المكان الضعيف، وهيفضل واصل للراوتر كويس.", "Move it to ${spotText(move)} to cover the weak area while staying well connected."), color = Warn)
                else -> Text(t("مكانه كويس.", "Its spot is fine."), color = Good)
            }
        }
    }

    v.newApSpot?.let { s ->
        AppCard {
            Text(t("لو هتجيب أكسس بوينت", "If you add an access point"), fontWeight = FontWeight.Bold)
            Text(t("أحسن مكان ${spotText(s)}: إشارة الراوتر هناك لسه قوية، وهو أقرب نقطة كويسة للمكان الضعيف.",
                "Best spot: ${spotText(s)}. The router is still strong there and it is the closest good point to the weak area."))
        }
    }

    AppCard {
        Text(t("الخريطة تقريبية: بتتحسب من عدد خطواتك واتجاه الموبايل، فممكن تتلخبط شوية مع اللف أو لو الموبايل اتحرك في إيدك. الألوان قراية حقيقية في كل نقطة، لكن المسافات والاتجاهات تقريبية.",
            "The map is approximate: it comes from your step count and the phone's direction, so it can drift with turns or if the phone moves in your hand. The colours are real readings at each point, but distances and directions are estimates."),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (scans == 0) Text(t("أندرويد ما سمحش بمسح الشبكات أثناء المشي (بيسمح ٤ مرات كل دقيقتين، ومحتاج الموقع يبقى شغال)، فشفت بس الجهاز اللي الموبايل كان واصل بيه. امشي أبطأ أو أطول عشان أسمع كل الأجهزة.",
            "Android didn't allow a network scan during the walk (it allows 4 every 2 minutes and needs Location on), so I only saw the device the phone was connected to. Walk slower or longer so I can hear every device."),
            style = MaterialTheme.typography.bodySmall, color = Warn)
        else if (sources.size <= 1) Text(t("سمعت الراوتر بس. لو عندك أكسس بوينت وما ظهرش، يبقى اسم شبكته مختلف أو كان بعيد وقت المسح.", "I only heard the router. If you have an access point that didn't show up, its network name is different or it was far during the scans."),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
