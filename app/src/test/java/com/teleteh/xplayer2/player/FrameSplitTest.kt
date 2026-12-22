package com.teleteh.xplayer2.player

import org.junit.Assert.assertEquals
import org.junit.Test

class FrameSplitTest {

    /** What SurfaceTexture makes of a [size] line picture at line [top] of [buffer] lines, drawn upside down. */
    private fun cropped(size: Int, buffer: Int, top: Int = 0, edge: Float = 1f) = FloatArray(16).also {
        val span = (size - 2 * edge) / buffer
        val low = (top + edge) / buffer
        it[0] = 1f; it[10] = 1f; it[15] = 1f
        it[5] = -span
        it[13] = low + span
    }

    /** The buffer line that point [v] (0..1) of the part samples, computed as the shader does it. */
    private fun line(m: FloatArray, v: Float, size: Int, buffer: Int, scale: Float, part: Float): Float =
        ((m[5] * v + m[13]) * FrameSplit.scale(m, 1, size, scale) +
            FrameSplit.offset(m, 1, size, scale, part)) * buffer

    private fun assertHalves(m: FloatArray, size: Int, buffer: Int, top: Int, edge: Float) {
        val half = size / 2f
        // v = 1 is the top of the part, v = 0 its bottom: the matrix draws upside down.
        assertEquals(top + edge, line(m, 1f, size, buffer, 0.5f, 0f), 0.01f)
        assertEquals(top + half - edge, line(m, 0f, size, buffer, 0.5f, 0f), 0.01f)
        assertEquals(top + half + edge, line(m, 1f, size, buffer, 0.5f, 0.5f), 0.01f)
        assertEquals(top + size - edge, line(m, 0f, size, buffer, 0.5f, 0.5f), 0.01f)
    }

    @Test
    fun `without a crop nothing changes`() {
        val flip = FloatArray(16).also { it[0] = 1f; it[5] = -1f; it[13] = 1f; it[10] = 1f; it[15] = 1f }
        for (axis in 0..1) for (part in listOf(0f, 0.5f)) {
            assertEquals(0.5f, FrameSplit.scale(flip, axis, 1080, 0.5f), 1e-6f)
            assertEquals(part, FrameSplit.offset(flip, axis, 1080, 0.5f, part), 1e-6f)
        }
    }

    @Test
    fun `both eyes start at the same line of their half`() {
        assertHalves(cropped(1080, 1088), 1080, 1088, top = 0, edge = 1f)
        assertHalves(cropped(2160, 2176), 2160, 2176, top = 0, edge = 1f)
        assertHalves(cropped(1080, 1088, edge = 0.5f), 1080, 1088, top = 0, edge = 0.5f)
        assertHalves(cropped(1080, 1088, edge = 0f), 1080, 1088, top = 0, edge = 0f)
        assertHalves(cropped(1080, 1088, top = 4), 1080, 1088, top = 4, edge = 1f)
    }

    @Test
    fun `side by side halves are split in the middle of a cropped width`() {
        val m = FloatArray(16).also { it[0] = 1910f / 1920f; it[12] = 1f / 1920f; it[5] = -1f; it[13] = 1f }
        fun column(u: Float, part: Float) = ((m[0] * u + m[12]) * FrameSplit.scale(m, 0, 1912, 0.5f) +
            FrameSplit.offset(m, 0, 1912, 0.5f, part)) * 1920
        assertEquals(1f, column(0f, 0f), 0.01f)
        assertEquals(955f, column(1f, 0f), 0.01f)
        assertEquals(957f, column(0f, 0.5f), 0.01f)
        assertEquals(1911f, column(1f, 0.5f), 0.01f)
    }

    @Test
    fun `a whole picture is drawn as the matrix says`() {
        for (m in listOf(cropped(1080, 1088), cropped(1080, 1088, top = 4), cropped(2160, 2176))) {
            assertEquals(1f, FrameSplit.scale(m, 1, 1080, 1f), 1e-6f)
            assertEquals(0f, FrameSplit.offset(m, 1, 1080, 1f, 0f), 1e-6f)
        }
    }

    @Test
    fun `a quarter turn uses the other axis`() {
        // x' = 0.9 * y, y' = 0.8 * x
        val m = FloatArray(16).also { it[1] = 0.8f; it[4] = 0.9f }
        assertEquals(0.45f, FrameSplit.offset(m, 0, 1080, 0.5f, 0.5f), 1e-6f)
        assertEquals(0.4f, FrameSplit.offset(m, 1, 1920, 0.5f, 0.5f), 1e-6f)
    }
}
