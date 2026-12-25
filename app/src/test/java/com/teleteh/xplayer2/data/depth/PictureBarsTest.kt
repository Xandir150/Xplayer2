package com.teleteh.xplayer2.data.depth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class PictureBarsTest {
    private val size = 256
    private val black = 0xFF101010.toInt()

    /** A picture between bars of so many lines, with something else drawn over it. */
    private fun frame(above: Int, below: Int = above, sides: Int = 0, level: Int = 120, draw: (Int, Int) -> Int? = { _, _ -> null }) =
        IntArray(size * size) {
            val x = it % size
            val y = it / size
            draw(x, y) ?: if (y < above || y >= size - below || x < sides || x >= size - sides) black
            else (0xFF shl 24) or (level * 0x010101)
        }

    private fun PictureBars.see(frame: IntArray, times: Int): DepthRect {
        repeat(times) { add(frame, size) }
        return rect
    }

    @Test fun `bars are cut after several frames and not before`() {
        val bars = PictureBars()
        assertEquals(DepthRect.FULL, bars.see(frame(33), 3))
        assertEquals(DepthRect(0f, 33 / 256f, 1f, 190 / 256f), bars.see(frame(33), 1))
    }

    @Test fun `bars at the sides are cut`() =
        assertEquals(DepthRect(32 / 256f, 0f, 192 / 256f, 1f), PictureBars().see(frame(0, sides = 32), 4))

    @Test fun `a picture without bars stays whole`() = assertEquals(DepthRect.FULL, PictureBars().see(frame(0), 20))

    @Test fun `a line of black at the edge is not worth a cut`() =
        assertEquals(DepthRect.FULL, PictureBars().see(frame(2), 20))

    @Test fun `a subtitle in the lower bar changes nothing`() {
        val bars = PictureBars()
        val cut = bars.see(frame(33), 4)
        // Two long lines, the lower one near the edge.
        val titled = frame(33) { x, y -> if ((y in 228..237 || y in 241..250) && x in 40..215) -1 else null }
        assertEquals(cut, bars.see(titled, 100))
        assertEquals("nor before the bars are known", DepthRect.FULL, PictureBars().see(titled, 100))
    }

    @Test fun `a black screen and a dark scene that fades out change nothing`() {
        val bars = PictureBars()
        assertEquals(DepthRect.FULL, bars.see(frame(0, level = 0), 100))
        // Light in the middle, less and less of it towards the edges.
        val scene = frame(0) { x, y -> if (kotlin.math.hypot(x - 128.0, y - 128.0) < 90) null else black }
        assertEquals(DepthRect.FULL, bars.see(scene, 100))
    }

    @Test fun `the picture is taken back soon when it fills the frame`() {
        val bars = PictureBars()
        bars.see(frame(33), 4)
        assertNotEquals(DepthRect.FULL, bars.see(frame(0), 1))
        assertEquals(DepthRect.FULL, bars.see(frame(0), 1))
    }

    @Test fun `each wrong cut makes the next one slower`() {
        val bars = PictureBars()
        bars.see(frame(33), 4)
        bars.see(frame(0), 2)
        assertEquals(DepthRect.FULL, bars.see(frame(33), 7))
        assertNotEquals(DepthRect.FULL, bars.see(frame(33), 1))
        bars.reset()
        assertEquals(DepthRect.FULL, bars.rect)
        assertNotEquals(DepthRect.FULL, bars.see(frame(33), 4))
    }

    @Test fun `a measurement that wavers by a line does not move the picture`() {
        val bars = PictureBars()
        val cut = bars.see(frame(33), 4)
        repeat(50) { assertEquals(cut, bars.add(frame(32 + it % 3), size)) }
    }

    @Test fun `the picture is taken back when it reaches only one edge of the frame`() {
        val bars = PictureBars()
        bars.see(frame(33), 4)
        assertEquals(DepthRect.FULL, bars.see(frame(20, below = 0), 2))
    }

    @Test fun `a lower picture than before is taken as it is`() {
        val bars = PictureBars()
        bars.see(frame(33), 4)
        assertEquals(DepthRect(0f, 12 / 256f, 1f, 232 / 256f), bars.see(frame(12), 2))
    }

    @Test fun `one dark side does not hide the bars above and below`() {
        val scene = frame(33) { x, _ -> if (x < 60) black else null }
        assertEquals(DepthRect(0f, 33 / 256f, 1f, 190 / 256f), PictureBars().see(scene, 4))
    }

    @Test fun `frames far apart do not add up to a cut`() {
        val bars = PictureBars()
        val untold = frame(60, below = 20)
        repeat(10) {
            assertEquals(DepthRect.FULL, bars.see(frame(33), 3))
            assertEquals(DepthRect.FULL, bars.see(untold, 6))
        }
    }

    @Test fun `bars about as thin as can be told do not flicker`() {
        val bars = PictureBars()
        val rects = (0 until 200).map { bars.see(frame(4 + it % 4), 1) }.distinct()
        assertEquals(rects.toString(), true, rects.size <= 2)
    }

    @Test fun `a cut that held for long is made quickly again`() {
        val bars = PictureBars()
        repeat(3) {
            bars.see(frame(33), 32)
            bars.see(frame(0), 2)
        }
        assertEquals(DepthRect.FULL, bars.see(frame(33), 10))
        bars.see(frame(33), 200)
        bars.see(frame(0), 2)
        assertNotEquals(DepthRect.FULL, bars.see(frame(33), 8))
    }
}
