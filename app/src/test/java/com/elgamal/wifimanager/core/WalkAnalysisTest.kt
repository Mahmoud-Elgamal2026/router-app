package com.elgamal.wifimanager.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WalkAnalysisTest {
    private val routerMac = "AA:11:22:33:44:01"
    private val apMac = "BB:55:66:77:88:01"
    private val r = WalkAnalysis.sourceKey(routerMac)!!
    private val a = WalkAnalysis.sourceKey(apMac)!!

    /** Walk straight ahead from the router, 0.5 m per sample; router fades 4 dB per meter. */
    private fun straight(meters: Int, ap: Boolean): List<WalkSample> = (0..meters * 2).map { i ->
        val y = i * 0.5
        val routerRssi = (-38 - 4 * y).toInt()
        val apRssi = if (ap) (-40 - 4 * kotlin.math.abs(y - 14)).toInt() else null
        val useAp = apRssi != null && apRssi > routerRssi
        val heard = if (i % 4 == 0) buildMap { put(r, routerRssi); apRssi?.let { put(a, it) } } else emptyMap()
        WalkSample(0.2, y, i * 1000L, if (useAp) apRssi else routerRssi, if (useAp) a else r, heard)
    }

    @Test fun directions() {
        assertEquals(Direction.FRONT, WalkAnalysis.direction(0.0, 5.0))
        assertEquals(Direction.BACK, WalkAnalysis.direction(0.0, -5.0))
        assertEquals(Direction.RIGHT, WalkAnalysis.direction(5.0, 0.0))
        assertEquals(Direction.LEFT, WalkAnalysis.direction(-5.0, 0.0))
        assertEquals(Direction.FRONT_RIGHT, WalkAnalysis.direction(4.0, 4.0))
        assertEquals(Direction.HERE, WalkAnalysis.direction(0.5, 0.5))
    }

    @Test fun routerOnlySuggestsAnApTowardTheWeakEnd() {
        val v = WalkAnalysis.verdict(straight(14, ap = false))
        assertTrue(v.weakPct > 0)
        assertEquals(Direction.FRONT, v.weakZones.first().center.direction)
        val spot = assertNotNullAndGet(v.newApSpot)
        assertEquals(Direction.FRONT, spot.direction)
        assertTrue("spot ${spot.meters} m must still have strong router signal", spot.meters in 3..8)
        assertTrue(v.apAdvice.isEmpty())
    }

    @Test fun apFarFromRouterHasWeakBackhaul() {
        val s = straight(16, ap = true)
        val src = WalkAnalysis.sources(s)
        assertEquals(r, src.first { it.isRouter }.key)
        val ap = src.first { !it.isRouter }
        assertEquals(1, ap.index)
        val v = WalkAnalysis.verdict(s)
        val adv = v.apAdvice.single()
        assertTrue(adv.backhaulWeak)
        val move = assertNotNullAndGet(adv.moveTo)
        assertTrue("move closer to the router, got ${move.meters}", move.meters < 14)
        assertNull(v.newApSpot)
    }

    @Test fun scanGroupingKeepsOwnNetworks() {
        val aps = listOf(
            AccessPoint("WE_E62C40", routerMac, 2437, -45),
            AccessPoint("WE_E62C40", "AA:11:22:33:44:05", 5180, -52),
            AccessPoint("WE_E62C40_EXT", apMac, 2412, -60),
            AccessPoint("Neighbour", "CC:00:00:00:00:01", 2412, -40)
        )
        val h = WalkAnalysis.heardFromScan(aps, setOf("WE_E62C40"))
        assertEquals(mapOf(r to -45, a to -60), h)
    }

    @Test fun shortWalkIsFlagged() {
        val v = WalkAnalysis.verdict(straight(2, ap = false))
        assertTrue(v.tooShort)
        assertNull(v.routerMove)
    }

    @Test fun peakDetectorCountsSteps() {
        val d = WalkAnalysis.PeakStepDetector()
        var steps = 0
        for (i in 0 until 500) {
            val t = i * 20L
            val m = 9.81 + 3.5 * kotlin.math.sin(2 * Math.PI * t / 550.0)
            if (d.onSample(m, t)) steps++
        }
        assertTrue("steps=$steps", steps in 16..20)
    }

    private fun <T> assertNotNullAndGet(v: T?): T { assertNotNull(v); return v!! }
}

class FloorPlannerTest {
    private fun walk(vararg pts: Pair<Double, Double>, rssi: Int = -60): List<WalkSample> {
        val out = ArrayList<WalkSample>()
        var t = 0L
        for (i in 0 until pts.size - 1) {
            val (ax, ay) = pts[i]; val (bx, by) = pts[i + 1]
            val n = (kotlin.math.hypot(bx - ax, by - ay) / 0.7).toInt().coerceAtLeast(1)
            for (k in 0 until n) { val f = k.toDouble() / n; out.add(WalkSample(ax + (bx - ax) * f, ay + (by - ay) * f, t++ * 500, rssi, "r")) }
        }
        out.add(WalkSample(pts.last().first, pts.last().second, t * 500, rssi, "r"))
        return out
    }

    @org.junit.Test fun twoRoomsJoinedByCorridor() {
        // loop around room A near the start, walk 7 m down a corridor, loop around room B, walk back
        val a = walk(0.0 to 0.0, 2.0 to 0.0, 2.0 to 2.0, 0.0 to 2.0, 0.0 to 0.0, 1.5 to 1.0)
        val corridor = walk(1.5 to 1.0, 1.5 to 8.0)
        val b = walk(1.5 to 8.0, 3.0 to 8.0, 3.0 to 10.0, 0.5 to 10.0, 0.5 to 8.5, 2.0 to 9.0)
        val back = walk(2.0 to 9.0, 1.5 to 1.0)
        val plan = FloorPlanner.plan(a + corridor + b + back)
        org.junit.Assert.assertEquals(2, plan.rooms.size)
        val first = plan.rooms.first { it.index == 1 }
        org.junit.Assert.assertTrue(first.contains(0.0, 0.0))
        org.junit.Assert.assertTrue(plan.rooms.first { it.index == 2 }.contains(2.0, 9.0))
        org.junit.Assert.assertEquals(listOf(0 to 1), plan.links)
    }

    @org.junit.Test fun weakRoomIsWeak() {
        val near = walk(0.0 to 0.0, 2.0 to 0.0, 2.0 to 2.0, 0.0 to 2.0, 0.0 to 0.0, rssi = -55)
        val far = walk(0.0 to 0.0, 0.0 to 9.0, 2.0 to 9.0, 2.0 to 11.0, 0.0 to 11.0, 0.0 to 9.0, rssi = -82)
        val plan = FloorPlanner.plan(near + far)
        val farRoom = plan.rooms.first { it.contains(1.0, 10.0) }
        org.junit.Assert.assertEquals(Strength.WEAK, farRoom.strength)
        org.junit.Assert.assertEquals(Strength.STRONG, plan.rooms.first { it.contains(1.0, 1.0) }.strength)
    }

    @org.junit.Test fun shortWalkStillGivesOneRoom() {
        val plan = FloorPlanner.plan(walk(0.0 to 0.0, 1.0 to 0.0))
        org.junit.Assert.assertEquals(1, plan.rooms.size)
        org.junit.Assert.assertTrue(FloorPlanner.plan(emptyList()).rooms.isEmpty())
    }
}

class SourceIpAndCompareTest {
    @org.junit.Test fun matchesApByMac() {
        val key = WalkAnalysis.sourceKey("A2:11:22:33:44:5F")!!
        val c = listOf("192.168.1.20" to "aa:bb:cc:dd:ee:ff", "192.168.1.7" to "a0:11:22:33:44:58")
        org.junit.Assert.assertEquals("192.168.1.7", SourceIp.match(key, c))
        // last octet carried over into the next one
        org.junit.Assert.assertEquals("192.168.1.9", SourceIp.match(WalkAnalysis.sourceKey("00:11:22:33:45:01")!!, listOf("192.168.1.9" to "00:11:22:33:44:ff")))
        org.junit.Assert.assertNull(SourceIp.match(key, listOf("192.168.1.20" to "aa:bb:cc:dd:ee:ff")))
    }

    private fun line(rssi: Int, extra: Map<String, Int> = emptyMap()) = (0 until 30).map { i -> WalkSample(0.0, i * 0.5, i * 500L, rssi, "r", extra) }

    @org.junit.Test fun betterWorseSame() {
        org.junit.Assert.assertEquals(CompareVerdict.BETTER, ScanComparer.compare(line(-80), line(-60), listOf("r")).verdict)
        org.junit.Assert.assertEquals(CompareVerdict.WORSE, ScanComparer.compare(line(-60), line(-80), listOf("r")).verdict)
        org.junit.Assert.assertEquals(CompareVerdict.SAME, ScanComparer.compare(line(-62), line(-61), listOf("r")).verdict)
        val c = ScanComparer.compare(line(-80, mapOf("a" to -70)), line(-60, mapOf("a" to -55)), listOf("r", "a"))
        org.junit.Assert.assertEquals(SourceChange("a", -70, -55), c.sources[1])
        org.junit.Assert.assertEquals(Strength.WEAK, c.rooms.first().old)
        org.junit.Assert.assertEquals(Strength.STRONG, c.rooms.first().room.strength)
    }
}
