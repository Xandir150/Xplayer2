package com.teleteh.xplayer2.ui.util

import android.os.Handler
import android.os.Looper
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyEvent
import android.view.MotionEvent

/**
 * A game controller in a film: A plays and pauses, left and right wind, as L1 and R1 do, and B leaves.
 * Everything else does nothing. Main thread.
 *
 * It listens to the stick and the cross itself. Android would make arrows of them, and the first
 * arrow after a touch is lost on showing the focus.
 */
class FilmPad(private val film: Film) {
    interface Film {
        fun playOrPause()
        /** -1 back, 1 forward. */
        fun wind(way: Int)
        fun leave()
    }

    private val handler = Handler(Looper.getMainLooper())
    // A stick is never quite still, and its small movements must not end what a button holds.
    private var byKey = 0
    private var byAxis = 0
    private var way = 0
    private var keyDevice = 0
    private var axisDevice = 0
    private val again = object : Runnable {
        override fun run() {
            // Its battery died with the button held: nobody will say that it was let go.
            if (InputDevice.getDevice(if (byAxis != 0) axisDevice else keyDevice) == null) return rest()
            film.wind(way)
            handler.postDelayed(this, NEXT_MS)
        }
    }

    /** True if [event] is a controller's, and so has done all it may. */
    fun on(event: InputEvent): Boolean {
        if (!GamePad.sent(event) || GamePad.isHome(event)) return false
        when (event) {
            is KeyEvent -> onKey(event)
            is MotionEvent -> if (event.isFromSource(InputDevice.SOURCE_JOYSTICK)) onAxes(event) else return false
        }
        return true
    }

    /** Nobody hears the button being let go any more. */
    fun rest() {
        byKey = 0
        byAxis = 0
        hold()
    }

    private fun onAxes(event: MotionEvent) {
        // A second controller, lying on the table, does not end what the first one holds.
        if (byAxis != 0 && event.deviceId != axisDevice && InputDevice.getDevice(axisDevice) != null) return
        axisDevice = event.deviceId
        // A cancelled movement still carries the last place of the stick.
        if (event.actionMasked != MotionEvent.ACTION_MOVE) {
            byAxis = 0
            return hold()
        }
        // On a busy phone a quick tap on the cross begins and ends within one event.
        for (at in 0 until event.historySize) {
            byAxis = way(byAxis) { axis -> event.getHistoricalAxisValue(axis, at) }
            hold()
        }
        byAxis = way(byAxis, event::getAxisValue)
        hold()
    }

    private fun onKey(event: KeyEvent) {
        // Android's own translation of a button, which has been heard already.
        if (event.flags and KeyEvent.FLAG_FALLBACK != 0) return
        val way = wayOf(event.keyCode)
        if (event.action == KeyEvent.ACTION_UP) {
            if (way != 0 && way == byKey) {
                byKey = 0
                hold()
            }
            return
        }
        if (event.action != KeyEvent.ACTION_DOWN || event.repeatCount > 0) return
        if (way != 0) {
            keyDevice = event.deviceId
            byKey = way
            return hold()
        }
        when (event.keyCode) {
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER -> film.playOrPause()
            // Old controllers only number their buttons, each in its own order. For Android they all mean OK.
            // On those with names it is the click of a touchpad.
            in KeyEvent.KEYCODE_BUTTON_1..KeyEvent.KEYCODE_BUTTON_4 ->
                if (event.device?.let(GamePad::hasNamedButtons) == false) film.playOrPause()
            KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK -> film.leave()
        }
    }

    private fun hold() {
        val way = if (byAxis != 0) byAxis else byKey
        if (way == this.way) return
        this.way = way
        handler.removeCallbacks(again)
        if (way == 0) return
        film.wind(way)
        handler.postDelayed(again, FIRST_MS)
    }

    companion object {
        const val STEP_MS = 10_000L
        private const val FIRST_MS = 500L
        private const val NEXT_MS = 300L

        internal fun wayOf(keyCode: Int): Int = when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_BUTTON_L1 -> -1
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_BUTTON_R1 -> 1
            else -> 0
        }

        private inline fun way(before: Int, value: (axis: Int) -> Float): Int = way(
            value(MotionEvent.AXIS_HAT_X), value(MotionEvent.AXIS_X), value(MotionEvent.AXIS_Y), before
        )

        /**
         * The cross, or a stick that is clearly pushed to one side and not up or down. One that
         * trembles about the edge does not wind at each crossing: [before] lasts a little longer.
         */
        internal fun way(cross: Float, x: Float, y: Float, before: Int = 0): Int = when {
            cross < -.5f -> -1
            cross > .5f -> 1
            before != 0 && x * before > .4f -> before
            kotlin.math.abs(x) <= .6f || kotlin.math.abs(x) <= kotlin.math.abs(y) -> 0
            else -> if (x < 0) -1 else 1
        }
    }
}
