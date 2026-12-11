@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.elgamal.wifimanager.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.elgamal.wifimanager.data.SpeedResult
import com.elgamal.wifimanager.net.SpeedPhase
import com.elgamal.wifimanager.ui.AppCard
import com.elgamal.wifimanager.ui.Bars
import com.elgamal.wifimanager.ui.ConfirmDialog
import com.elgamal.wifimanager.ui.MainViewModel
import com.elgamal.wifimanager.ui.PrimaryButton
import com.elgamal.wifimanager.ui.SecondaryButton
import com.elgamal.wifimanager.ui.SectionTitle
import com.elgamal.wifimanager.ui.SubScreen
import com.elgamal.wifimanager.ui.t
import com.elgamal.wifimanager.ui.theme.Danger
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.sp
import com.elgamal.wifimanager.core.SpeedGrade
import com.elgamal.wifimanager.core.SpeedVerdict
import com.elgamal.wifimanager.ui.Pill
import com.elgamal.wifimanager.ui.theme.Good
import com.elgamal.wifimanager.ui.theme.Warn
import kotlin.math.cos
import kotlin.math.sin
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

@Composable
fun SpeedScreen(vm: MainViewModel) {
    val p by vm.speed.collectAsState()
    val err by vm.speedError.collectAsState()
    val history by vm.store.speedHistory.collectAsState()
    val settings by vm.store.settings.collectAsState()
    var range by remember { mutableStateOf(7) }
    var clear by remember { mutableStateOf(false) }
    val running = p != null && p?.phase != SpeedPhase.DONE

    SubScreen(t("السرعة", "Speed"), null) {
        Column(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            val cur = p
            val value = when (cur?.phase) {
                SpeedPhase.DOWNLOAD, SpeedPhase.UPLOAD -> cur?.currentMbps ?: 0.0
                SpeedPhase.DONE -> cur?.downMbps ?: 0.0
                else -> 0.0
            }
            val label = when (cur?.phase) {
                SpeedPhase.PING -> t("بنقيس سرعة الاستجابة (البنج)...", "Measuring response time (ping)...")
                SpeedPhase.DOWNLOAD -> t("بنقيس التحميل...", "Measuring download...")
                SpeedPhase.UPLOAD -> t("بنقيس الرفع...", "Measuring upload...")
                SpeedPhase.DONE -> t("سرعة التحميل", "Download speed")
                null -> t("دوس «ابدأ القياس»", "Tap \"Start test\"")
            }
            SpeedNeedleGauge(value, label)
            if (running) {
                PhaseSteps(cur?.phase)
                LinearProgressIndicator(progress = { cur?.fraction ?: 0f }, modifier = Modifier.fillMaxWidth().padding(horizontal = 40.dp, vertical = 6.dp))
            }
            Spacer(Modifier.height(8.dp))
            if (running) SecondaryButton(t("وقف القياس", "Stop test")) { vm.cancelSpeedTest() }
            else PrimaryButton(if (cur?.phase == SpeedPhase.DONE) t("قيس تاني", "Test again") else t("ابدأ القياس", "Start test")) { vm.runSpeedTest() }
            if (!running && cur == null) Text(t("القياس بياخد حوالي ٢٠ ثانية وبيستهلك حوالي ٥٠–٣٠٠ ميجا من الباقة حسب سرعتك.",
                "The test takes about 20 seconds and uses roughly 50-300 MB depending on your speed."),
                Modifier.padding(horizontal = 24.dp, vertical = 6.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        err?.let { AppCard { Text(t("القياس ما كملش: $it", "The test didn't finish: $it"), color = Danger) } }
        p?.let { r ->
            r.downMbps?.let { v -> ResultCard(t("التحميل", "Download"), "%.1f".format(v), "Mbps", SpeedVerdict.download(v), downloadMeaning(SpeedVerdict.download(v), v)) }
            r.upMbps?.let { v -> ResultCard(t("الرفع", "Upload"), "%.1f".format(v), "Mbps", SpeedVerdict.upload(v), uploadMeaning(SpeedVerdict.upload(v))) }
            r.pingMs?.let { v -> ResultCard(t("البنج (سرعة الاستجابة)", "Ping (response time)"), "%.0f".format(v), "ms", SpeedVerdict.ping(v), pingMeaning(SpeedVerdict.ping(v))) }
            r.server?.let { Text(t("السيرفر: Cloudflare $it", "Server: Cloudflare $it"), Modifier.padding(horizontal = 20.dp), style = MaterialTheme.typography.bodySmall) }
        }

        SectionTitle(t("السرعة على مدار اليوم", "Speed by hour of day"))
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(1 to t("يوم", "Day"), 7 to t("أسبوع", "Week"), 30 to t("شهر", "Month")).forEach { (d, l) -> FilterChip(range == d, { range = d }, { Text(l) }) }
        }
        val since = System.currentTimeMillis() - range * 86_400_000L
        val recent = history.filter { it.time >= since }
        AppCard {
            if (recent.size < 3) {
                Text(t("محتاج كذا اختبار في أوقات مختلفة. شغّل «اختبار تلقائي» تحت والتطبيق هيقيس لوحده.", "Needs several tests at different times. Turn on automatic tests below and the app measures by itself."))
            } else {
                val byHour = (0 until 24).map { h -> recent.filter { hourOf(it.time) == h }.map { it.downMbps } }
                val avg = byHour.map { if (it.isEmpty()) 0.0 else it.average() }
                Bars(avg, (0 until 24).map { if (it % 3 == 0) it.toString() else "" }, Modifier.fillMaxWidth())
                val withData = avg.withIndex().filter { byHour[it.index].isNotEmpty() }
                val worst = withData.minByOrNull { it.value }
                val best = withData.maxByOrNull { it.value }
                if (worst != null && best != null && best.value > 0) {
                    Spacer(Modifier.height(6.dp))
                    val drop = ((1 - worst.value / best.value) * 100).toInt()
                    Text(
                        if (drop >= 30) t("النت بيضعف الساعة ${worst.index}:00 (حوالي ${"%.1f".format(worst.value)} Mbps) وأحسن وقت ${best.index}:00 (${"%.1f".format(best.value)} Mbps). الفرق $drop%.",
                            "The internet slows around ${worst.index}:00 (about ${"%.1f".format(worst.value)} Mbps); best around ${best.index}:00 (${"%.1f".format(best.value)} Mbps), a $drop% difference.")
                        else t("السرعة ثابتة تقريبًا طول اليوم.", "Speed is fairly steady all day."),
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }
        AppCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(t("اختبار تلقائي", "Automatic tests"), fontWeight = FontWeight.SemiBold)
                    Text(t("كل ${settings.speedTestEveryHours} ساعات، على الواي فاي بس", "Every ${settings.speedTestEveryHours} hours, on Wi-Fi only"), style = MaterialTheme.typography.bodySmall)
                }
                Switch(settings.scheduledSpeedTests, { on ->
                    vm.store.updateSettings { it.copy(scheduledSpeedTests = on) }
                    com.elgamal.wifimanager.work.Scheduler.apply(vm.wa, vm.store.settings.value)
                })
            }
        }

        SectionTitle(t("السجل", "History"))
        if (history.isEmpty()) AppCard { Text(t("لسه مفيش اختبارات.", "No tests yet.")) }
        history.takeLast(50).reversed().forEach { HistoryRow(it) }
        if (history.isNotEmpty()) TextButton(onClick = { clear = true }, modifier = Modifier.padding(horizontal = 12.dp)) { Text(t("امسح السجل", "Clear history"), color = Danger) }
        Spacer(Modifier.height(20.dp))
    }
    if (clear) ConfirmDialog(t("مسح السجل", "Clear history"), t("هتتمسح كل نتايج اختبارات السرعة.", "All speed results will be deleted."), t("امسح", "Delete"), danger = true,
        onConfirm = { vm.store.clearSpeedHistory() }, onDismiss = { clear = false })
}

private fun hourOf(time: Long): Int = Calendar.getInstance().apply { timeInMillis = time }.get(Calendar.HOUR_OF_DAY)

@Composable
private fun HistoryRow(r: SpeedResult) {
    val f = remember { SimpleDateFormat("d/M HH:mm", Locale.getDefault()) }
    AppCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("↓ ${"%.1f".format(r.downMbps)}  ↑ ${"%.1f".format(r.upMbps)} Mbps", fontWeight = FontWeight.SemiBold)
                Text("${f.format(Date(r.time))} · ${r.ssid ?: ""}${if (r.scheduled) " · " + t("تلقائي", "auto") else ""}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text("${"%.0f".format(r.pingMs)} ms")
            Spacer(Modifier.width(4.dp))
        }
    }
}

@Composable
private fun gradeText(g: SpeedGrade) = when (g) {
    SpeedGrade.EXCELLENT -> t("ممتاز", "Excellent")
    SpeedGrade.GOOD -> t("كويس", "Good")
    SpeedGrade.WEAK -> t("ضعيف", "Weak")
}

private fun gradeColor(g: SpeedGrade): Color = when (g) {
    SpeedGrade.EXCELLENT -> Good
    SpeedGrade.GOOD -> Warn
    SpeedGrade.WEAK -> Danger
}

@Composable
private fun downloadMeaning(g: SpeedGrade, mbps: Double) = when (g) {
    SpeedGrade.EXCELLENT -> t("يكفي فيديو 4K على أكتر من جهاز في نفس الوقت.", "Enough for 4K video on several devices at once.")
    SpeedGrade.GOOD -> t("يكفي فيديو 4K على جهاز واحد، أو HD على كذا جهاز.", "Enough for 4K on one device, or HD on several.")
    SpeedGrade.WEAK -> if (mbps >= 5) t("يكفي فيديو HD على جهاز واحد، بس هيقطّع لو كذا حد بيتفرج.", "Enough for HD on one device; it stutters if several people watch.")
        else t("يكفي تصفح وواتساب، والفيديو ممكن يقطّع.", "Enough for browsing and chat; video may stutter.")
}

@Composable
private fun uploadMeaning(g: SpeedGrade) = when (g) {
    SpeedGrade.EXCELLENT -> t("رفع الفيديوهات والبث المباشر سريع.", "Uploading videos and live streaming are fast.")
    SpeedGrade.GOOD -> t("مكالمات الفيديو ورفع الصور تمام، والفيديوهات الكبيرة بتاخد شوية.", "Video calls and photos are fine; big videos take a while.")
    SpeedGrade.WEAK -> t("رفع الفيديوهات هياخد وقت، ومكالمات الفيديو ممكن تتقطع.", "Uploading videos is slow and video calls may break up.")
}

@Composable
private fun pingMeaning(g: SpeedGrade) = when (g) {
    SpeedGrade.EXCELLENT -> t("الاستجابة سريعة، مناسب للألعاب أونلاين والمكالمات.", "Quick response; good for online games and calls.")
    SpeedGrade.GOOD -> t("كويس للمكالمات، والألعاب السريعة ممكن تحس فيها بتأخير بسيط.", "Fine for calls; fast games may feel a little delay.")
    SpeedGrade.WEAK -> t("هتحس بتأخير في الألعاب والمكالمات.", "You'll notice delay in games and calls.")
}

@Composable
private fun ResultCard(title: String, value: String, unit: String, grade: SpeedGrade, meaning: String) {
    AppCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(value, fontSize = 34.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.width(6.dp))
                    Text(unit, Modifier.padding(bottom = 6.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Pill(gradeText(grade), gradeColor(grade))
        }
        Text(meaning, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun PhaseSteps(phase: SpeedPhase?) {
    val steps = listOf(SpeedPhase.PING to t("البنج", "Ping"), SpeedPhase.DOWNLOAD to t("التحميل", "Download"), SpeedPhase.UPLOAD to t("الرفع", "Upload"))
    val idx = steps.indexOfFirst { it.first == phase }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        steps.forEachIndexed { i, (_, name) ->
            val c = when { i < idx -> Good; i == idx -> MaterialTheme.colorScheme.primary; else -> MaterialTheme.colorScheme.outline }
            Text("${i + 1}. $name" + if (i < idx) " ✓" else "", color = c, fontWeight = if (i == idx) FontWeight.Bold else FontWeight.Normal)
            if (i < steps.lastIndex) Text("←", color = MaterialTheme.colorScheme.outline)
        }
    }
}

/** Half-circle speedometer with a needle, coloured zones and the usual marks (0, 5, 10, 25, 50, 100...). */
@Composable
private fun SpeedNeedleGauge(value: Double, label: String) {
    val track = MaterialTheme.colorScheme.surfaceContainerHigh
    val needle = MaterialTheme.colorScheme.onSurface
    val markColor = MaterialTheme.colorScheme.onSurfaceVariant
    val measurer = rememberTextMeasurer()
    val pos by animateFloatAsState(SpeedVerdict.position(value).toFloat(), animationSpec = tween(400), label = "needle")
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Canvas(Modifier.size(300.dp, 170.dp)) {
            val stroke = 18.dp.toPx()
            val r = minOf(size.width / 2f, size.height) - stroke - 14.dp.toPx()
            val c = Offset(size.width / 2f, size.height - 6.dp.toPx())
            val tl = Offset(c.x - r, c.y - r)
            val sz = Size(2 * r, 2 * r)
            drawArc(track, 180f, 180f, false, tl, sz, style = Stroke(stroke, cap = StrokeCap.Butt))
            // zones: weak (red) below 15, good (amber) to 40, excellent (green) above
            val p15 = SpeedVerdict.position(15.0).toFloat(); val p40 = SpeedVerdict.position(40.0).toFloat()
            drawArc(Danger.copy(alpha = 0.35f), 180f, 180f * p15, false, tl, sz, style = Stroke(stroke))
            drawArc(Warn.copy(alpha = 0.35f), 180f + 180f * p15, 180f * (p40 - p15), false, tl, sz, style = Stroke(stroke))
            drawArc(Good.copy(alpha = 0.35f), 180f + 180f * p40, 180f * (1 - p40), false, tl, sz, style = Stroke(stroke))
            SpeedVerdict.marks.forEachIndexed { i, m ->
                val a = Math.toRadians(180.0 + 180.0 * i / (SpeedVerdict.marks.size - 1))
                val inner = r - stroke / 2 - 4.dp.toPx()
                val tx = c.x + (inner - 12.dp.toPx()) * cos(a).toFloat()
                val ty = c.y + (inner - 12.dp.toPx()) * sin(a).toFloat()
                val txt = if (m >= 1000) "1G" else m.toInt().toString()
                val lay = measurer.measure(txt, TextStyle(fontSize = 10.sp, color = markColor))
                drawText(lay, topLeft = Offset(tx - lay.size.width / 2f, ty - lay.size.height / 2f))
            }
            val a = Math.toRadians(180.0 + 180.0 * pos)
            val len = r - 6.dp.toPx()
            drawLine(needle, c, Offset(c.x + len * cos(a).toFloat(), c.y + len * sin(a).toFloat()), strokeWidth = 4.dp.toPx(), cap = StrokeCap.Round)
            drawCircle(needle, 7.dp.toPx(), c)
        }
        Row(verticalAlignment = Alignment.Bottom) {
            Text(if (value >= 100) "%.0f".format(value) else "%.1f".format(value), fontSize = 44.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(6.dp))
            Text("Mbps", Modifier.padding(bottom = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
