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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.elgamal.wifimanager.core.Direction
import com.elgamal.wifimanager.core.SignalSource
import com.elgamal.wifimanager.core.Strength
import com.elgamal.wifimanager.core.WalkAnalysis
import com.elgamal.wifimanager.core.WalkCell
import com.elgamal.wifimanager.core.WalkSample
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

private fun strengthColor(s: Strength) = when (s) { Strength.STRONG -> Good; Strength.MEDIUM -> Warn; Strength.WEAK -> Danger }

private const val AR_DIGITS = "٠١٢٣٤٥٦٧٨٩"
private fun arNum(n: Int) = n.toString().map { c -> if (c in '0'..'9') AR_DIGITS[c - '0'] else c }.joinToString("")

/** Nicknames the user gives the router / access points, by source key. */
private class WalkNames(ctx: Context) {
    private val p = ctx.getSharedPreferences("walk_names", Context.MODE_PRIVATE)
    fun get(key: String): String? = p.getString(key, null)?.ifBlank { null }
    fun set(key: String, name: String) { p.edit().putString(key, name.trim()).apply() }
}

@Composable
private fun sourceLabel(src: SignalSource?, names: WalkNames, version: Int): String {
    if (src == null) return t("مش معروف", "unknown")
    val base = if (src.isRouter) t("الراوتر", "Router") else t("أكسس بوينت ${arNum(src.index)}", "Access point ${src.index}")
    val custom = if (version >= 0) names.get(src.key) else null
    return custom?.let { "$it ($base)" } ?: base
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
    val cells = remember(samples.size) { WalkAnalysis.cells(samples) }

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

        WalkMap(cells, samples.map { it.x to it.y }, sources, if (st.running) Triple(st.x, st.y, st.heading) else null)
        Legend()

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

        if (sources.isNotEmpty()) {
            SectionTitle(t("مصادر الإشارة", "Signal sources"))
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                sources.forEach { s -> AssistChip(onClick = { renaming = s }, label = { Text(sourceLabel(s, names, namesVersion) + " ✎") }) }
            }
            Text(t("اضغط على أي واحد عشان تسمّيه (مثلاً: أكسس الصالة).", "Tap one to rename it (for example: living room AP)."),
                Modifier.padding(horizontal = 16.dp, vertical = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Verdict(samples, sources, names, namesVersion, st.scans)
        Row(Modifier.padding(16.dp)) {
            PrimaryButton(t("امسح تاني", "Scan again"), Modifier.weight(1f)) { start() }
        }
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
                Box(Modifier.size(12.dp).background(strengthColor(s)))
                Spacer(Modifier.width(4.dp))
                Text(l, style = MaterialTheme.typography.bodySmall)
            }
        }
        Text(t("المربع ≈ متر · ↑ قدّام", "Square ≈ 1 m · ↑ ahead"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun WalkMap(cells: List<WalkCell>, path: List<Pair<Double, Double>>, sources: List<SignalSource>, me: Triple<Double, Double, Double>?) {
    val m = WalkAnalysis.CELL_M
    var minX = -2.0; var maxX = 2.0; var minY = -2.0; var maxY = 2.0
    cells.forEach { c -> minX = min(minX, c.cx * m); maxX = max(maxX, (c.cx + 1) * m); minY = min(minY, c.cy * m); maxY = max(maxY, (c.cy + 1) * m) }
    me?.let { minX = min(minX, it.first - 1); maxX = max(maxX, it.first + 1); minY = min(minY, it.second - 1); maxY = max(maxY, it.second + 1) }
    val w = maxX - minX
    val h = maxY - minY
    val aspect = (w / h).toFloat().coerceIn(0.6f, 1.8f)
    val outline = MaterialTheme.colorScheme.outline
    val primary = MaterialTheme.colorScheme.primary
    val onSurface = MaterialTheme.colorScheme.onSurface
    val routerLabel = t("ر", "R")
    AppCard {
        Canvas(Modifier.fillMaxWidth().aspectRatio(aspect)) {
            val scale = min(size.width / w, size.height / h).toFloat()
            val ox = (size.width - w.toFloat() * scale) / 2
            val oy = (size.height - h.toFloat() * scale) / 2
            fun px(x: Double) = ox + ((x - minX) * scale).toFloat()
            fun py(y: Double) = oy + ((maxY - y) * scale).toFloat() // ahead = up
            val cell = (m * scale).toFloat()
            cells.forEach { c ->
                drawRect(strengthColor(c.strength).copy(alpha = 0.75f), Offset(px(c.cx * m) + 1, py((c.cy + 1) * m) + 1), Size(cell - 2, cell - 2))
            }
            if (path.size > 1) {
                val p = Path()
                path.forEachIndexed { i, (x, y) -> if (i == 0) p.moveTo(px(x), py(y)) else p.lineTo(px(x), py(y)) }
                drawPath(p, outline.copy(alpha = 0.8f), style = Stroke(width = 3f))
            }
            val paint = android.graphics.Paint().apply {
                color = Color.White.toArgb(); textSize = 13.sp.toPx(); textAlign = android.graphics.Paint.Align.CENTER; isFakeBoldText = true
            }
            sources.forEach { s ->
                val c = Offset(px(s.x), py(s.y))
                drawCircle(if (s.isRouter) Color(0xFF6C4DF6) else Color(0xFF1E88E5), 12.dp.toPx(), c)
                drawCircle(Color.White, 12.dp.toPx(), c, style = Stroke(2f))
                drawContext.canvas.nativeCanvas.drawText(if (s.isRouter) routerLabel else arNum(s.index), c.x, c.y + 5.sp.toPx(), paint)
            }
            me?.let { (x, y, hd) ->
                val c = Offset(px(x), py(y))
                drawCircle(primary, 8.dp.toPx(), c)
                drawCircle(Color.White, 8.dp.toPx(), c, style = Stroke(3f))
                drawLine(onSurface, c, Offset(c.x + (sin(hd) * 22.dp.toPx()).toFloat(), c.y - (cos(hd) * 22.dp.toPx()).toFloat()), strokeWidth = 4f)
            }
        }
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
