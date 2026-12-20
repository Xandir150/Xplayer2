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

    @Test
    fun `no focus on the text view - capture goes ahead`() {
        assertFalse(PcCaptureRule.yieldsToKeyboard(false, true, 0))
    }

    @Test
    fun `keyboard on screen - capture waits`() {
        assertTrue(PcCaptureRule.yieldsToKeyboard(true, true, 60_000))
    }

    @Test
    fun `keyboard just asked for - capture waits for it to open`() {
        assertTrue(PcCaptureRule.yieldsToKeyboard(true, false, 200))
    }

    @Test
    fun `keyboard closed but the text view kept focus - capture comes back`() {
        // The bug: after "Type on the PC" the mouse stayed uncaptured for the whole session.
        assertFalse(PcCaptureRule.yieldsToKeyboard(true, false, 5_000))
    }

    @Test
    fun `keyboard never asked for - capture goes ahead`() {
        assertFalse(PcCaptureRule.yieldsToKeyboard(true, false, Long.MAX_VALUE))
    }
}
