package com.teleteh.xplayer2.ui.fold

import com.teleteh.xplayer2.ui.fold.FoldGeometry.Box
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FoldGeometryTest {
    @Test fun `transport gaps adapt to the measured pane with 16dp card gutters`() {
        val buttons = 48 + 60 + 48
        for ((pane, expected) in listOf(200 to 6, 220 to 16, 228 to 20, 300 to 22)) {
            val gap = FoldGeometry.transportGap(pane - 32, buttons, 22)
            assertEquals(expected, gap)
        }
    }

    @Test fun `book separates actions from the list without using the hinge`() {
        val panes = FoldGeometry.split(Box(0, 12, 720, 590), Box(300, 0, 320, 600), false)!!
        assertEquals(panes.first to panes.second, FoldGeometry.browser(panes, false, 180))
    }

    @Test fun `keyboard leaves a short strip below a horizontal hinge`() {
        val panes = FoldGeometry.split(Box(0, 0, 500, 450), Box(0, 380, 500, 402), true)!!
        assertEquals(panes.first to null, FoldGeometry.browser(panes, true, 240))
    }

    @Test fun `keyboard that covers part of the hinge still excludes its visible edge`() {
        val panes = FoldGeometry.split(Box(0, 0, 500, 390), Box(0, 380, 500, 402), true, true)!!
        assertEquals(Box(0, 0, 500, 380) to null, FoldGeometry.browser(panes, true, 240))
    }

    @Test fun `tabletop excludes hinge and respects system padding`() {
        val panes = FoldGeometry.split(Box(0, 24, 800, 960), Box(0, 480, 800, 500), true)!!
        assertEquals(Box(0, 24, 800, 480), panes.first)
        assertEquals(Box(0, 500, 800, 960), panes.second)
    }

    @Test fun `zero width vertical fold is a valid split`() {
        val panes = FoldGeometry.split(Box(0, 0, 1200, 800), Box(600, 0, 600, 800), false)!!
        assertEquals(600, panes.first.width)
        assertEquals(600, panes.second.width)
    }

    @Test fun `fold outside resized window does not split`() {
        assertNull(FoldGeometry.split(Box(0, 0, 500, 400), Box(0, 600, 1000, 600), true))
        assertNull(FoldGeometry.split(Box(0, 0, 500, 400), Box(0, 0, 0, 400), false))
    }

    @Test fun `partial feature does not separate the content`() {
        assertNull(FoldGeometry.split(Box(0, 0, 800, 1000), Box(40, 500, 800, 500), true))
    }

    @Test fun `inset origin and unequal panes are preserved`() {
        val panes = FoldGeometry.split(Box(12, 30, 900, 1000), Box(-8, 390, 920, 410), true)!!
        assertEquals(360, panes.first.height)
        assertEquals(590, panes.second.height)
    }
}
