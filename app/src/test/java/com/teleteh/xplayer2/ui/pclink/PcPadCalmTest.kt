package com.teleteh.xplayer2.ui.pclink

import org.junit.Assert.assertEquals
import org.junit.Test

class PcPadCalmTest {
    private var now = 5_000L
    private val calm = PcPadCalm { now }

    @Test
    fun `it is calm until a device changes`() = assertEquals(0L, calm.waitMs())

    @Test
    fun `it is calm again a moment after the last change`() {
        calm.disturb()
        assertEquals(PcPadCalm.CALM_MS, calm.waitMs())
        now += PcPadCalm.CALM_MS - 1
        assertEquals(1L, calm.waitMs())
        now += 1
        assertEquals(0L, calm.waitMs())
    }

    @Test
    fun `each change starts the wait anew`() {
        calm.disturb()
        now += 400
        calm.disturb()
        assertEquals(PcPadCalm.CALM_MS, calm.waitMs())
    }

    @Test
    fun `a change long ago does not matter`() {
        calm.disturb()
        now += 86_400_000
        assertEquals(0L, calm.waitMs())
    }
}
