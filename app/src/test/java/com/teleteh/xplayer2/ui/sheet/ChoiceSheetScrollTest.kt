package com.teleteh.xplayer2.ui.sheet

import org.junit.Assert.assertEquals
import org.junit.Test

class ChoiceSheetScrollTest {

    @Test
    fun `a sheet that only grows taller does not scroll`() {
        // A row of 60 came above the control: the sheet's top edge went up by the same.
        assertEquals(0, ChoiceSheet.keptScroll(0, oldTop = 0, newTop = 60, oldHeight = 300, newHeight = 360))
    }

    @Test
    fun `rows above a control in a full sheet scroll it back into place`() {
        assertEquals(100, ChoiceSheet.keptScroll(40, oldTop = 0, newTop = 60, oldHeight = 500, newHeight = 500))
        // The sheet had 20 left to grow, the other 40 are scrolled.
        assertEquals(40, ChoiceSheet.keptScroll(0, oldTop = 0, newTop = 60, oldHeight = 480, newHeight = 500))
    }

    @Test
    fun `rows that go from above are followed`() {
        assertEquals(40, ChoiceSheet.keptScroll(100, oldTop = 60, newTop = 0, oldHeight = 500, newHeight = 500))
        assertEquals(0, ChoiceSheet.keptScroll(0, oldTop = 60, newTop = 0, oldHeight = 360, newHeight = 300))
    }

    @Test
    fun `rows below the control leave the scroll alone`() {
        assertEquals(40, ChoiceSheet.keptScroll(40, oldTop = 10, newTop = 10, oldHeight = 500, newHeight = 500))
    }
}
