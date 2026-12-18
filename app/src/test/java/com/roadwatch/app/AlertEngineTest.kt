package com.roadwatch.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AlertEngineTest {
    private fun car(x: Float, score: Float = 0.8f) = Detection("car", score, Box(x, 0.2f, x + 0.2f, 0.8f))

    @Test fun requiresConsecutiveFrames() {
        val e = AlertEngine(confirmFrames = 2, cooldownMs = 60_000, stationaryMs = 0)
        assertTrue(e.onFrame(listOf(car(0.1f)), 0) is Decision.Pending)
        assertTrue(e.onFrame(listOf(car(0.3f)), 1000) is Decision.Alert)
    }

    @Test fun gapResetsConfirmation() {
        val e = AlertEngine(2, 60_000, 0)
        e.onFrame(listOf(car(0.1f)), 0)
        assertEquals(Decision.Clear, e.onFrame(emptyList(), 1000))
        assertTrue(e.onFrame(listOf(car(0.1f)), 2000) is Decision.Pending)
    }

    @Test fun cooldownBlocksSecondAlert() {
        val e = AlertEngine(1, 60_000, 0)
        assertTrue(e.onFrame(listOf(car(0.1f)), 0) is Decision.Alert)
        assertTrue(e.onFrame(listOf(car(0.1f)), 30_000) is Decision.Cooldown)
        assertTrue(e.onFrame(listOf(car(0.1f)), 61_000) is Decision.Alert)
    }

    @Test fun parkedCarBecomesStationary() {
        val e = AlertEngine(1, 0, stationaryMs = 20_000)
        var last = emptyList<Detection>()
        for (t in 0..25 step 1) last = e.classifyStationary(listOf(car(0.4f)), t * 1000L)
        assertTrue(last.single().stationary)
        assertEquals(Decision.Clear, e.onFrame(last, 26_000))
    }

    @Test fun movingCarIsNotStationary() {
        val e = AlertEngine(1, 0, stationaryMs = 5_000)
        var last = emptyList<Detection>()
        for (t in 0..9) last = e.classifyStationary(listOf(car(t * 0.08f)), t * 1000L)
        assertTrue(!last.single().stationary)
    }
}
