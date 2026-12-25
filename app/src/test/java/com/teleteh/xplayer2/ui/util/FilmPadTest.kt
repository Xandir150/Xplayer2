package com.teleteh.xplayer2.ui.util

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Test

class FilmPadTest {
    @Test fun theCrossAndTheStickWind() {
        assertEquals(-1, FilmPad.way(cross = -1f, x = 0f, y = 0f))
        assertEquals(1, FilmPad.way(cross = 1f, x = 0f, y = 0f))
        assertEquals(1, FilmPad.way(cross = 0f, x = .9f, y = .2f))
        assertEquals(-1, FilmPad.way(cross = 0f, x = -.9f, y = -.2f))
        assertEquals("the cross goes first", -1, FilmPad.way(cross = -1f, x = 1f, y = 0f))
    }

    @Test fun aWornStickOrOnePushedUpDoesNotWind() {
        assertEquals(0, FilmPad.way(cross = 0f, x = .2f, y = 0f))
        assertEquals(0, FilmPad.way(cross = 0f, x = .7f, y = -.7f))
        assertEquals(0, FilmPad.way(cross = 0f, x = 0f, y = 1f))
    }

    @Test fun aStickThatTremblesAboutTheEdgeWindsOnce() {
        assertEquals(1, FilmPad.way(cross = 0f, x = .5f, y = 0f, before = 1))
        assertEquals(0, FilmPad.way(cross = 0f, x = .3f, y = 0f, before = 1))
        assertEquals(0, FilmPad.way(cross = 0f, x = -.5f, y = 0f, before = 1))
        assertEquals(-1, FilmPad.way(cross = 0f, x = -.7f, y = 0f, before = 1))
    }

    @Test fun theShoulderButtonsWindAndTheTriggersDoNot() {
        assertEquals(-1, FilmPad.wayOf(KeyEvent.KEYCODE_BUTTON_L1))
        assertEquals(1, FilmPad.wayOf(KeyEvent.KEYCODE_BUTTON_R1))
        assertEquals(0, FilmPad.wayOf(KeyEvent.KEYCODE_BUTTON_L2))
        assertEquals(0, FilmPad.wayOf(KeyEvent.KEYCODE_BUTTON_R2))
    }
}
