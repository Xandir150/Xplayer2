package com.teleteh.xplayer2.ui.util

import org.junit.Assert.assertEquals
import org.junit.Test

class UndoBarTest {
    @Test
    fun theNextRowTakesThePlaceOfTheDeletedOne() {
        assertEquals(1, UndoBar.rowAfterDelete(position = 1, count = 3))
        assertEquals(2, UndoBar.rowAfterDelete(position = 3, count = 3))
        assertEquals(0, UndoBar.rowAfterDelete(position = -1, count = 3))
        assertEquals(-1, UndoBar.rowAfterDelete(position = 0, count = 0))
    }
}
