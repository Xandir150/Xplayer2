package com.teleteh.xplayer2.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameTimingTest {
    private val now = 5_000_000_000L

    @Test fun `a frame released early waits for its moment`() {
        assertEquals(now + 42_000_000L, FrameTiming.presentAt(true, now + 42_000_000L, now))
    }

    @Test fun `a late frame and a redraw are shown in turn`() {
        assertEquals(FrameTiming.IN_TURN, FrameTiming.presentAt(true, now - 1, now))
        assertEquals(FrameTiming.IN_TURN, FrameTiming.presentAt(false, now + 42_000_000L, now))
    }

    /** Whether the frame waits [refreshes] before its moment, as the player places it. */
    private fun waits(hz: Int, refreshes: Int, stepMs: Double, delayMs: Double = 1.0, tremor: Long = 0L): Boolean {
        val period = 1_000_000_000L / hz
        return FrameTiming.tooEarly(
            now + refreshes * period + period / 5 + tremor, (stepMs * 1e6).toLong(), now, period, (delayMs * 1e6).toLong()
        )
    }

    @Test fun `a frame waits for the refresh about 30 ms before its moment`() {
        // How many refreshes before its moment a frame of 24 fps is drawn.
        for ((hz, drawn, step) in listOf(Triple(60, 1, 33.4), Triple(90, 2, 33.4), Triple(120, 3, 41.7))) {
            for (tremor in listOf(-1_000_000L, 0L, 1_000_000L)) {
                assertFalse("$hz Hz", waits(hz, drawn, step, tremor = tremor))
                assertTrue("$hz Hz", waits(hz, drawn + 1, step, tremor = tremor))
            }
        }
    }

    @Test fun `a frame does not wait until the next one overwrites it`() {
        assertFalse(waits(60, 2, 16.7)) // 60 fps, and the shorter step of 50 fps
        assertTrue(waits(60, 2, 33.4)) // 30 fps
        assertFalse(waits(60, 2, 33.4, delayMs = 5.0)) // the same on a slow phone
        assertFalse(waits(72, 2, 27.8)) // 30 fps at 72 Hz has less room
        assertTrue(waits(72, 3, 27.8))
    }

    @Test fun `nothing waits without a refresh or at an odd distance`() {
        val period = 16_666_667L
        assertFalse(FrameTiming.tooEarly(now - 1, now, now, period, 0L))
        assertFalse(FrameTiming.tooEarly(now + 200_000_000L, now, now, period, 0L))
        assertFalse(FrameTiming.tooEarly(now + 45_000_000L, now, now, 0L, 0L))
    }

    @Test fun `one short step among long ones is remembered`() {
        val steps = FrameSteps()
        var moment = now
        repeat(12) { steps.shortest(moment); moment += 41_666_667L }
        assertEquals(41_666_667L, steps.shortest(moment))
        moment += 27_777_778L
        repeat(12) {
            assertEquals(27_777_778L, steps.shortest(moment))
            moment += 41_666_667L
        }
        assertEquals(41_666_667L, steps.shortest(moment))
    }

    @Test fun `a missed refresh does not change the period`() {
        assertEquals(11_111_111L, FrameTiming.period(11_111_111L, 0L))
        assertEquals(11_111_111L, FrameTiming.period(22_222_222L, 11_111_111L))
        assertEquals(11_111_111L, FrameTiming.period(now, 11_111_111L))
    }

    @Test fun `stamps of another clock are ignored`() {
        assertTrue(FrameTiming.isAhead(now + 100_000_000L, now))
        assertFalse(FrameTiming.isAhead(now + 100_000_001L, now))
        assertFalse(FrameTiming.isAhead(0L, now))
        assertFalse(FrameTiming.isAhead(Long.MAX_VALUE, now))
        assertFalse(FrameTiming.isAhead(Long.MIN_VALUE, now))
    }
}
