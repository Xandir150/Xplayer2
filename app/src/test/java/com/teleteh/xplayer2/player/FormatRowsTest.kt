package com.teleteh.xplayer2.player

import org.junit.Assert.assertEquals
import org.junit.Test

class FormatRowsTest {

    private fun shown(shift: Boolean, shiftActive: Boolean, depth: Boolean, depthActive: Boolean) =
        FormatRows.Shown(shift, shiftActive, depth, depthActive)

    @Test
    fun `a sheet shows only the rows its format uses`() {
        assertEquals(shown(false, false, false, false), FormatRows().now(overUnder = false, convert = false))
        assertEquals(shown(false, false, true, true), FormatRows().now(overUnder = false, convert = true))
    }

    @Test
    fun `a row that was shown stays, inactive`() {
        val rows = FormatRows()
        assertEquals(shown(true, true, false, false), rows.now(overUnder = true, convert = false))
        assertEquals(shown(true, false, true, true), rows.now(overUnder = false, convert = true))
        assertEquals(shown(true, false, true, false), rows.now(overUnder = false, convert = false))
    }
}
