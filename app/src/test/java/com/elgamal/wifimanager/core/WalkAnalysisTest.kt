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
