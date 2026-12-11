package com.elgamal.wifimanager.core

import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sqrt

data class AccessPoint(
    val ssid: String,
    val bssid: String,
    val frequency: Int,
    val rssi: Int,
    val channelWidthMhz: Int = 20,
    val security: String = "",
    val standard: String = ""
) {
    val channel: Int? get() = WifiMath.channelOf(frequency)
    val band: Band get() = WifiMath.bandOf(frequency)
}

data class ChannelScore(val channel: Int, val score: Double, val networks: Int)

data class ChannelReport(
    val band: Band,
    val currentChannel: Int?,
    val scores: List<ChannelScore>,
    val best: ChannelScore?,
    /** 0 (empty air) .. 100 (very crowded) for the current channel */
    val congestion: Int,
    val shouldChange: Boolean
)

object ChannelAnalyzer {
    private val candidates24 = listOf(1, 6, 11)
    private val candidates5 = listOf(36, 40, 44, 48, 149, 153, 157, 161, 165, 52, 56, 60, 64, 100, 104, 108, 112, 116, 120, 124, 128, 132, 136, 140)

    fun analyze(aps: List<AccessPoint>, mySsid: String?, band: Band, currentChannel: Int?): ChannelReport {
        val others = aps.filter { it.band == band && it.ssid != mySsid && it.channel != null }
        val candidates = when (band) {
            Band.GHZ_2_4 -> candidates24
            Band.GHZ_5 -> candidates5
            else -> others.mapNotNull { it.channel }.distinct().sorted()
        }
        val scores = candidates.map { c ->
            var s = 0.0
            var n = 0
            for (ap in others) {
                val ch = ap.channel ?: continue
                val overlap = overlapFactor(band, c, ch, ap.channelWidthMhz)
                if (overlap > 0) {
                    s += WifiMath.dbmToMw(ap.rssi.toDouble()) * overlap * 1e9
                    n++
                }
            }
            ChannelScore(c, s, n)
        }
        val best = scores.minByOrNull { it.score }
        val current = currentChannel?.let { cc ->
            scores.firstOrNull { it.channel == cc } ?: run {
                var s = 0.0
                var n = 0
                for (ap in others) {
                    val ch = ap.channel ?: continue
                    val o = overlapFactor(band, cc, ch, ap.channelWidthMhz)
                    if (o > 0) { s += WifiMath.dbmToMw(ap.rssi.toDouble()) * o * 1e9; n++ }
                }
                ChannelScore(cc, s, n)
            }
        }
        val congestion = current?.let { congestionPercent(it.score) } ?: 0
        val shouldChange = current != null && best != null && best.channel != current.channel &&
            congestionPercent(current.score) - congestionPercent(best.score) >= 20
        return ChannelReport(band, currentChannel, scores, best, congestion, shouldChange)
    }

    /** Score -> 0..100. One strong (-50 dBm) neighbour on the same channel is ~"80". */
    fun congestionPercent(score: Double): Int {
        if (score <= 0.0) return 0
        val db = 10 * log10(score)   // score is in pW-ish units
        return ((db + 10) * 2.2).toInt().coerceIn(0, 100)
    }

    private fun overlapFactor(band: Band, a: Int, b: Int, widthB: Int): Double {
        val d = abs(a - b)
        return when (band) {
            Band.GHZ_2_4 -> if (d >= 5) 0.0 else (5 - d) / 5.0
            else -> {
                // 5/6 GHz channels are 4 numbers per 20 MHz; a wide neighbour covers more numbers
                val span = max(1, widthB / 20) * 4
                if (d < span) 1.0 else 0.0
            }
        }
    }

    /**
     * Estimates how many physical access points broadcast [ssid]: BSSIDs from one box normally differ
     * only in the first octet (locally administered bit) or the last octet.
     */
    fun estimateAccessPoints(aps: List<AccessPoint>, ssid: String?): List<List<AccessPoint>> {
        if (ssid.isNullOrEmpty()) return emptyList()
        val mine = aps.filter { it.ssid == ssid }
        val groups = LinkedHashMap<String, MutableList<AccessPoint>>()
        for (ap in mine) {
            val n = Mac.normalize(ap.bssid) ?: continue
            val octets = n.split(":")
            val key = octets.subList(1, 5).joinToString(":")
            groups.getOrPut(key) { ArrayList() }.add(ap)
        }
        return groups.values.toList()
    }
}

/* ---------------------------- Room survey & placement ---------------------------- */

data class SurveyRoom(
    val id: String,
    val name: String,
    /** grid position, cells */
    val x: Int,
    val y: Int,
    val avgRssi: Double? = null,
    val hasRouter: Boolean = false,
    val hasAp: Boolean = false
)

enum class SignalQuality { EXCELLENT, GOOD, FAIR, WEAK, DEAD, UNKNOWN }

data class PathLossModel(val p0: Double, val n: Double, val fitted: Boolean)

data class Spot(
    val x: Int,
    val y: Int,
    val nearestRoom: SurveyRoom?,
    /** predicted weakest room signal with this placement */
    val worstRssi: Double,
    /** rooms predicted at GOOD or better */
    val goodRooms: Int
)

data class PlacementResult(
    val model: PathLossModel,
    val routerSpot: Spot?,
    val currentRouterWorst: Double?,
    val apSpot: Spot?,
    val needsAccessPoint: Boolean,
    val deadRooms: List<SurveyRoom>,
    val weakRooms: List<SurveyRoom>
)

object Placement {
    const val GOOD_BACKHAUL = -67.0

    fun quality(rssi: Double?): SignalQuality = when {
        rssi == null -> SignalQuality.UNKNOWN
        rssi >= -55 -> SignalQuality.EXCELLENT
        rssi >= -67 -> SignalQuality.GOOD
        rssi >= -75 -> SignalQuality.FAIR
        rssi >= -82 -> SignalQuality.WEAK
        else -> SignalQuality.DEAD
    }

    fun distanceMeters(x1: Int, y1: Int, x2: Int, y2: Int, cellMeters: Double): Double {
        val dx = (x1 - x2).toDouble()
        val dy = (y1 - y2).toDouble()
        return max(1.0, sqrt(dx * dx + dy * dy) * cellMeters)
    }

    /**
     * Fits RSSI = p0 - 10 n log10(d) from rooms that have a measurement, with the router at (rx, ry).
     * Walls are folded into n. Falls back to typical indoor values when there is too little data.
     */
    fun fitModel(rooms: List<SurveyRoom>, rx: Int, ry: Int, cellMeters: Double): PathLossModel {
        val pts = rooms.filter { it.avgRssi != null }.map {
            log10(distanceMeters(it.x, it.y, rx, ry, cellMeters)) to it.avgRssi!!
        }
        val distinct = pts.map { it.first }.distinct()
        if (pts.isEmpty()) return PathLossModel(-35.0, 3.0, false)
        if (distinct.size < 2) {
            val (lx, r) = pts.first()
            if (lx <= 0.0) return PathLossModel(r, 3.0, false)
            val n = ((-35.0 - r) / (10 * lx)).coerceIn(1.6, 6.0)
            return PathLossModel(-35.0, n, false)
        }
        val mx = pts.sumOf { it.first } / pts.size
        val my = pts.sumOf { it.second } / pts.size
        var sxy = 0.0
        var sxx = 0.0
        for ((x, y) in pts) { sxy += (x - mx) * (y - my); sxx += (x - mx) * (x - mx) }
        val slope = if (sxx == 0.0) -30.0 else sxy / sxx
        val n = (-slope / 10.0).coerceIn(1.6, 6.0)
        val p0 = (my + 10 * n * mx).coerceIn(-60.0, -15.0)
        return PathLossModel(p0, n, true)
    }

    fun predict(m: PathLossModel, fx: Int, fy: Int, tx: Int, ty: Int, cellMeters: Double): Double =
        m.p0 - 10 * m.n * log10(distanceMeters(fx, fy, tx, ty, cellMeters))

    fun analyze(rooms: List<SurveyRoom>, gridW: Int, gridH: Int, cellMeters: Double): PlacementResult? {
        if (rooms.isEmpty()) return null
        val router = rooms.firstOrNull { it.hasRouter } ?: return null
        val model = fitModel(rooms, router.x, router.y, cellMeters)

        fun signalAt(room: SurveyRoom, sx: Int, sy: Int): Double = predict(model, sx, sy, room.x, room.y, cellMeters)

        // Use real measurements for the current placement where we have them.
        val currentSignals = rooms.map { it.avgRssi ?: signalAt(it, router.x, router.y) }
        val currentWorst = currentSignals.minOrNull()

        var bestRouter: Spot? = null
        for (x in 0 until gridW) for (y in 0 until gridH) {
            val sig = rooms.map { signalAt(it, x, y) }
            val spot = Spot(x, y, nearest(rooms, x, y), sig.min(), sig.count { it >= GOOD_BACKHAUL })
            if (bestRouter == null || better(spot, bestRouter)) bestRouter = spot
        }

        val needsAp = currentSignals.any { it < -72 }
        var bestAp: Spot? = null
        if (needsAp) {
            for (x in 0 until gridW) for (y in 0 until gridH) {
                val backhaul = predict(model, router.x, router.y, x, y, cellMeters)
                if (backhaul < GOOD_BACKHAUL - 3) continue   // AP must hear the router well
                val sig = rooms.mapIndexed { i, r -> max(currentSignals[i], signalAt(r, x, y)) }
                val spot = Spot(x, y, nearest(rooms, x, y), sig.min(), sig.count { it >= GOOD_BACKHAUL })
                if (bestAp == null || better(spot, bestAp)) bestAp = spot
            }
        }
        val dead = rooms.filterIndexed { i, _ -> currentSignals[i] < -82 }
        val weak = rooms.filterIndexed { i, _ -> currentSignals[i] in -82.0..-72.0 }
        return PlacementResult(model, bestRouter, currentWorst, bestAp, needsAp, dead, weak)
    }

    private fun better(a: Spot, b: Spot): Boolean =
        a.goodRooms > b.goodRooms || (a.goodRooms == b.goodRooms && a.worstRssi > b.worstRssi + 0.01)

    private fun nearest(rooms: List<SurveyRoom>, x: Int, y: Int): SurveyRoom? =
        rooms.minByOrNull { (it.x - x) * (it.x - x) + (it.y - y) * (it.y - y) }
}

/* ---------------------------- Device type guess ---------------------------- */

enum class DeviceType { ROUTER, PHONE, COMPUTER, TV, PRINTER, SPEAKER, CAMERA, CONSOLE, IOT, UNKNOWN }

object DeviceClassifier {
    fun guess(
        name: String?,
        vendor: String?,
        services: Set<String>,
        openPorts: Set<Int>,
        isGateway: Boolean
    ): DeviceType {
        if (isGateway) return DeviceType.ROUTER
        val n = (name ?: "").lowercase()
        val v = (vendor ?: "").lowercase()
        val s = services.joinToString(" ").lowercase()
        fun any(text: String, vararg keys: String) = keys.any { text.contains(it) }
        return when {
            any(s, "_ipp", "_printer", "_pdl-datastream") || 9100 in openPorts || any(n, "printer", "epson", "canon", "laserjet") -> DeviceType.PRINTER
            any(s, "_googlecast", "_androidtvremote", "_amzn-wplay", "_airplay") || any(n, "tv", "chromecast", "bravia", "roku", "firetv", "shield") -> DeviceType.TV
            any(s, "_spotify-connect", "_raop") || any(n, "echo", "speaker", "sonos", "homepod", "nest") -> DeviceType.SPEAKER
            554 in openPorts || any(n, "cam", "ipc", "dvr", "nvr", "hikvision", "dahua", "ezviz") || any(v, "hikvision", "dahua") -> DeviceType.CAMERA
            any(n, "playstation", "ps4", "ps5", "xbox", "nintendo", "switch") || any(v, "sony interactive", "nintendo") -> DeviceType.CONSOLE
            62078 in openPorts || any(n, "iphone", "ipad", "android", "galaxy", "redmi", "xiaomi", "oppo", "realme", "vivo", "huawei", "honor", "pixel", "phone", "infinix", "tecno") -> DeviceType.PHONE
            445 in openPorts || 139 in openPorts || 22 in openPorts || any(s, "_smb", "_workstation", "_companion-link") ||
                any(n, "desktop", "laptop", "pc", "macbook", "imac", "dell", "lenovo", "hp-", "asus", "acer") -> DeviceType.COMPUTER
            any(s, "_hap", "_homekit") || any(n, "esp", "tuya", "sonoff", "shelly", "smart", "plug", "bulb") || any(v, "espressif", "tuya") -> DeviceType.IOT
            else -> DeviceType.UNKNOWN
        }
    }
}

/** Plain verdicts for a speed test, so the screen can say what the numbers mean in everyday terms. */
enum class SpeedGrade { EXCELLENT, GOOD, WEAK }

object SpeedVerdict {
    /** Download in Mbps: 4K streaming needs about 15-25 Mbps per screen, HD about 5. */
    fun download(mbps: Double): SpeedGrade = when {
        mbps >= 40 -> SpeedGrade.EXCELLENT
        mbps >= 15 -> SpeedGrade.GOOD
        else -> SpeedGrade.WEAK
    }

    /** Upload in Mbps: video calls need about 2-4, sending big videos wants 20+. */
    fun upload(mbps: Double): SpeedGrade = when {
        mbps >= 20 -> SpeedGrade.EXCELLENT
        mbps >= 5 -> SpeedGrade.GOOD
        else -> SpeedGrade.WEAK
    }

    /** Ping in ms: under 30 is fine for online games, under 80 is fine for calls. */
    fun ping(ms: Double): SpeedGrade = when {
        ms <= 30 -> SpeedGrade.EXCELLENT
        ms <= 80 -> SpeedGrade.GOOD
        else -> SpeedGrade.WEAK
    }

    /** Gauge marks spaced evenly so slow and fast lines both read well (like common speed test apps). */
    val marks = listOf(0.0, 5.0, 10.0, 25.0, 50.0, 100.0, 250.0, 500.0, 1000.0)

    /** Position 0..1 on the gauge for a speed, using the uneven marks above. */
    fun position(mbps: Double): Double {
        if (mbps <= 0) return 0.0
        if (mbps >= marks.last()) return 1.0
        val i = marks.indexOfLast { it <= mbps }
        val a = marks[i]; val b = marks[i + 1]
        return (i + (mbps - a) / (b - a)) / (marks.size - 1)
    }
}
