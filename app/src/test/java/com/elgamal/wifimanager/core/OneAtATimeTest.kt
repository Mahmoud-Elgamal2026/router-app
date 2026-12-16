package com.elgamal.wifimanager.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class OneAtATimeTest {
    private var now = 0L
    private val one = OneAtATime(60_000) { now }

    @Test fun secondTapWaitsWhileFirstRuns() {
        assertNotNull(one.tryStart()); now = 5_000
        assertNull(one.tryStart()); assertEquals(5L, one.runningSeconds())
    }

    @Test fun freeAgainWhenDoneHoweverItEnded() {
        val t = one.tryStart()!!; one.done(t)
        assertNotNull(one.tryStart())
    }

    @Test fun neverStuckEvenIfDoneNeverComes() {
        one.tryStart(); now = 60_000
        assertNotNull("lets go on its own after the limit", one.tryStart())
    }

    @Test fun oldCommandEndingLateDoesNotFreeTheNewOne() {
        val old = one.tryStart()!!; now = 61_000
        one.tryStart()!!; one.done(old)
        assertNull(one.tryStart())
    }
}
