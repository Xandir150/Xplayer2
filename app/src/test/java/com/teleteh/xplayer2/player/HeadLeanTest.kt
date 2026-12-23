package com.teleteh.xplayer2.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HeadLeanTest {

    private val lean = HeadLean()
    private var now = 1_000L
    private var angle = 0f

    /** Moves to [to] over [ms] and returns what was reported on the way, one look every 50 ms. */
    private fun move(to: Float, ms: Long): List<HeadLean.Side> {
        val steps = (ms / 50).toInt().coerceAtLeast(1)
        val from = angle
        return (1..steps).mapNotNull {
            now += 50
            angle = from + (to - from) * it / steps
            lean.update(angle, angle, now)
        }
    }

    private fun stay(ms: Long) = move(angle, ms)

    @Test
    fun `a lean held to the right starts once, and to the left goes back once`() {
        stay(1_000)
        assertEquals(listOf(HeadLean.Side.RIGHT), move(25f, 300) + stay(1_500))
        assertTrue((move(0f, 300) + stay(1_000)).isEmpty())
        assertEquals(listOf(HeadLean.Side.LEFT), move(-25f, 300) + stay(1_500))
        assertTrue((move(0f, 300) + stay(1_000)).isEmpty())
    }

    @Test
    fun `a jerk to a shoulder does nothing`() {
        stay(1_000)
        assertTrue((move(35f, 150) + stay(200) + move(0f, 150) + stay(1_000)).isEmpty())
    }

    @Test
    fun `a small lean does nothing and shows nothing`() {
        stay(1_000)
        assertTrue((move(12f, 300) + stay(3_000)).isEmpty())
        assertNull(lean.side)
    }

    @Test
    fun `the hold is shown while it lasts and disappears when it is given up`() {
        stay(1_000)
        move(25f, 300)
        stay(200)
        assertEquals(HeadLean.Side.RIGHT, lean.side)
        assertTrue(lean.progress > 0.2f && lean.progress < 1f)
        move(0f, 200)
        assertNull(lean.side)
        assertEquals(0f, lean.progress, 0f)
    }

    @Test
    fun `lying down on a side does nothing, and the lean works from there`() {
        stay(1_000)
        assertTrue((move(80f, 400) + stay(40_000)).isEmpty())
        assertEquals(listOf(HeadLean.Side.RIGHT), move(105f, 300) + stay(1_000))
        assertTrue(move(80f, 300).isEmpty())
        stay(1_000)
        assertTrue((move(0f, 600) + stay(2_000)).isEmpty())
    }

    @Test
    fun `coming back from a lean that became the usual place is not a gesture`() {
        stay(1_000)
        assertEquals(listOf(HeadLean.Side.RIGHT), move(25f, 300) + stay(40_000))
        assertTrue((move(0f, 300) + stay(2_000)).isEmpty())
        assertEquals(listOf(HeadLean.Side.LEFT), move(-25f, 300) + stay(1_000))
    }

    @Test
    fun `the drift of the sensor does not become a lean`() {
        // A tenth of a degree a second for ten minutes.
        assertTrue(move(60f, 600_000).isEmpty())
        assertNull(lean.side)
    }

    @Test
    fun `readings that stop half way start over`() {
        stay(1_000)
        move(25f, 300)
        stay(200)
        lean.reset()
        now += 5_000
        assertTrue(stay(2_000).isEmpty())
    }

    @Test
    fun `coming back while one screen gives way to another is not a gesture`() {
        stay(1_000)
        assertEquals(listOf(HeadLean.Side.LEFT), move(-30f, 300) + stay(700))
        now += 900 // the next screen is being built, nobody looks at the head
        assertTrue((stay(300) + move(0f, 400) + stay(3_000)).isEmpty())
        assertEquals(listOf(HeadLean.Side.RIGHT), move(30f, 300) + stay(1_000))
    }

    @Test
    fun `a hold does not count the time nobody looked`() {
        stay(1_000)
        move(30f, 300)
        now += 1_500
        assertTrue(stay(400).isEmpty())
        assertEquals(listOf(HeadLean.Side.RIGHT), stay(500))
    }

    @Test
    fun `lying down and getting up at any speed does nothing`() {
        for (ms in listOf(400L, 800L, 1_200L, 1_500L, 2_000L, 3_000L)) {
            stay(3_500)
            assertTrue("down in $ms", (move(80f, ms) + stay(5_000)).isEmpty())
            assertTrue("up in $ms", (move(0f, ms) + stay(5_000)).isEmpty())
        }
    }

    @Test
    fun `coming back does not have to end where it began`() {
        for (end in listOf(-6f, -2f, 0f, 5f)) for (ms in listOf(300L, 700L, 1_500L)) {
            lean.reset()
            angle = 0f
            stay(1_000)
            move(30f, 300)
            stay(40_000)
            assertTrue("to $end in $ms", (move(end, ms) + stay(3_000)).isEmpty())
        }
    }

    @Test
    fun `a visit to the old place and back is not a gesture`() {
        stay(1_000)
        move(24f, 300)
        stay(40_000)
        assertTrue((move(0f, 300) + stay(1_000) + move(24f, 300) + stay(1_500)).isEmpty())
    }

    @Test
    fun `after a very long hold the next lean works again`() {
        stay(1_000)
        move(25f, 300)
        stay(40_000)
        move(0f, 300)
        stay(11_000)
        assertEquals(listOf(HeadLean.Side.RIGHT), move(25f, 300) + stay(1_000))
    }

    @Test
    fun `sitting up long after a visit is not a gesture`() {
        stay(1_000)
        move(25f, 300)
        stay(40_000)
        assertTrue((move(0f, 300) + stay(1_000) + move(25f, 300) + stay(20_000)).isEmpty())
        assertTrue((move(0f, 300) + stay(3_000)).isEmpty())
    }

    @Test
    fun `leans one after another each count, with a head that trembles`() {
        val random = java.util.Random(3)
        stay(1_000)
        repeat(5) {
            val seen = move(24f, 400).toMutableList()
            repeat(30) { seen += move(24f + random.nextFloat() * 5f - 2.5f, 50) }
            assertEquals(listOf(HeadLean.Side.RIGHT), seen)
            assertTrue((move(0f, 400) + stay(800)).isEmpty())
        }
    }

    @Test
    fun `leans held for long all count, whatever the pause`() {
        for (pause in listOf(1_000L, 2_000L, 5_000L, 9_000L)) {
            lean.reset()
            angle = 0f
            stay(1_000)
            repeat(4) {
                assertEquals("pause $pause", listOf(HeadLean.Side.RIGHT), move(25f, 300) + stay(5_500))
                assertTrue((move(0f, 300) + stay(pause)).isEmpty())
            }
        }
    }

    @Test
    fun `after a tilted posture only one lean can be taken for going back to it`() {
        stay(1_000)
        move(25f, 300)
        stay(40_000)
        move(0f, 300)
        stay(1_000)
        val counted = (1..4).sumOf {
            val seen = move(25f, 300) + stay(1_500)
            assertTrue((move(0f, 300) + stay(1_000)).isEmpty())
            seen.size
        }
        assertEquals(3, counted)
    }

    /** Both angles move to the given ones and stay there. */
    private fun go(gyro: Float, gravity: Float): List<HeadLean.Side> {
        val fromGyro = lastGyro
        val fromGravity = lastGravity
        lastGyro = gyro
        lastGravity = gravity
        return (1..26).mapNotNull {
            now += 50
            val part = (it / 6f).coerceAtMost(1f)
            lean.update(fromGyro + (gyro - fromGyro) * part, fromGravity + (gravity - fromGravity) * part, now)
        }
    }

    private var lastGyro = 0f
    private var lastGravity = 0f

    @Test
    fun `what only one of gyro and gravity sees is not a lean, and leaves nothing behind`() {
        assertTrue((go(0f, 0f) + go(25f, 0f) + go(0f, 0f) + go(0f, -25f) + go(0f, 0f)).isEmpty())
        // Turned aside and tilted the other way, then undone one after the other.
        assertTrue((go(0f, -20f) + go(-20f, -20f).drop(26) + go(0f, 0f)).isEmpty())
    }

    @Test
    fun `leans count again without coming back all the way`() {
        stay(1_000)
        assertEquals(listOf(HeadLean.Side.RIGHT), move(25f, 300) + stay(1_000))
        repeat(5) {
            assertTrue((move(12f, 300) + stay(1_500)).isEmpty())
            assertEquals(listOf(HeadLean.Side.RIGHT), move(30f, 300) + stay(1_000))
        }
    }
}
