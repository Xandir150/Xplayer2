package com.teleteh.xplayer2.ui.pclink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PcMouseRulesTest {

    @Test
    fun `the default step keeps the old gain`() {
        assertEquals(1.0f, PcMouseSpeed.gainOf(PcMouseSpeed.DEFAULT_STEP))
    }

    @Test
    fun `gains grow with the step`() {
        for (i in 1..PcMouseSpeed.MAX_STEP) {
            assertTrue(PcMouseSpeed.gainOf(i) > PcMouseSpeed.gainOf(i - 1))
        }
    }

    @Test
    fun `a step out of the table is clamped`() {
        assertEquals(PcMouseSpeed.gainOf(0), PcMouseSpeed.gainOf(-3))
        assertEquals(PcMouseSpeed.gainOf(PcMouseSpeed.MAX_STEP), PcMouseSpeed.gainOf(99))
    }

    @Test
    fun `labels`() {
        assertEquals("×1.0", PcMouseSpeed.label(PcMouseSpeed.DEFAULT_STEP))
        assertEquals("×0.35", PcMouseSpeed.label(1))
        assertEquals("×2.8", PcMouseSpeed.label(7))
        assertEquals("×4.0", PcMouseSpeed.label(PcMouseSpeed.MAX_STEP))
    }

    private fun yields(
        focused: Boolean = true,
        visible: Boolean = false,
        seen: Boolean = false,
        ms: Long = Long.MAX_VALUE,
        reliable: Boolean = true
    ) = PcCaptureRule.yieldsToKeyboard(focused, visible, seen, ms, reliable)

    @Test
    fun `no focus on the text view - capture goes ahead`() {
        assertFalse(yields(focused = false, visible = true, ms = 0))
        assertFalse(yields(focused = false, reliable = false))
    }

    @Test
    fun `keyboard on screen - capture waits`() {
        assertTrue(yields(visible = true, seen = true, ms = 60_000))
    }

    @Test
    fun `keyboard just asked for and not seen yet - capture waits for it to open`() {
        assertTrue(yields(ms = 200))
        // A cold keyboard start on a slow phone takes more than the one-second tick.
        assertTrue(yields(ms = 2_500))
    }

    @Test
    fun `keyboard never opened - capture comes back after the opening time`() {
        assertFalse(yields(ms = PcCaptureRule.KEYBOARD_OPENING_MS))
    }

    @Test
    fun `keyboard was seen and is closed but the text view kept focus - capture comes back`() {
        // The bug: after "Type on the PC" the mouse stayed uncaptured for the whole session.
        assertFalse(yields(seen = true, ms = 800))
    }

    @Test
    fun `keyboard never asked for - capture goes ahead`() {
        assertFalse(yields(ms = Long.MAX_VALUE))
    }

    @Test
    fun `below API 30 a keyboard never seen in the insets keeps the old rule - it may be floating`() {
        assertTrue(yields(visible = false, seen = false, ms = 60_000, reliable = false))
    }

    @Test
    fun `below API 30 a docked keyboard that was seen and is gone gives the mouse back`() {
        assertFalse(yields(visible = false, seen = true, ms = 60_000, reliable = false))
    }

    @Test
    fun `below API 30 a keyboard on screen - capture waits`() {
        assertTrue(yields(visible = true, seen = true, reliable = false))
    }
}
