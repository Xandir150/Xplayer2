package com.teleteh.xplayer2.ui.sheet

import org.junit.Assert.assertEquals
import org.junit.Test

class ChoiceSheetScrollTest {

    @Test
    fun `a sheet that only grows or shrinks does not scroll`() {
        // A row of 60 above the control: the sheet's top edge went up, or down, by the same.
        assertEquals(0, ChoiceSheet.keptScroll(0, moved = 60, grew = 60, cut = false))
        assertEquals(0, ChoiceSheet.keptScroll(0, moved = -60, grew = -60, cut = false))
        // It reached the top of the screen with 20 of the 60: the rest is scrolled.
        assertEquals(40, ChoiceSheet.keptScroll(0, moved = 60, grew = 20, cut = false))
    }

    @Test
    fun `a full sheet scrolls by what came or went above the control`() {
        assertEquals(100, ChoiceSheet.keptScroll(40, moved = 60, grew = 0, cut = true))
        assertEquals(40, ChoiceSheet.keptScroll(100, moved = -60, grew = 0, cut = true))
    }

    @Test
    fun `a full sheet at its top needs room for what went`() {
        assertEquals(-60, ChoiceSheet.keptScroll(0, moved = -60, grew = 0, cut = true))
        assertEquals(-20, ChoiceSheet.keptScroll(40, moved = -60, grew = -40, cut = true))
    }

    @Test
    fun `rows below the control leave the scroll alone`() {
        assertEquals(40, ChoiceSheet.keptScroll(40, moved = 0, grew = 0, cut = true))
    }
}
