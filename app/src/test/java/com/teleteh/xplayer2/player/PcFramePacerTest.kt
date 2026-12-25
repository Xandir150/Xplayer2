package com.teleteh.xplayer2.player

import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PcFramePacerTest {
    private val pacer = PcFramePacer()
    private val step = 33_333L // µs

    /** Ready times in ns of [n] pictures whose way takes [way] ms, and the hold of each. */
    private fun run(n: Int, from: Int = 0, way: (Int) -> Double): List<Pair<Long, Long>> =
        (from until from + n).map { i ->
            val ready = i * step * 1_000L + (way(i) * 1e6).toLong() + 7_000_000_000L
            ready to pacer.hold(i * step, ready)
        }

    @Test fun `an even link is not held at all`() {
        assertTrue(run(200) { 20.0 }.all { it.second == 0L })
    }

    @Test fun `quick pictures wait for the slow ones and never long`() {
        val random = Random(1)
        val shown = run(600) { 20.0 + random.nextDouble() * 4 }.drop(60)
        // What the display gets is as even as a refresh needs, although the link was not.
        val phases = shown.mapIndexed { i, (ready, hold) -> ready + hold - (i + 60) * step * 1_000L }.sorted()
        assertTrue("${phases[phases.size * 19 / 20] - phases[0]}", phases[phases.size * 19 / 20] - phases[0] < 700_000L)
    }

    @Test fun `one long delay does not hold back the ones after it`() {
        val holds = run(200) { if (it == 100) 60.0 else 20.0 }.map { it.second }
        assertTrue(holds.all { it == 0L })
    }

    @Test fun `a way that became longer or shorter is soon the usual one`() {
        run(100) { 20.0 }
        assertTrue(run(100, 100) { 30.0 }.all { it.second == 0L })
        // Too much quicker for a wait to help.
        assertTrue(run(100, 200) { 15.0 }.all { it.second == 0L })
        val slightly = run(100, 300) { 12.0 }.map { it.second }
        assertTrue("$slightly", slightly.drop(54).all { it == 0L })
    }

    @Test fun `the pictures that catch up after a stall are not held back`() {
        for (fps in listOf(30, 60, 120)) {
            val pacer = PcFramePacer()
            val step = 1_000_000L / fps
            val random = Random(2)
            var free = 0L // the pictures go through one thread, so a wait delays the next one too
            var ready = 0L
            var worst = 0L
            for (i in 0 until fps * 10) {
                val made = i * step * 1_000L
                // Twice a second nothing gets through for 150 ms, then all of it at once.
                val sent = made % 500_000_000L
                val arrives = made + 20_000_000L + random.nextInt(3_000_000) + maxOf(0L, 150_000_000L - sent)
                ready = maxOf(arrives, ready + 200_000L)
                val taken = maxOf(ready, free)
                free = taken + pacer.hold(i * step, taken)
                if (i > fps) worst = maxOf(worst, free - ready)
            }
            assertTrue("$fps fps: ${worst / 1_000} µs", worst <= PcFramePacer.MAX_HOLD_NANOS + 1_000_000L)
        }
    }

    @Test fun `another clock starts anew`() {
        run(100) { 20.0 }
        assertEquals(0L, pacer.hold(5_000_000_000L, 1_000L))
        assertEquals(0L, pacer.hold(5_000_033_333L, 33_334_000L))
    }
}
