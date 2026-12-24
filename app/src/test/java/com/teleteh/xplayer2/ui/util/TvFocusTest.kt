package com.teleteh.xplayer2.ui.util

import android.view.KeyEvent
import android.view.View
import android.view.InputDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TvFocusTest {
    @Test
    fun upAndDownAlwaysLeaveTheField() {
        assertEquals(View.FOCUS_UP, TvFocus.leaveDirection(KeyEvent.KEYCODE_DPAD_UP, 2, 2, 5))
        assertEquals(View.FOCUS_DOWN, TvFocus.leaveDirection(KeyEvent.KEYCODE_DPAD_DOWN, 2, 2, 5))
    }

    @Test
    fun leftAndRightLeaveOnlyFromTheEnds() {
        assertEquals(View.FOCUS_RIGHT, TvFocus.leaveDirection(KeyEvent.KEYCODE_DPAD_RIGHT, 5, 5, 5))
        assertNull(TvFocus.leaveDirection(KeyEvent.KEYCODE_DPAD_RIGHT, 4, 4, 5))
        assertNull(TvFocus.leaveDirection(KeyEvent.KEYCODE_DPAD_RIGHT, 0, 5, 5))
        assertEquals(View.FOCUS_LEFT, TvFocus.leaveDirection(KeyEvent.KEYCODE_DPAD_LEFT, 0, 0, 5))
        assertNull(TvFocus.leaveDirection(KeyEvent.KEYCODE_DPAD_LEFT, 1, 1, 5))
    }

    @Test
    fun anEmptyFieldIsLeftBothWays() {
        assertEquals(View.FOCUS_LEFT, TvFocus.leaveDirection(KeyEvent.KEYCODE_DPAD_LEFT, 0, 0, 0))
        assertEquals(View.FOCUS_RIGHT, TvFocus.leaveDirection(KeyEvent.KEYCODE_DPAD_RIGHT, 0, 0, 0))
    }

    @Test
    fun otherKeysStayWithTheField() {
        assertNull(TvFocus.leaveDirection(KeyEvent.KEYCODE_ENTER, 0, 0, 0))
    }

    @Test
    fun aDeviceThatDeclaresTouchAndHasNoneIsDrivenByKeys() {
        // XREAL Beam: the feature is declared, its keys and the glasses are the only input devices.
        val keys = InputDevice.SOURCE_KEYBOARD or InputDevice.SOURCE_DPAD
        assertFalse(TvFocus.hasTouchscreen(true, listOf(keys, InputDevice.SOURCE_MOUSE)))
        assertFalse(TvFocus.hasTouchscreen(true, emptyList()))
        assertTrue(TvFocus.hasTouchscreen(true, listOf(keys, InputDevice.SOURCE_TOUCHSCREEN)))
        assertFalse(TvFocus.hasTouchscreen(false, listOf(InputDevice.SOURCE_TOUCHSCREEN)))
    }
}
