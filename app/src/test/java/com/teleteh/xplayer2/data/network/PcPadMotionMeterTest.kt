package com.teleteh.xplayer2.data.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sin
import kotlin.math.sqrt

class PcPadMotionMeterTest {
    /** What a DualShock 4 said on a table, with a Galaxy S23. */
    private val zero = doubleArrayOf(-455.0, 670.0, 160.0)
    private val force = doubleArrayOf(-187.0, 975.0, -78.0)

    private fun PcPadRest.lie(from: Int, until: Int, x: (Int) -> Double = { 0.0 }) {
        for (i in from until until) add(doubleArrayOf(zero[0] + x(i), zero[1], zero[2]) + force, i / 200.0)
    }

    /** [x] and [y] on top of what it says at rest. */
    private fun PcPadMotionMeter.hear(time: Double, x: Double = 0.0, y: Double = 0.0): PcPadMotion? {
        force(force[0], force[1], force[2])
        return turn(zero[0] + x, zero[1] + y, zero[2], time)
    }

    private fun rested(hz: Int = 60): PcPadMotionMeter {
        val rest = PcPadRest().apply { lie(-600, 0) }
        assertTrue(rest.isStill)
        return PcPadMotionMeter(hz, rest)
    }

    @Test
    fun `a quarter of a turn adds up to one`() {
        val meter = rested()
        var turned = 0.0
        var last = 0.0
        var events = 0
        for (i in 0..600) {   // 90 degrees in three seconds, unevenly
            val time = i / 200.0
            val event = meter.hear(time, y = 3000 + 2500 * sin(i * 2 * Math.PI / 60)) ?: continue
            events++
            turned += event.turn[1] / 100.0 * (time - last)
            last = time
        }
        assertEquals(90.0, turned, 1.0)
        assertEquals(180.0, events.toDouble(), 3.0)
    }

    @Test
    fun `what the sensors say at rest is taken off`() {
        assertNull("no force yet", PcPadMotionMeter(60).turn(1.0, 1.0, 1.0, 0.0))
        assertEquals("not known yet", listOf(0, 0, 0), PcPadMotionMeter(60).hear(0.0)?.turn)
        val event = rested().hear(.1, x = -500.0, y = 9000.0)!!
        assertEquals(listOf(-500, 9000, 0), event.turn)
        assertEquals(1000.0, sqrt(event.force.sumOf { it.toDouble() * it }), 2.0)
    }

    @Test
    fun `a later rest corrects a little, and an even turn is none`() {
        val rest = PcPadRest()
        rest.lie(0, 600)
        rest.lie(600, 1100) { 3000.0 }
        assertTrue(rest.turn!![0] < zero[0] + 700)
        rest.lie(1100, 8000) { 50.0 }
        assertEquals(zero[0] + 50, rest.turn!![0], 25.0)
        // One that starts very slowly is noticed, too.
        assertTrue(rest.isStill)
        rest.lie(8000, 8600) { 50.0 + (it - 8000) / 2 }
        assertFalse(rest.isStill)
    }

    @Test
    fun `after a start of the app the last rest counts until there is a new one`() {
        val saved = PcPadRest().apply { lie(0, 600) }.toSave()
        assertEquals(listOf(300, 0, 0), PcPadMotionMeter(60, PcPadRest(saved)).hear(0.0, x = 300.0)?.turn)
        val rest = PcPadRest(saved)
        assertFalse(rest.isStill)
        rest.lie(0, 600) { 400.0 }
        assertEquals(zero[0] + 400, rest.turn!![0], 1.0)
        for (broken in listOf(null, "", "1 2 3", "a b c d", "NaN 0 0 1000")) assertNull(PcPadRest(broken).turn)
        assertNull(PcPadRest().toSave())
    }

    @Test
    fun `in a hand it is not at rest`() {
        val rest = PcPadRest()
        rest.lie(0, 2000) { 80 * sin(it / 40.0) }
        assertNull(rest.turn)
    }

    @Test
    fun `lying still it says so at once, then once a second`() {
        val meter = PcPadMotionMeter(60)
        fun heard(from: Int, until: Int, x: (Int) -> Double) =
            (from until until).mapNotNull { i -> meter.hear(i / 200.0, x(i))?.let { i to it } }
        heard(0, 200) { if (it % 2 == 0) 5000.0 else 0.0 }
        val still = heard(200, 1500) { it % 5 * 4.0 }.filter { it.first >= 620 }
        assertEquals(4, still.size)
        assertEquals(setOf(listOf(0, 0, 0)), still.map { it.second.turn }.toSet())
        assertEquals("at once when it moves", 1, heard(1500, 1501) { 5000.0 }.size)
    }
}
