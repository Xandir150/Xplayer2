package com.teleteh.xplayer2.player

import org.junit.Assert.assertEquals
import org.junit.Test

class OtherPanelsTest {
    private val panels = OtherPanels()

    @Test
    fun `a television from before the player does not get the film`() {
        panels.beside = setOf(2)
        assertEquals(setOf(2), panels.longBefore(0))
    }

    @Test
    fun `glasses that are back before their old display is gone do`() {
        panels.onAdded(7, 10_000)
        panels.beside = setOf(2, 7)
        assertEquals(setOf(2), panels.longBefore(12_999))
    }

    @Test
    fun `a television plugged in during the film does not either`() {
        panels.onAdded(7, 10_000)
        panels.beside = setOf(7)
        assertEquals(setOf(7), panels.longBefore(13_000))
    }

    @Test
    fun `nor one that dropped out after the glasses and is back`() {
        panels.beside = setOf(2)
        panels.onAdded(2, 10_500)
        assertEquals(setOf(2), panels.longBefore(10_000))
    }
}
