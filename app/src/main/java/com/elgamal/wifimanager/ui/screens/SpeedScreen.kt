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
import com.elgamal.wifimanager.ui.Gauge
import com.elgamal.wifimanager.ui.MainViewModel
import com.elgamal.wifimanager.ui.PrimaryButton
import com.elgamal.wifimanager.ui.SecondaryButton
import com.elgamal.wifimanager.ui.SectionTitle
import com.elgamal.wifimanager.ui.StatTile
import com.elgamal.wifimanager.ui.SubScreen
import com.elgamal.wifimanager.ui.TileRow
import com.elgamal.wifimanager.ui.t
import com.elgamal.wifimanager.ui.theme.Danger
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
                SpeedPhase.PING -> t("بنقيس البنج", "Measuring ping")
                SpeedPhase.DOWNLOAD -> t("تحميل", "Download")
                SpeedPhase.UPLOAD -> t("رفع", "Upload")
                SpeedPhase.DONE -> t("التحميل", "Download")
                null -> t("جاهز", "Ready")
            }
            Gauge(value, maxOf(100.0, (history.maxOfOrNull { it.downMbps } ?: 0.0) * 1.2, value * 1.2), label, "Mbps")
            if (running) LinearProgressIndicator(progress = { cur?.fraction ?: 0f }, modifier = Modifier.fillMaxWidth().padding(horizontal = 40.dp, vertical = 6.dp))
            Spacer(Modifier.height(8.dp))
            if (running) SecondaryButton(t("وقف", "Stop")) { vm.cancelSpeedTest() }
            else PrimaryButton(t("ابدأ اختبار السرعة", "Start speed test")) { vm.runSpeedTest() }
        }
        err?.let { AppCard { Text(t("الاختبار ما كملش: $it", "The test didn't finish: $it"), color = Danger) } }
        p?.let { r ->
            TileRow {
                StatTile(t("تحميل", "Download"), r.downMbps?.let { "%.1f".format(it) } ?: "—", "Mbps", Modifier.weight(1f))
                StatTile(t("رفع", "Upload"), r.upMbps?.let { "%.1f".format(it) } ?: "—", "Mbps", Modifier.weight(1f))
            }
            TileRow {
                StatTile(t("البنج", "Ping"), r.pingMs?.let { "%.0f".format(it) } ?: "—", "ms", Modifier.weight(1f))
                StatTile(t("التذبذب", "Jitter"), r.jitterMs?.let { "%.0f".format(it) } ?: "—", "ms", Modifier.weight(1f))
            }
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
