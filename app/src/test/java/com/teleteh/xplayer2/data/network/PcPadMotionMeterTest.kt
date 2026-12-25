package com.teleteh.xplayer2.data.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PcPadMotionMeterTest {
    @Test
    fun `an event is the mean turn of its samples and the newest force`() {
        val meter = PcPadMotionMeter(50)
        assertNull(meter.turn(1.0, 1.0, 1.0, 0.0))   // no force yet
        meter.force(0.0, 1000.0, 0.0)
        assertEquals(PcPadMotion(listOf(500, 0, 0), listOf(0, 1000, 0)), meter.turn(500.0, 0.0, 0.0, 0.0))
        assertNull(meter.turn(200.0, -300.0, 0.0, .005))
        assertNull(meter.turn(200.0, -300.0, 0.0, .010))
        meter.force(100.0, 900.0, 5.4)
        assertEquals(PcPadMotion(listOf(300, -300, 0), listOf(100, 900, 5)), meter.turn(500.0, -300.0, 0.0, .021))
    }

    @Test
    fun `no more events than asked for`() {
        val meter = PcPadMotionMeter(60)
        meter.force(0.0, 1000.0, 0.0)
        assertEquals(60.0, (0 until 1000).count { meter.turn(5000.0, 0.0, 0.0, it / 200.0) != null } / 5.0, 1.0)
    }

    @Test
    fun `lying still it says so at once, then once a second`() {
        val meter = PcPadMotionMeter(60)
        fun heard(from: Int, until: Int, turn: Double) = (from until until).mapNotNull {
            meter.force(0.0, 1000.0 + it % 2 * 10, 0.0)
            meter.turn(turn, 0.0, 0.0, it / 200.0)
        }
        assertEquals(120.0, heard(0, 400, 50.0).size.toDouble(), 2.0)
        val still = heard(400, 1000, 50.0)
        assertEquals(3, still.size)
        assertEquals(setOf(listOf(0, 0, 0)), still.map { it.turn }.toSet())
        assertEquals(1, heard(1000, 1001, 800.0).size)
        // A push that turns nothing is a movement too.
        meter.force(0.0, 1500.0, 0.0)
        assertEquals(60.0, (1001 until 1201).count { meter.turn(0.0, 0.0, 0.0, it / 200.0) != null }.toDouble(), 2.0)
    }
}
