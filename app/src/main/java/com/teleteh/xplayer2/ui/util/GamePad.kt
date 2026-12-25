package com.teleteh.xplayer2.ui.util

import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyEvent
import android.view.MotionEvent

/**
 * Game controllers. They walk through the library, the menus and the settings, work a film
 * ([FilmPad]) and play on the PC in PC Link. Remotes and keyboards are no controllers.
 */
object GamePad {
    /** Also true of what Android makes out of an unanswered button or stick, such as Back or an arrow. */
    fun sent(event: InputEvent): Boolean = event.device?.let(::isPad) == true

    /** What the open menu of a film hears. The rest would reach the film behind it. */
    fun worksInMenu(event: InputEvent): Boolean = event !is KeyEvent || when (event.keyCode) {
        KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK -> true
        else -> false
    }

    /** The button that leads home belongs to the system. On a TV box it may be the only way out. */
    fun isHome(event: InputEvent): Boolean = event is KeyEvent &&
        (event.keyCode == KeyEvent.KEYCODE_BUTTON_MODE || event.keyCode == KeyEvent.KEYCODE_HOME)

    /**
     * Buttons alone are not enough: fingerprint readers of some phones and remotes of some TV boxes
     * claim to have them all. A controller has a stick or a cross besides. Old ones have numbers
     * instead of names on their buttons, and Android does not call those gamepads.
     */
    fun isPad(device: InputDevice): Boolean = !device.isVirtual &&
        device.supportsSource(InputDevice.SOURCE_JOYSTICK) &&
        (hasNamedButtons(device) || device.hasKeys(KeyEvent.KEYCODE_BUTTON_1)[0]) &&
        listOf(MotionEvent.AXIS_X, MotionEvent.AXIS_HAT_X)
            .any { device.getMotionRange(it, InputDevice.SOURCE_JOYSTICK) != null }

    /** Without them nobody knows which button is which. */
    fun hasNamedButtons(device: InputDevice): Boolean = device.supportsSource(InputDevice.SOURCE_GAMEPAD)
}
