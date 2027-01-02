package com.teleteh.xplayer2.data.depth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer

class GpuTrialTest {

    private val depth = floatArrayOf(0f, 100f, 200f, 300f)
    private val cpu = GpuTrial(depth, ms = 200f)

    private fun trial(values: FloatArray = depth, ms: Float = 30f) = GpuTrial(values, ms)

    @Test
    fun `a GPU that gives the CPU's depth sooner is fit`() {
        assertNull(trial().fault(cpu))
        assertNull("half precision", trial(floatArrayOf(2f, 97f, 205f, 296f)).fault(cpu))
    }

    @Test
    fun `anything but numbers is no depth, on any GPU`() {
        for (bad in listOf(Float.NaN, Float.POSITIVE_INFINITY)) {
            val broken = trial(floatArrayOf(0f, bad, 200f, 300f))
            assertEquals(GpuTrial.Fault.NO_NUMBERS, broken.fault(null))
            assertEquals(GpuTrial.Fault.NO_NUMBERS, broken.fault(cpu))
        }
    }

    @Test
    fun `numbers that are another depth are not fit`() {
        assertEquals(GpuTrial.Fault.OTHER_DEPTH, trial(floatArrayOf(7f, 7f, 7f, 7f)).fault(cpu))
        assertEquals(GpuTrial.Fault.OTHER_DEPTH, trial(depth.reversedArray()).fault(cpu))
        assertNull("nothing to hold it against", trial(floatArrayOf(7f, 7f, 7f, 7f)).fault(null))
    }

    @Test
    fun `a GPU slower than the CPU is of no use`() {
        assertEquals(GpuTrial.Fault.SLOWER, trial(ms = 250f).fault(cpu))
    }

    @Test
    fun `outputs of another size do not agree`() {
        assertFalse(GpuTrial.agrees(floatArrayOf(0f), depth))
        assertFalse(GpuTrial.agrees(floatArrayOf(), floatArrayOf()))
    }

    @Test
    fun `a black or one-colour frame is flat, a picture is not`() {
        assertTrue(GpuTrial.isFlat(IntArray(64) { 0xFF000000.toInt() }))
        assertTrue(GpuTrial.isFlat(IntArray(64) { 0xFF101010.toInt() + (it % 3) }))
        assertTrue(GpuTrial.isFlat(IntArray(0)))
        assertFalse(GpuTrial.isFlat(IntArray(64) { if (it < 32) 0xFF000000.toInt() else 0xFF800000.toInt() }))
    }

    @Test
    fun `the trial picture fills the input and is not flat`() {
        val buffer = ByteBuffer.allocate(16 * 16 * 3 * 4)
        GpuTrial.picture(16, buffer)
        assertFalse(buffer.hasRemaining())
        buffer.rewind()
        val values = FloatArray(16 * 16 * 3) { buffer.float }
        assertTrue(values.distinct().size > 16)
    }
}
