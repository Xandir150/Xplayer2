package com.teleteh.xplayer2.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PcDecoderRecoveryPolicyTest {

    private val policy = PcDecoderRecoveryPolicy()

    @Test
    fun `a single glitch is rebuilt at once and not reported`() {
        assertEquals(PcDecoderRecoveryPolicy.Step(delayMs = 0, report = false), policy.onFailure())
    }

    @Test
    fun `failures without a picture back off and are then reported`() {
        val steps = List(5) { policy.onFailure() }

        assertEquals(listOf(0L, 250L, 500L, 1000L, 2000L), steps.map { it.delayMs })
        assertEquals(listOf(false, false, false, true, true), steps.map { it.report })
    }

    @Test
    fun `the back-off stops growing and never overflows`() {
        repeat(200) { policy.onFailure() }

        val step = policy.onFailure()
        assertEquals(PcDecoderRecoveryPolicy.MAX_BACKOFF_MS, step.delayMs)
        assertTrue(step.report)
    }

    @Test
    fun `a rendered frame makes the next failure a fresh glitch`() {
        repeat(6) { policy.onFailure() }
        policy.reset()

        val step = policy.onFailure()
        assertEquals(0L, step.delayMs)
        assertFalse(step.report)
    }
}
