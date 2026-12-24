package com.teleteh.xplayer2.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DitherNoiseTest {
    private val pixels = DitherNoise.pixels()

    /** One colour of every pixel, as the shader reads it: from -1 to 1. */
    private fun noise(channel: Int) =
        DoubleArray(DitherNoise.SIZE * DitherNoise.SIZE) { (pixels[it * 4 + channel].toInt() and 255) / 255.0 * 2 - 1 }

    @Test
    fun `the square can repeat and is opaque`() {
        assertEquals(0, DitherNoise.SIZE and (DitherNoise.SIZE - 1))
        assertEquals(DitherNoise.SIZE * DitherNoise.SIZE * 4, pixels.size)
        for (i in 3 until pixels.size step 4) assertEquals(255, pixels[i].toInt() and 255)
    }

    @Test
    fun `each colour is a triangular noise around nothing`() {
        for (channel in 0..2) {
            val n = noise(channel)
            assertEquals(0.0, n.average(), 0.01)
            // A triangular distribution from -1 to 1 has a variance of a sixth.
            assertEquals(1.0 / 6, n.sumOf { it * it } / n.size, 0.005)
            // Twice as many values near the middle as a flat noise would have.
            assertTrue(n.count { it in -0.25..0.25 } > n.size * 0.42)
        }
    }

    @Test
    fun `the colours and the neighbours do not follow each other`() {
        fun together(a: DoubleArray, b: DoubleArray) = a.indices.sumOf { a[it] * b[it] } / a.size * 6
        val red = noise(0)
        assertEquals(0.0, together(red, noise(1)), 0.03)
        assertEquals(0.0, together(red, noise(2)), 0.03)
        assertEquals(0.0, together(red, DoubleArray(red.size) { red[(it + 1) % red.size] }), 0.03)
        assertEquals(0.0, together(red, DoubleArray(red.size) { red[(it + DitherNoise.SIZE) % red.size] }), 0.03)
    }
}
