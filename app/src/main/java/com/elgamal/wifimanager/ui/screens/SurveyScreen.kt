@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.elgamal.wifimanager.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.elgamal.wifimanager.core.Placement
import com.elgamal.wifimanager.core.SurveyRoom
import com.elgamal.wifimanager.data.SurveyRoomData
import com.elgamal.wifimanager.ui.AppCard
import com.elgamal.wifimanager.ui.MainViewModel
import com.elgamal.wifimanager.ui.PrimaryButton
import com.elgamal.wifimanager.ui.SectionTitle
import com.elgamal.wifimanager.ui.SecondaryButton
import com.elgamal.wifimanager.ui.SubScreen
import com.elgamal.wifimanager.ui.signalColor
import com.elgamal.wifimanager.ui.t
import com.elgamal.wifimanager.ui.theme.Blue
import com.elgamal.wifimanager.ui.theme.Good
import com.elgamal.wifimanager.ui.theme.Purple
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Best place for the router and for an access point:
 * the user draws rooms on a simple grid, stands in each room and measures, the app fits a signal model.
 */
@Composable
fun SurveyScreen(vm: MainViewModel, back: () -> Unit) {
    val survey by vm.store.survey.collectAsState()
    val link by vm.link.collectAsState()
    val scope = rememberCoroutineScope()
    var addAt by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var measuring by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableStateOf(0f) }

    val rooms = survey.rooms.map { SurveyRoom(it.id, it.name, it.x, it.y, it.avgRssi, it.hasRouter, it.hasAp) }
    val result = remember(survey) { Placement.analyze(rooms, survey.gridW, survey.gridH, survey.cellMeters) }

    SubScreen(t("أحسن مكان للراوتر", "Best router spot"), back) {
        AppCard {
            Text(t("١. ارسم شقتك: كل مربع حوالي ${survey.cellMeters.toInt()} متر. اضغط على مربع عشان تضيف أوضة.\n٢. علّم الأوضة اللي فيها الراوتر.\n٣. اقف في كل أوضة واضغط «قيس هنا» (١٠ ثواني).",
                "1. Draw your home: each square is about ${survey.cellMeters.toInt()} m. Tap a square to add a room.\n2. Mark the room with the router.\n3. Stand in each room and tap \"Measure here\" (10 seconds)."))
        }
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(4, 6, 8).forEach { n ->
                FilterChip(selected = survey.gridW == n, onClick = { vm.store.updateSurvey { it.copy(gridW = n, gridH = n, rooms = it.rooms.filter { r -> r.x < n && r.y < n }) } }, label = { Text("${n}×$n") })
            }
            listOf(2.0, 3.0, 4.0).forEach { m ->
                FilterChip(selected = survey.cellMeters == m, onClick = { vm.store.updateSurvey { it.copy(cellMeters = m) } }, label = { Text("${m.toInt()}m") })
            }
        }
        val gridColor = MaterialTheme.colorScheme.outline
        val textColor = MaterialTheme.colorScheme.onSurface
        Canvas(
            Modifier.fillMaxWidth().padding(16.dp).aspectRatio(1f).pointerInput(survey.gridW) {
                detectTapGestures { o ->
                    val cell = size.width / survey.gridW.toFloat()
                    val x = (o.x / cell).toInt().coerceIn(0, survey.gridW - 1)
                    val y = (o.y / cell).toInt().coerceIn(0, survey.gridH - 1)
                    if (survey.rooms.none { it.x == x && it.y == y }) addAt = x to y
                }
            }
        ) {
            val cell = size.width / survey.gridW
            for (x in 0 until survey.gridW) for (y in 0 until survey.gridH) {
                drawRect(gridColor, Offset(x * cell, y * cell), Size(cell, cell), style = Stroke(1f))
            }
            survey.rooms.forEach { r ->
                val c = if (r.avgRssi != null) signalColor(r.avgRssi.toInt()) else Color.Gray
                drawRoundRect(c.copy(alpha = 0.55f), Offset(r.x * cell + 4, r.y * cell + 4), Size(cell - 8, cell - 8), androidx.compose.ui.geometry.CornerRadius(14f))
                if (r.hasRouter) drawCircle(Purple, cell * 0.16f, Offset(r.x * cell + cell / 2, r.y * cell + cell / 2))
                if (r.hasAp) drawCircle(Blue, cell * 0.12f, Offset(r.x * cell + cell / 2, r.y * cell + cell / 2))
            }
            result?.routerSpot?.let { s -> drawCircle(Good, cell * 0.38f, Offset(s.x * cell + cell / 2, s.y * cell + cell / 2), style = Stroke(6f)) }
            result?.apSpot?.let { s -> drawCircle(Blue, cell * 0.38f, Offset(s.x * cell + cell / 2, s.y * cell + cell / 2), style = Stroke(6f)) }
        }
        Text(t("دايرة خضرا = أحسن مكان للراوتر · دايرة زرقا = أحسن مكان لأكسس بوينت", "Green ring = best router spot · Blue ring = best access point spot"),
            Modifier.padding(horizontal = 20.dp), style = MaterialTheme.typography.bodySmall, color = textColor)

        result?.let { r ->
            SectionTitle(t("النتيجة", "Result"))
            AppCard {
                val router = survey.rooms.firstOrNull { it.hasRouter }
                val spotName = r.routerSpot?.nearestRoom?.name
                if (router != null && r.routerSpot != null && (r.routerSpot.x != router.x || r.routerSpot.y != router.y))
                    Text(t("لو نقلت الراوتر ناحية «$spotName»، أضعف أوضة هتبقى حوالي ${r.routerSpot.worstRssi.toInt()} dBm بدل ${r.currentRouterWorst?.toInt()} dBm.",
                        "Moving the router toward \"$spotName\" would bring the weakest room to about ${r.routerSpot.worstRssi.toInt()} dBm instead of ${r.currentRouterWorst?.toInt()} dBm."), fontWeight = FontWeight.Medium)
                else Text(t("مكان الراوتر الحالي مناسب.", "The router is already in a good spot."), fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(6.dp))
                if (r.needsAccessPoint) {
                    Text(t("في أوض الإشارة فيها ضعيفة. أكسس بوينت واحد ${r.apSpot?.nearestRoom?.name?.let { "في «$it»" } ?: ""} يغطيهم، بشرط يكون واصل بسلك أو الإشارة عنده كويسة من الراوتر.",
                        "Some rooms are weak. One access point ${r.apSpot?.nearestRoom?.name?.let { "in \"$it\"" } ?: ""} should cover them, if it is wired or hears the router well."))
                    if (r.deadRooms.size > 2) Text(t("وفيه ${r.deadRooms.size} أوض تقريبًا مفيهاش إشارة، ممكن تحتاج أكسس بوينت تاني.", "${r.deadRooms.size} rooms have almost no signal; a second access point may be needed."))
                } else Text(t("مش محتاج أكسس بوينت.", "No access point needed."))
                if (!r.model.fitted) Text(t("قيس ٣ أوض على الأقل عشان النتيجة تبقى أدق.", "Measure at least 3 rooms for a more accurate result."), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
        }

        SectionTitle(t("الأوض", "Rooms"))
        measuring?.let { LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) }
        survey.rooms.forEach { room ->
            AppCard {
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(room.name, fontWeight = FontWeight.SemiBold)
                        Text(room.avgRssi?.let { "${it.toInt()} dBm · ${room.samples} ${t("قراءة", "samples")}" } ?: t("لسه ما اتقاسش", "Not measured yet"),
                            color = signalColor(room.avgRssi?.toInt()), style = MaterialTheme.typography.bodySmall)
                    }
                    IconButton(onClick = { vm.store.updateSurvey { s -> s.copy(rooms = s.rooms.filterNot { it.id == room.id }) } }) { Icon(Icons.Filled.Delete, t("حذف", "Delete")) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PrimaryButton(t("قيس هنا", "Measure here"), enabled = measuring == null && link.isWifi) {
                        measuring = room.id
                        scope.launch {
                            val samples = ArrayList<Int>()
                            for (i in 0 until 10) {
                                vm.link.value.rssi?.let { samples.add(it) }
                                progress = (i + 1) / 10f
                                delay(1000)
                            }
                            if (samples.isNotEmpty()) vm.store.updateSurvey { s ->
                                s.copy(ssid = vm.link.value.ssid, rooms = s.rooms.map {
                                    if (it.id == room.id) it.copy(avgRssi = samples.average(), minRssi = samples.min(), maxRssi = samples.max(), samples = samples.size,
                                        bestBssid = vm.link.value.bssid, linkMbps = vm.link.value.linkSpeedMbps, measuredAt = System.currentTimeMillis()) else it
                                })
                            }
                            measuring = null; progress = 0f
                        }
                    }
                    FilterChip(selected = room.hasRouter, onClick = { vm.store.updateSurvey { s -> s.copy(rooms = s.rooms.map { it.copy(hasRouter = it.id == room.id) }) } }, label = { Text(t("فيها الراوتر", "Router here")) })
                    FilterChip(selected = room.hasAp, onClick = { vm.store.updateSurvey { s -> s.copy(rooms = s.rooms.map { if (it.id == room.id) it.copy(hasAp = !it.hasAp) else it }) } }, label = { Text(t("أكسس بوينت", "AP")) })
                }
            }
        }
        if (survey.rooms.isNotEmpty()) AppCard { SecondaryButton(t("امسح الخريطة", "Clear map")) { vm.store.updateSurvey { it.copy(rooms = emptyList()) } } }
        Spacer(Modifier.height(20.dp))
    }

    addAt?.let { (x, y) ->
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { addAt = null },
            title = { Text(t("أوضة جديدة", "New room")) },
            text = { OutlinedTextField(name, { name = it }, label = { Text(t("الاسم (مثلاً الصالة)", "Name (e.g. Living room)")) }, singleLine = true) },
            confirmButton = {
                val fallback = t("أوضة", "Room") + " ${survey.rooms.size + 1}"
                Button(onClick = {
                    vm.store.updateSurvey { s -> s.copy(rooms = s.rooms + SurveyRoomData(UUID.randomUUID().toString(), name.ifBlank { fallback }, x, y, hasRouter = s.rooms.isEmpty())) }
                    addAt = null
                }) { Text(t("إضافة", "Add")) }
            },
            dismissButton = { TextButton(onClick = { addAt = null }) { Text(t("إلغاء", "Cancel")) } }
        )
    }
}
