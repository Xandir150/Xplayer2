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

    /** A film past its first window, which says nothing. */
    private fun film(remembered: Memory = Memory()) = Film(PictureLoad(remembered)).also { it.window() }

    private val full = 1f
    private val middle = PictureLoad.SCALES[1]
    private val small = PictureLoad.SCALES[2]
    private val wait = PictureLoad.PROBE_AFTER
    private val trial = PictureLoad.PROBE_TRIAL

    @Test
    fun `a device that keeps up stays at full size`() {
        val film = film()
        assertEquals(0, film.windows(1000, lost = 3))
        assertEquals(full, film.load.scale)
        assertEquals(Memory(), film.load.memory)
    }

    @Test
    fun `one bad window is not enough, two in a row are`() {
        val film = film()
        assertFalse(film.window(lost = 14))
        assertFalse(film.window())
        assertFalse(film.window())
        assertFalse(film.window(lost = 14))
        assertTrue(film.window(lost = 14))
        assertEquals(middle, film.load.scale)
    }

    @Test
    fun `losses in every other window count too`() {
        val film = film()
        val changed = (1..3).count { film.window(lost = 14).also { film.window() } }
        assertEquals(1, changed)
        assertEquals(middle, film.load.scale)
    }

    @Test
    fun `a cause that passes is not remembered and the size comes back`() {
        val film = film()
        film.windows(2, lost = 14)
        assertEquals(Memory(), film.load.memory)
        film.window() // the change itself
        assertEquals(0, film.windows(wait - 1))
        assertEquals(1, film.windows(1))
        assertEquals(full, film.load.scale)
        film.window()
        assertEquals(0, film.windows(trial))
        assertEquals(Memory(), film.load.memory)
    }

    /** From full size: two bad windows, a calm wait, and a try that fails. */
    private fun Film.proveMiddle() {
        windows(2, lost = 14)
        window()
        windows(wait)
        window(lost = 14)
        windows(2, lost = 14)
    }

    @Test
    fun `a size is remembered once a try to leave it failed`() {
        val film = film()
        film.proveMiddle()
        assertEquals(middle, film.load.scale)
        assertEquals(Memory(1, 1), film.load.memory)
    }

    @Test
    fun `the next film starts at the remembered size`() {
        assertEquals(middle, PictureLoad(Memory(1, 1)).scale)
        assertEquals(small, PictureLoad(Memory(7, 1)).scale)
        assertEquals(full, PictureLoad(Memory(-1, -1, -1)).scale)
    }

    @Test
    fun `still losing, it takes the next step`() {
        val film = film()
        film.windows(2, lost = 30)
        film.window()
        assertEquals(1, film.windows(2, lost = 14))
        assertEquals(small, film.load.scale)
    }

    @Test
    fun `if the smallest size loses too, the size is not what is wrong`() {
        val film = film()
        film.windows(9, lost = 30)
        assertEquals(full, film.load.scale)
        assertEquals(0, film.windows(50, lost = 30))
        assertEquals(Memory(gaveUp = 1), film.load.memory)
    }

    @Test
    fun `after giving up twice it does not try again`() {
        val first = film()
        first.windows(9, lost = 30)
        val second = film(first.load.memory)
        assertEquals(3, second.windows(9, lost = 30))
        assertEquals(Memory(gaveUp = 2), second.load.memory)
        assertEquals(0, film(second.load.memory).windows(50, lost = 30))
    }

    @Test
    fun `a passing burst does not erase a proven size`() {
        val film = film(Memory(2, 1))
        film.windows(2, lost = 30)
        assertEquals(small, film.load.scale)
        assertEquals(Memory(2, 1), film.load.memory)
    }

    @Test
    fun `after a burst at a proven size a larger one is still tried`() {
        val film = film(Memory(1, 1))
        film.windows(4, lost = 30) // down to the smallest
        film.window()
        film.windows(2, lost = 30) // gives up: back to the proven size
        assertEquals(middle, film.load.scale)
        film.window()
        assertEquals(1, film.windows(2 * wait))
        assertEquals(full, film.load.scale)
    }

    @Test
    fun `keeping up at full size forgets an earlier giving up`() {
        val film = film(Memory(gaveUp = 1))
        film.windows(wait)
        assertEquals(Memory(), film.load.memory)
    }

    @Test
    fun `a size nothing proved is not remembered when a try from a smaller one holds`() {
        val film = film()
        film.windows(2, lost = 30)
        film.window()
        film.windows(2, lost = 30)
        film.window()
        assertEquals(small, film.load.scale)
        film.windows(wait)
        assertEquals(middle, film.load.scale)
        film.window()
        film.windows(trial)
        assertEquals(Memory(), film.load.memory)
    }

    @Test
    fun `after the last try a passing burst is still undone`() {
        val film = film(Memory(1, PictureLoad.MAX_PROBES))
        film.windows(2, lost = 30)
        assertEquals(small, film.load.scale)
        film.window()
        assertEquals(1, film.windows(wait))
        assertEquals(middle, film.load.scale)
        film.window()
        assertEquals(0, film.windows(100 * wait))
        assertEquals(Memory(1, PictureLoad.MAX_PROBES), film.load.memory)
    }

    @Test
    fun `a larger size that holds is kept`() {
        val film = film(Memory(1, 1))
        assertEquals(0, film.windows(2 * wait - 1))
        assertEquals(1, film.windows(1))
        assertEquals(full, film.load.scale)
        film.window()
        film.windows(trial - 1)
        assertEquals(Memory(1, 1), film.load.memory)
        film.window()
        assertEquals(Memory(), film.load.memory)
    }

    @Test
    fun `each failed try doubles the wait, and the third is the last`() {
        val film = film()
        film.proveMiddle()
        film.window()
        for (failed in 1 until PictureLoad.MAX_PROBES) {
            val calm = wait shl failed
            assertEquals("try ${failed + 1} came early", 0, film.windows(calm - 1))
            assertEquals("try ${failed + 1} did not come", 1, film.windows(1))
            assertEquals(full, film.load.scale)
            film.window()
            assertEquals(1, film.windows(2, lost = 14))
            assertEquals(Memory(1, failed + 1), film.load.memory)
            film.window()
        }
        assertEquals(0, film.windows(100 * wait))
        assertEquals(middle, film.load.scale)
    }

    @Test
    fun `a pause during a try does not pass it`() {
        val film = film(Memory(1, 1))
        film.windows(2 * wait)
        assertEquals(full, film.load.scale)
        film.window()
        film.load.restart()
        repeat(20) { film.window(frames = 0) }
        film.window(ms = 60_000)
        film.windows(2)
        assertEquals(Memory(1, 1), film.load.memory)
        film.windows(2, lost = 14)
        assertEquals(Memory(1, 2), film.load.memory)
    }

    @Test
    fun `breaks say nothing`() {
        val film = film()
        repeat(10) {
            film.window(lost = 14, ms = 60_000) // the app slept
            film.window(lost = 0, frames = 0) // paused
            film.window(lost = 72) // nobody drew
            film.window(lost = 200, frames = 290) // fast forward: more than the screen shows
        }
        assertEquals(full, film.load.scale)
        assertEquals(1, film.windows(2, lost = 14))
    }

    @Test
    fun `a restart forgets a single bad window and leaves out the next`() {
        val film = film()
        film.window(lost = 14)
        film.load.restart()
        assertEquals(0, film.windows(3, lost = 14))
        assertTrue(film.window(lost = 14))
    }
}
