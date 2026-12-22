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
    fun `one frame between failures does not stop the back-off`() {
        val steps = List(5) { i ->
            policy.onFrameRendered(nowMs = i * 10_000L)
            policy.onFailure()
        }

        assertEquals(listOf(0L, 250L, 500L, 1000L, 2000L), steps.map { it.delayMs })
        assertTrue(steps.last().report)
    }

    @Test
    fun `steady rendering makes the next failure a fresh glitch`() {
        repeat(6) { policy.onFailure() }
        policy.onFrameRendered(nowMs = 1_000)
        policy.onFrameRendered(nowMs = 1_000 + PcDecoderRecoveryPolicy.STEADY_MS)

        val step = policy.onFailure()
        assertEquals(0L, step.delayMs)
        assertFalse(step.report)
    }

    @Test
    fun `rendering just short of steady keeps the count`() {
        repeat(2) { policy.onFailure() }
        policy.onFrameRendered(nowMs = 1_000)
        policy.onFrameRendered(nowMs = 999 + PcDecoderRecoveryPolicy.STEADY_MS)

        assertEquals(500L, policy.onFailure().delayMs)
    }

    @Test
    fun `a new surface or format makes the next failure a fresh glitch`() {
        repeat(6) { policy.onFailure() }
        policy.reset()

        val step = policy.onFailure()
        assertEquals(0L, step.delayMs)
        assertFalse(step.report)
    }
}
