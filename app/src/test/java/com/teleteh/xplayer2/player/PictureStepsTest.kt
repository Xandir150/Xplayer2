package com.teleteh.xplayer2.player

import org.junit.Assert.assertEquals
import org.junit.Test

class PictureStepsTest {
    private fun after(vararg ms: Long) = PictureSteps("shown") { 5L }.apply {
        var now = 3_000_000L
        mark(now)
        for (step in ms) { now += step * 1_000_000L; mark(now) }
    }.report(9_000_000L)

    @Test
    fun `each step falls into its class`() {
        assertEquals("shown=8 from=3 now=9 steps=1/2/2/1/1 long=42@5,300@5", after(7, 8, 24, 25, 41, 42, 300))
    }

    @Test
    fun `nothing yet`() {
        assertEquals("shown=0 from=0 now=9 steps=0/0/0/0/0 long=", PictureSteps("shown").report(9_000_000L))
    }

    @Test
    fun `only the newest long ones are kept`() {
        val long = after(*LongArray(60) { 100L + it }).substringAfter("long=").split(",")
        assertEquals(40, long.size)
        assertEquals("159@5", long.last())
    }
}
