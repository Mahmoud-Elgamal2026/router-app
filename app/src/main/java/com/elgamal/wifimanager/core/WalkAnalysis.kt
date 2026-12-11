package com.elgamal.wifimanager.core

import kotlin.math.atan2
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * One reading taken while walking. Position is in meters from the start point,
 * with +y = the way the person faced when they pressed start and +x = their right.
 * [rssi] / [sourceKey] are the phone's own connection; [heard] holds per-source
 * strengths from the last Wi-Fi scan (only filled right after a scan).
 */
data class WalkSample(
    val x: Double,
    val y: Double,
    val time: Long,
    val rssi: Int?,
    val sourceKey: String?,
    val heard: Map<String, Int> = emptyMap()
)

enum class Strength { STRONG, MEDIUM, WEAK }

data class WalkCell(val cx: Int, val cy: Int, val rssi: Int, val source: String?, val samples: Int, val heard: Map<String, Int>) {
    val strength get() = WalkAnalysis.strength(rssi)
}

data class SignalSource(val key: String, val isRouter: Boolean, val index: Int, val peakRssi: Int, val x: Double, val y: Double)

enum class Direction { FRONT, BACK, RIGHT, LEFT, FRONT_RIGHT, FRONT_LEFT, BACK_RIGHT, BACK_LEFT, HERE }

data class WalkSpot(val x: Double, val y: Double, val direction: Direction, val meters: Int)

data class WeakZone(val cells: Int, val center: WalkSpot, val worstRssi: Int)

data class ApAdvice(
    val source: SignalSource,
    /** best router strength measured near this access point, null if never heard there */
    val routerSignalThere: Int?,
    val backhaulWeak: Boolean,
    /** where to move it, null = leave it */
    val moveTo: WalkSpot?
)

data class WalkVerdict(
    val cells: Int,
    val strongPct: Int,
    val mediumPct: Int,
    val weakPct: Int,
    val meters: Int,
    val weakZones: List<WeakZone>,
    val routerMove: WalkSpot?,
    val apAdvice: List<ApAdvice>,
    val newApSpot: WalkSpot?,
    val tooShort: Boolean
)

object WalkAnalysis {
    const val STRONG = -67
    const val MEDIUM = -75
    const val CELL_M = 1.0

    fun strength(rssi: Int): Strength = when {
        rssi >= STRONG -> Strength.STRONG
        rssi >= MEDIUM -> Strength.MEDIUM
        else -> Strength.WEAK
    }

    /** Radios of one router/AP share most of their MAC; same rule as ChannelAnalyzer. */
    fun sourceKey(bssid: String?): String? {
        val n = Mac.normalize(bssid) ?: return null
        return n.split(":").subList(1, 5).joinToString(":")
    }

    /** Groups a scan into strongest-per-source for the given network names (and names that start with them, like _EXT). */
    fun heardFromScan(aps: List<AccessPoint>, ssids: Set<String>): Map<String, Int> {
        val out = HashMap<String, Int>()
        for (ap in aps) {
            if (ssids.none { s -> ap.ssid == s || (s.length >= 4 && ap.ssid.startsWith(s)) }) continue
            val k = sourceKey(ap.bssid) ?: continue
            if ((out[k] ?: Int.MIN_VALUE) < ap.rssi) out[k] = ap.rssi
        }
        return out
    }

    private fun heardOf(s: WalkSample): Map<String, Int> {
        if (s.sourceKey == null || s.rssi == null) return s.heard
        val m = HashMap(s.heard)
        if ((m[s.sourceKey] ?: Int.MIN_VALUE) < s.rssi) m[s.sourceKey] = s.rssi
        return m
    }

    fun cellOf(v: Double) = floor(v / CELL_M).toInt()

    fun cells(samples: List<WalkSample>): List<WalkCell> {
        val by = LinkedHashMap<Pair<Int, Int>, MutableList<WalkSample>>()
        for (s in samples) by.getOrPut(cellOf(s.x) to cellOf(s.y)) { ArrayList() }.add(s)
        return by.map { (k, list) ->
            val connected = list.mapNotNull { it.rssi }
            val heard = HashMap<String, MutableList<Int>>()
            list.forEach { s -> heardOf(s).forEach { (key, v) -> heard.getOrPut(key) { ArrayList() }.add(v) } }
            val avgHeard = heard.mapValues { (_, v) -> v.average().roundToInt() }
            // what the phone actually got here; if it was off Wi-Fi, count it as very weak
            val rssi = if (connected.isNotEmpty()) connected.average().roundToInt() else (avgHeard.values.maxOrNull() ?: -92)
            val source = list.mapNotNull { it.sourceKey }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
            WalkCell(k.first, k.second, rssi, source, list.size, avgHeard)
        }
    }

    /**
     * The router is the source that was strongest near the start (the person is asked
     * to start next to it). Others are access points, numbered in the order they show up.
     */
    fun sources(samples: List<WalkSample>): List<SignalSource> {
        if (samples.isEmpty()) return emptyList()
        val start = samples.filter { hypot(it.x, it.y) <= 2.5 }.ifEmpty { samples.take(3) }
        val startBest = HashMap<String, Int>()
        start.forEach { s -> heardOf(s).forEach { (k, v) -> if ((startBest[k] ?: Int.MIN_VALUE) < v) startBest[k] = v } }
        val routerKey = startBest.maxByOrNull { it.value }?.key ?: samples.firstNotNullOfOrNull { it.sourceKey }
        val order = LinkedHashSet<String>()
        routerKey?.let { order.add(it) }
        samples.forEach { s -> s.sourceKey?.let { order.add(it) }; s.heard.keys.sorted().forEach { order.add(it) } }
        var ap = 0
        return order.mapNotNull { key ->
            var best = Int.MIN_VALUE; var bx = 0.0; var by = 0.0
            samples.forEach { s -> heardOf(s)[key]?.let { v -> if (v > best) { best = v; bx = s.x; by = s.y } } }
            if (best == Int.MIN_VALUE) return@mapNotNull null
            val isRouter = key == routerKey
            // a source never heard better than -80 is a neighbour's extender or noise, not one of ours
            if (!isRouter && best < -80) return@mapNotNull null
            SignalSource(key, isRouter, if (isRouter) 0 else ++ap, best, if (isRouter) 0.0 else bx, if (isRouter) 0.0 else by)
        }
    }

    fun direction(dx: Double, dy: Double): Direction {
        if (hypot(dx, dy) < 1.5) return Direction.HERE
        val deg = Math.toDegrees(atan2(dx, dy)).let { if (it < 0) it + 360 else it }
        return when {
            deg < 22.5 || deg >= 337.5 -> Direction.FRONT
            deg < 67.5 -> Direction.FRONT_RIGHT
            deg < 112.5 -> Direction.RIGHT
            deg < 157.5 -> Direction.BACK_RIGHT
            deg < 202.5 -> Direction.BACK
            deg < 247.5 -> Direction.BACK_LEFT
            deg < 292.5 -> Direction.LEFT
            else -> Direction.FRONT_LEFT
        }
    }

    /** A spot described from the router (the start point). */
    fun spot(x: Double, y: Double) = WalkSpot(x, y, direction(x, y), hypot(x, y).roundToInt())

    private fun center(c: WalkCell) = (c.cx + 0.5) * CELL_M to (c.cy + 0.5) * CELL_M

    fun weakZones(cells: List<WalkCell>): List<WeakZone> {
        val weak = cells.filter { it.strength == Strength.WEAK }.associateBy { it.cx to it.cy }
        val seen = HashSet<Pair<Int, Int>>()
        val zones = ArrayList<WeakZone>()
        for (k in weak.keys) {
            if (!seen.add(k)) continue
            val group = ArrayList<WalkCell>()
            val queue = ArrayDeque(listOf(k))
            while (queue.isNotEmpty()) {
                val p = queue.removeFirst()
                weak[p]?.let { group.add(it) }
                for (dx in -1..1) for (dy in -1..1) {
                    val nb = p.first + dx to p.second + dy
                    if (nb in weak && seen.add(nb)) queue.add(nb)
                }
            }
            val cx = group.map { center(it).first }.average()
            val cy = group.map { center(it).second }.average()
            zones.add(WeakZone(group.size, spot(cx, cy), group.minOf { it.rssi }))
        }
        return zones.sortedByDescending { it.cells }
    }

    /** Walked cell closest to [target] where the router itself is still strong (a good AP spot). */
    fun goodBackhaulSpot(cells: List<WalkCell>, routerKey: String?, target: Pair<Double, Double>): WalkSpot? {
        if (routerKey == null) return null
        val ok = cells.filter { (it.heard[routerKey] ?: -100) >= STRONG }
        val best = ok.minByOrNull { val c = center(it); hypot(c.first - target.first, c.second - target.second) } ?: return null
        val c = center(best)
        return spot(c.first, c.second)
    }

    fun verdict(samples: List<WalkSample>): WalkVerdict {
        val cells = cells(samples)
        var meters = 0.0
        samples.zipWithNext { a, b -> meters += hypot(b.x - a.x, b.y - a.y) }
        val n = cells.size.coerceAtLeast(1)
        val strong = cells.count { it.strength == Strength.STRONG }
        val medium = cells.count { it.strength == Strength.MEDIUM }
        val weak = cells.count { it.strength == Strength.WEAK }
        val tooShort = cells.size < 6 || meters < 6
        val zones = weakZones(cells)
        val srcs = sources(samples)
        val router = srcs.firstOrNull { it.isRouter }
        val aps = srcs.filter { !it.isRouter }

        // move the router toward the middle of the home when it sits far off to one side and something is weak
        val cx = if (cells.isEmpty()) 0.0 else cells.map { center(it).first }.average()
        val cy = if (cells.isEmpty()) 0.0 else cells.map { center(it).second }.average()
        val routerMove = if (!tooShort && zones.isNotEmpty() && hypot(cx, cy) > 3.0) spot(cx * 0.7, cy * 0.7) else null

        val apAdvice = aps.map { ap ->
            val near = cells.filter { val c = center(it); hypot(c.first - ap.x, c.second - ap.y) <= 2.0 }
            val routerThere = router?.let { r -> near.mapNotNull { it.heard[r.key] }.maxOrNull() }
            val backhaulWeak = routerThere == null || routerThere < -70
            // the weak zone this AP should be covering: the nearest one still left
            val zone = zones.minByOrNull { hypot(it.center.x - ap.x, it.center.y - ap.y) }
            val moveTo = when {
                backhaulWeak -> goodBackhaulSpot(cells, router?.key, zone?.let { it.center.x to it.center.y } ?: (ap.x to ap.y))
                zone != null && hypot(zone.center.x - ap.x, zone.center.y - ap.y) > 4.0 ->
                    goodBackhaulSpot(cells, router?.key, zone.center.x to zone.center.y)?.takeIf { hypot(it.x - ap.x, it.y - ap.y) > 2.0 }
                else -> null
            }
            ApAdvice(ap, routerThere, backhaulWeak, moveTo)
        }
        val newAp = if (!tooShort && aps.isEmpty() && zones.isNotEmpty())
            goodBackhaulSpot(cells, router?.key, zones.first().center.x to zones.first().center.y) else null

        return WalkVerdict(
            cells = cells.size,
            strongPct = strong * 100 / n, mediumPct = medium * 100 / n, weakPct = weak * 100 / n,
            meters = meters.roundToInt(), weakZones = zones.take(3),
            routerMove = routerMove, apAdvice = apAdvice, newApSpot = newAp, tooShort = tooShort
        )
    }

    /** Fallback when the phone has no step sensor: peak detector on accelerometer magnitude (m/s²). */
    class PeakStepDetector(private val threshold: Double = 11.2, private val minGapMs: Long = 320) {
        private var smooth = 9.81
        private var above = false
        private var last = 0L
        fun onSample(magnitude: Double, timeMs: Long): Boolean {
            smooth = smooth * 0.8 + magnitude * 0.2
            if (!above && smooth > threshold && timeMs - last > minGapMs) { above = true; last = timeMs; return true }
            if (above && smooth < threshold - 1.0) above = false
            return false
        }
    }

    /** Smallest signed angle difference in radians. */
    fun angleDiff(a: Double, b: Double): Double {
        var d = a - b
        while (d > Math.PI) d -= 2 * Math.PI
        while (d < -Math.PI) d += 2 * Math.PI
        return d
    }
}
