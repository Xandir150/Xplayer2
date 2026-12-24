package com.teleteh.xplayer2.player

import com.teleteh.xplayer2.player.PictureLoad.Memory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PictureLoadTest {
    /** A film of 24 pictures a second on a screen of 90 Hz, watched window by window. */
    private class Film(val load: PictureLoad) {
        private var now = 0L
        private var released = 0
        private var drawn = 0

        init {
            load.sample(now, released, drawn, 90f)
        }

        /** One window with [lost] of its 72 frames. True if the size changed. */
        fun window(lost: Int = 0, frames: Int = 72, ms: Long = PictureLoad.WINDOW_MS, hz: Float = 90f): Boolean {
            now += ms
            released += frames
            drawn += (frames - lost).coerceAtLeast(0)
            return load.sample(now, released, drawn, hz)
        }

        fun windows(count: Int, lost: Int = 0): Int = (1..count).count { window(lost) }
    }

    private fun film(remembered: Memory = Memory(0, 0)) = Film(PictureLoad(remembered)).also { it.window() }

    private val full = 1f
    private val middle = PictureLoad.SCALES[1]
    private val small = PictureLoad.SCALES[2]
    private val windowsBeforeProbe = (PictureLoad.PROBE_AFTER_MS / PictureLoad.WINDOW_MS).toInt()
    private val windowsOfTrial = (PictureLoad.PROBE_TRIAL_MS / PictureLoad.WINDOW_MS).toInt()

    @Test
    fun `a device that keeps up stays at full size`() {
        val film = film()
        assertEquals(0, film.windows(1000, lost = 3))
        assertEquals(full, film.load.scale)
        assertEquals(Memory(0, 0), film.load.memory)
    }

    @Test
    fun `one bad window is not enough, two in a row are`() {
        val film = film()
        assertFalse(film.window(lost = 14))
        assertFalse(film.window())
        assertFalse(film.window(lost = 14))
        assertTrue(film.window(lost = 14))
        assertEquals(middle, film.load.scale)
    }

    @Test
    fun `the step is remembered once it has helped`() {
        val film = film()
        film.windows(2, lost = 14)
        assertEquals(Memory(0, 0), film.load.memory)
        film.window(lost = 14) // the change itself
        film.window()
        assertEquals(Memory(1, 0), film.load.memory)
    }

    @Test
    fun `still losing, it takes the next step`() {
        val film = film()
        film.windows(2, lost = 30)
        assertEquals(1, film.windows(3, lost = 14))
        assertEquals(small, film.load.scale)
        film.windows(2)
        assertEquals(Memory(2, 0), film.load.memory)
    }

    @Test
    fun `if the smallest size loses too, the size is not what is wrong`() {
        val film = film()
        film.windows(8, lost = 30)
        assertEquals(full, film.load.scale)
        assertEquals(0, film.windows(50, lost = 30))
        assertEquals(Memory(0, 0), film.load.memory)
    }

    @Test
    fun `the next film starts at the remembered size`() {
        assertEquals(middle, PictureLoad(Memory(1, 0)).scale)
        assertEquals(small, PictureLoad(Memory(7, 0)).scale)
        assertEquals(full, PictureLoad(Memory(-1, -1)).scale)
    }

    @Test
    fun `after a calm while it tries a larger size, and keeps it if that holds`() {
        val film = film(Memory(1, 1))
        assertEquals(0, film.windows(2 * windowsBeforeProbe - 1))
        assertEquals(1, film.windows(2))
        assertEquals(full, film.load.scale)
        assertEquals(Memory(1, 1), film.load.memory)
        film.windows(windowsOfTrial + 1)
        assertEquals(Memory(0, 0), film.load.memory)
    }

    @Test
    fun `each failed try doubles the wait, and the third is the last`() {
        val film = film(Memory(1, 0))
        for (failed in 0 until PictureLoad.MAX_PROBES) {
            val wait = windowsBeforeProbe shl failed
            assertEquals("try ${failed + 1} came early", 0, film.windows(wait - 1))
            assertEquals("try ${failed + 1} did not come", 1, film.windows(3))
            assertEquals(full, film.load.scale)
            film.windows(3, lost = 14)
            assertEquals(middle, film.load.scale)
            assertEquals(Memory(1, failed + 1), film.load.memory)
        }
        assertEquals(0, film.windows(100 * windowsBeforeProbe))
    }

    @Test
    fun `breaks say nothing`() {
        val film = film()
        repeat(10) {
            film.window(lost = 14)
            film.window(lost = 14, ms = 60_000) // the app slept
            film.window(lost = 14)
            film.window(lost = 0, frames = 0) // paused
            film.window(lost = 14)
            film.window(lost = 72) // nobody drew
            film.window(lost = 14)
            film.window(lost = 200, frames = 290) // fast forward: more than the screen shows
        }
        assertEquals(full, film.load.scale)
    }

    @Test
    fun `after a restart the first window is left out`() {
        val film = film()
        film.window(lost = 14)
        film.load.restart()
        assertEquals(0, film.windows(3, lost = 14))
        assertTrue(film.window(lost = 14))
    }
}
