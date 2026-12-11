package com.elgamal.wifimanager.core

import kotlin.math.atan2
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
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
    /** router signal an access point should still get at its spot (unless it is cabled) */
    const val GOOD_BACKHAUL = -65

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
        val ok = cells.filter { (it.heard[routerKey] ?: -100) >= GOOD_BACKHAUL }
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

/** One room of the approximate floor plan, a rectangle in meters (same axes as [WalkSample]). */
data class WalkRoom(
    val index: Int,
    val minX: Double, val minY: Double, val maxX: Double, val maxY: Double,
    val rssi: Int,
    val samples: Int
) {
    val strength get() = WalkAnalysis.strength(rssi)
    val cx get() = (minX + maxX) / 2
    val cy get() = (minY + maxY) / 2
    fun contains(x: Double, y: Double, pad: Double = 0.0) = x >= minX - pad && x <= maxX + pad && y >= minY - pad && y <= maxY + pad
}

/** Rooms plus which rooms the walk went between (indexes into [rooms]). */
data class FloorPlan(val rooms: List<WalkRoom>, val links: List<Pair<Int, Int>>)

/**
 * Builds an approximate floor plan from the walked path alone: places where the
 * person lingered or turned around become rooms, the stretches between them are corridors.
 */
object FloorPlanner {
    private const val STEP_M = 0.5        // path is resampled at this spacing
    private const val JOIN_M = 2.2        // a point joins a cluster whose centre is this close
    private const val MIN_POINTS = 6      // ≈3 m of walking inside one spot makes it a room
    private const val PAD_M = 0.6
    private const val MIN_SIDE_M = 2.0
    private const val LINGER_POINTS = 11  // ≈5.5 m walked per visit
    private const val ROOM_WIDTH_M = 0.45 // spread across the walking direction (standard deviation)

    private class Pt(val x: Double, val y: Double, val rssi: Int?)
    private class Cluster { val pts = ArrayList<Pt>(); var sx = 0.0; var sy = 0.0
        fun add(p: Pt) { pts.add(p); sx += p.x; sy += p.y }
        val cx get() = sx / pts.size
        val cy get() = sy / pts.size
    }

    private fun resample(samples: List<WalkSample>): List<Pt> {
        if (samples.isEmpty()) return emptyList()
        val out = ArrayList<Pt>()
        var last = samples.first()
        out.add(Pt(last.x, last.y, last.rssi))
        var carry = 0.0
        var still = 0
        for (s in samples.drop(1)) {
            val d = hypot(s.x - last.x, s.y - last.y)
            if (d < 0.05) {
                // standing still while readings keep coming counts as lingering, too
                if (++still % 3 == 0) out.add(Pt(last.x, last.y, s.rssi ?: last.rssi))
                continue
            }
            var t = STEP_M - carry
            while (t <= d) {
                val f = t / d
                out.add(Pt(last.x + (s.x - last.x) * f, last.y + (s.y - last.y) * f, s.rssi ?: last.rssi))
                t += STEP_M
            }
            carry = d - (t - STEP_M)
            last = s
        }
        return out
    }

    /** Standard deviation along the narrow axis of the points (0 for a straight line). */
    private fun minorSpread(pts: List<Pt>): Double {
        val mx = pts.sumOf { it.x } / pts.size
        val my = pts.sumOf { it.y } / pts.size
        var sxx = 0.0; var syy = 0.0; var sxy = 0.0
        pts.forEach { val dx = it.x - mx; val dy = it.y - my; sxx += dx * dx; syy += dy * dy; sxy += dx * dy }
        sxx /= pts.size; syy /= pts.size; sxy /= pts.size
        val tr = sxx + syy
        val det = sxx * syy - sxy * sxy
        val minor = tr / 2 - kotlin.math.sqrt(max(0.0, tr * tr / 4 - det))
        return kotlin.math.sqrt(max(0.0, minor))
    }

    private fun overlapShare(a: WalkRoom, b: WalkRoom): Double {
        val w = min(a.maxX, b.maxX) - max(a.minX, b.minX)
        val h = min(a.maxY, b.maxY) - max(a.minY, b.minY)
        if (w <= 0 || h <= 0) return 0.0
        val smaller = min((a.maxX - a.minX) * (a.maxY - a.minY), (b.maxX - b.minX) * (b.maxY - b.minY))
        return w * h / smaller
    }

    private fun roomOf(pts: List<Pt>, index: Int): WalkRoom {
        var x0 = pts.minOf { it.x } - PAD_M; var x1 = pts.maxOf { it.x } + PAD_M
        var y0 = pts.minOf { it.y } - PAD_M; var y1 = pts.maxOf { it.y } + PAD_M
        if (x1 - x0 < MIN_SIDE_M) { val c = (x0 + x1) / 2; x0 = c - MIN_SIDE_M / 2; x1 = c + MIN_SIDE_M / 2 }
        if (y1 - y0 < MIN_SIDE_M) { val c = (y0 + y1) / 2; y0 = c - MIN_SIDE_M / 2; y1 = c + MIN_SIDE_M / 2 }
        val r = pts.mapNotNull { it.rssi }
        return WalkRoom(index, x0, y0, x1, y1, if (r.isEmpty()) -92 else r.average().roundToInt(), pts.size)
    }

    /** The room a point is in, or the nearest one. */
    fun roomAt(plan: FloorPlan, x: Double, y: Double): WalkRoom? =
        plan.rooms.filter { it.contains(x, y) }.minByOrNull { (it.maxX - it.minX) * (it.maxY - it.minY) }
            ?: plan.rooms.minByOrNull { hypot(it.cx - x, it.cy - y) }

    fun plan(samples: List<WalkSample>): FloorPlan {
        val pts = resample(samples)
        if (pts.isEmpty()) return FloorPlan(emptyList(), emptyList())
        val clusters = ArrayList<Cluster>()
        val member = IntArray(pts.size)
        pts.forEachIndexed { i, p ->
            val near = clusters.indices.minByOrNull { hypot(clusters[it].cx - p.x, clusters[it].cy - p.y) }
            member[i] = if (near != null && hypot(clusters[near].cx - p.x, clusters[near].cy - p.y) <= JOIN_M) near
            else { clusters.add(Cluster()); clusters.size - 1 }
            clusters[member[i]].add(p)
        }
        // how many separate times the walk passed through each cluster
        val passes = IntArray(clusters.size)
        member.forEachIndexed { i, c -> if (i == 0 || member[i - 1] != c) passes[c]++ }
        var rooms = clusters.indices.filter { i ->
            val c = clusters[i]
            // walking straight through (even several times, like a hallway) is a corridor;
            // turning around or wandering inside is a room
            c.pts.size >= MIN_POINTS && (c.pts.size.toDouble() / passes[i] >= LINGER_POINTS || minorSpread(c.pts) >= ROOM_WIDTH_M)
        }.map { roomOf(clusters[it].pts, 0) }
        // rooms that mostly cover each other are one room
        var merged = true
        while (merged) {
            merged = false
            loop@ for (i in rooms.indices) for (j in i + 1 until rooms.size) {
                if (overlapShare(rooms[i], rooms[j]) > 0.5) {
                    val a = rooms[i]; val b = rooms[j]
                    val n = a.samples + b.samples
                    val m = WalkRoom(0, min(a.minX, b.minX), min(a.minY, b.minY), max(a.maxX, b.maxX), max(a.maxY, b.maxY),
                        ((a.rssi * a.samples + b.rssi * b.samples).toDouble() / n).roundToInt(), n)
                    rooms = rooms.filterIndexed { k, _ -> k != i && k != j } + m
                    merged = true
                    break@loop
                }
            }
        }
        if (rooms.isEmpty()) rooms = listOf(roomOf(pts, 0))

        // number rooms in the order the walk first entered them, and find which rooms the walk went between
        val firstSeen = rooms.map { r -> pts.indexOfFirst { r.contains(it.x, it.y) }.let { if (it < 0) Int.MAX_VALUE else it } }
        val order = rooms.indices.sortedBy { firstSeen[it] }
        val numbered = order.mapIndexed { n, i -> rooms[i].copy(index = n + 1) }
        val links = LinkedHashSet<Pair<Int, Int>>()
        var prev = -1
        for (p in pts) {
            val r = numbered.indexOfFirst { it.contains(p.x, p.y) }
            if (r < 0) continue
            if (prev >= 0 && r != prev) links.add(min(prev, r) to max(prev, r))
            prev = r
        }
        return FloorPlan(numbered, links.toList())
    }
}

/** Finds the LAN address of a router / access point heard during the walk, from devices with known MACs. */
object SourceIp {
    private fun keyNum(key: String): Long? = key.split(":").takeIf { it.size == 4 }?.fold(0L) { acc, h -> (acc shl 8) + (h.toIntOrNull(16) ?: return null) }

    /**
     * [candidates] are (ip, mac). A device's own MAC usually shares the middle of the radio's BSSID,
     * sometimes off by one in the last octet that carries over, so the key may be one apart.
     */
    fun match(sourceKey: String, candidates: List<Pair<String, String>>): String? {
        val want = keyNum(sourceKey) ?: return null
        var best: String? = null
        var bestDiff = Long.MAX_VALUE
        for ((ip, mac) in candidates) {
            val k = WalkAnalysis.sourceKey(mac) ?: continue
            val d = kotlin.math.abs((keyNum(k) ?: continue) - want)
            if (d <= 1 && d < bestDiff) { best = ip; bestDiff = d }
        }
        return best
    }
}

enum class CompareVerdict { BETTER, WORSE, SAME }

data class RoomChange(val room: WalkRoom, val oldRssi: Int?) {
    val old get() = oldRssi?.let { WalkAnalysis.strength(it) }
}

data class SourceChange(val key: String, val oldRssi: Int?, val newRssi: Int?)

data class ScanCompare(
    val oldStrongPct: Int, val newStrongPct: Int,
    val oldWeakPct: Int, val newWeakPct: Int,
    val oldAvg: Int, val newAvg: Int,
    val rooms: List<RoomChange>,
    val sources: List<SourceChange>,
    val verdict: CompareVerdict
)

/** Compares two walks that both started next to the router. */
object ScanComparer {
    private fun avgRssi(cells: List<WalkCell>) = if (cells.isEmpty()) -92 else cells.map { it.rssi }.average().roundToInt()

    /** average strength of each source over the walk, from every reading of it */
    fun sourceAverages(samples: List<WalkSample>): Map<String, Int> {
        val all = HashMap<String, MutableList<Int>>()
        samples.forEach { s ->
            s.heard.forEach { (k, v) -> all.getOrPut(k) { ArrayList() }.add(v) }
            if (s.sourceKey != null && s.rssi != null && s.sourceKey !in s.heard) all.getOrPut(s.sourceKey) { ArrayList() }.add(s.rssi)
        }
        return all.mapValues { it.value.average().roundToInt() }
    }

    /** signal the old walk measured around a room of the new one (inside it, or within 1.5 m) */
    private fun oldAround(room: WalkRoom, old: List<WalkSample>): Int? {
        val r = old.filter { room.contains(it.x, it.y) }.ifEmpty { old.filter { room.contains(it.x, it.y, 1.5) } }.mapNotNull { it.rssi }
        return if (r.isEmpty()) null else r.average().roundToInt()
    }

    fun compare(old: List<WalkSample>, new: List<WalkSample>, keys: List<String>): ScanCompare {
        val vo = WalkAnalysis.verdict(old)
        val vn = WalkAnalysis.verdict(new)
        val ao = avgRssi(WalkAnalysis.cells(old))
        val an = avgRssi(WalkAnalysis.cells(new))
        val plan = FloorPlanner.plan(new)
        val rooms = plan.rooms.map { RoomChange(it, oldAround(it, old)) }
        val so = sourceAverages(old)
        val sn = sourceAverages(new)
        val sources = keys.map { SourceChange(it, so[it], sn[it]) }
        // a few dB either way, or a few percent more weak area, is just noise between two walks
        val score = (an - ao) + (vo.weakPct - vn.weakPct) / 5.0
        val verdict = when {
            score >= 3.0 -> CompareVerdict.BETTER
            score <= -3.0 -> CompareVerdict.WORSE
            else -> CompareVerdict.SAME
        }
        return ScanCompare(vo.strongPct, vn.strongPct, vo.weakPct, vn.weakPct, ao, an, rooms, sources, verdict)
    }
}
