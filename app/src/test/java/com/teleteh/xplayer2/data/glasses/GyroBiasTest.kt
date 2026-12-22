package com.teleteh.xplayer2.data.glasses

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/** Readings are made like those of an Air 2 Pro: 1 kHz, 0.1 deg/s and 0.002 g of noise. */
class GyroBiasTest {

    private val offset = floatArrayOf(0.57f, 0.145f, 0.246f)
    private val random = Random(5)

    private fun GyroBias.feed(seconds: Float, noise: Float = 0.1f, yawRate: (Float) -> Float = { 0f }) {
        repeat((seconds * 1000).toInt()) { i ->
            val t = i / 1000f
            fun n(scale: Float) = random.nextGaussian().toFloat() * scale
            add(offset[0] + n(noise), offset[1] + n(noise), offset[2] + yawRate(t) + n(noise),
                n(0.002f), n(0.002f), 1f + n(0.002f), 0.001f)
        }
    }

    @Test
    fun `glasses lying still give their offset within two seconds`() {
        val b = GyroBias()
        b.feed(2.6f)
        assertTrue(b.known)
        assertEquals(offset[0], b.x, 0.02f)
        assertEquals(offset[1], b.y, 0.02f)
        assertEquals(offset[2], b.z, 0.02f)
    }

    @Test
    fun `turning the head is not learnt`() {
        val b = GyroBias()
        b.start(offset[0], offset[1], offset[2])
        // Looks around: 40 degrees to a side and back, every six seconds, for two minutes.
        b.feed(120f, noise = 0.4f) { t -> 40f * sin(2 * PI.toFloat() * t / 6f) }
        assertEquals(offset[2], b.z, 0.03f)
        // One turn to the side that stays there.
        b.feed(2f, noise = 0.4f) { 45f }
        b.feed(3f, noise = 0.4f)
        assertEquals(offset[2], b.z, 0.03f)
    }

    @Test
    fun `a slow even pan is not learnt once the offset is known`() {
        val b = GyroBias()
        b.start(offset[0], offset[1], offset[2])
        b.feed(10f) { 1.5f }
        assertEquals(offset[2], b.z, 0.03f)
    }

    @Test
    fun `an offset that changes while the glasses are worn is followed`() {
        val b = GyroBias()
        b.start(offset[0], offset[1], offset[2] - 0.1f)
        // A head that watches a film sways a little and is never still.
        b.feed(300f, noise = 0.5f) { t -> 0.2f * sin(2 * PI.toFloat() * t / 5f) }
        assertEquals("left of 0.1 deg/s", offset[2], b.z, 0.03f)
    }

    @Test
    fun `worn from the start without a still moment, the offset is found while watching`() {
        val b = GyroBias()
        b.feed(120f, noise = 0.5f) { t -> 0.6f * sin(2 * PI.toFloat() * t / 5f) }
        assertEquals(offset[2], b.z, 0.06f)
    }

    @Test
    fun `a slow sway from the first second is not taken for rest`() {
        val b = GyroBias()
        b.feed(60f) { t -> 2.4f * sin(2 * PI.toFloat() * t / 8f) }
        assertEquals(offset[2], b.z, 0.3f)
        b.feed(180f) { t -> 2.4f * sin(2 * PI.toFloat() * t / 8f) }
        assertEquals(offset[2], b.z, 0.15f)
    }

    @Test
    fun `a slow turn does not replace a sure offset, rest replaces a wrong remembered one`() {
        val b = GyroBias()
        b.start(offset[0], offset[1], offset[2])
        b.feed(3f)
        val turned = floatArrayOf(offset[0] + 1f, offset[1] - 1f, offset[2] + 1f)
        repeat(9_000) { b.add(turned[0], turned[1], turned[2], 0f, 0f, 1f, 0.001f) }
        assertEquals("a slow turn of nine seconds is not an offset", offset[2], b.z, 0.03f)
        b.start(2f, -1f, -1f)
        b.feed(12f)
        assertEquals(offset[2], b.z, 0.02f)
        assertEquals(offset[0], b.x, 0.02f)
    }

    @Test
    fun `the roll axis is learnt while worn too`() {
        val b = GyroBias()
        b.start(0f, 0f, 0f)
        b.feed(130f, noise = 0.5f) { t -> 0.2f * sin(2 * PI.toFloat() * t / 5f) }
        assertEquals(offset[0], b.x, 0.06f)
        assertEquals(offset[1], b.y, 0.03f)
        assertEquals(offset[2], b.z, 0.05f)
    }

    @Test
    fun `an axis out of reach does not keep the others from learning`() {
        val b = GyroBias()
        b.start(offset[0] + 2f, 0f, 0f)
        b.feed(130f, noise = 0.5f) { t -> 0.2f * sin(2 * PI.toFloat() * t / 5f) }
        assertEquals(offset[1], b.y, 0.03f)
        assertEquals(offset[2], b.z, 0.05f)
        val fresh = GyroBias()
        fresh.feed(65f, noise = 0.5f) { t -> 2f + 0.2f * sin(2 * PI.toFloat() * t / 5f) }
        assertEquals(offset[1], fresh.y, 0.05f)
        assertFalse("yaw was never measured", fresh.known)
    }

    @Test
    fun `nonsense is not learnt`() {
        val b = GyroBias()
        repeat(5_000) { b.add(Float.NaN, 0f, 0f, 0f, 0f, 1f, 0.001f) }
        repeat(5_000) { b.add(50f, 0f, 0f, 0f, 0f, 1f, 0.001f) }
        assertFalse(b.known)
        b.start(Float.NaN, 0f, 0f)
        assertFalse(b.known)
        b.start(100f, 0f, 0f)
        assertFalse(b.known)
        assertTrue(abs(b.x) + abs(b.y) + abs(b.z) == 0f)
    }
}
