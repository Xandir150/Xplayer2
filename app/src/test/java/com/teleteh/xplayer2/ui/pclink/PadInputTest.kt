package com.teleteh.xplayer2.ui.pclink

import android.view.KeyEvent
import android.view.MotionEvent
import com.teleteh.xplayer2.data.network.PcPadState
import org.junit.Assert.assertEquals
import org.junit.Test

class PadInputTest {
    private fun pad(vararg axes: Int, triggerKeys: Boolean = false, touchpadKey: Boolean = false) =
        PadInput(PadLayout(triggerKeys, touchpadKey) { it in axes })

    private fun PadInput.move(vararg values: Pair<Int, Float>): PcPadState {
        val at = values.toMap()
        axes { at[it] ?: 0f }
        return state()
    }

    @Test
    fun `up is positive on the PC`() {
        val state = pad(MotionEvent.AXIS_X, MotionEvent.AXIS_Y, MotionEvent.AXIS_Z, MotionEvent.AXIS_RZ)
            .move(MotionEvent.AXIS_X to 1f, MotionEvent.AXIS_Y to -1f, MotionEvent.AXIS_Z to -1f, MotionEvent.AXIS_RZ to 1f)
        assertEquals(PcPadState(leftX = 32767, leftY = 32767, rightX = -32768, rightY = -32768), state)
    }

    @Test
    fun `the right stick of pads that name it otherwise`() {
        val state = pad(MotionEvent.AXIS_RX, MotionEvent.AXIS_RY).move(MotionEvent.AXIS_RX to 1f)
        assertEquals(PcPadState(rightX = 32767), state)
    }

    private val four = intArrayOf(MotionEvent.AXIS_Z, MotionEvent.AXIS_RZ, MotionEvent.AXIS_RX, MotionEvent.AXIS_RY)

    @Test
    fun `an Xbox kind of pad without a layout of its own`() {
        val pad = pad(*four)
        val resting = arrayOf(MotionEvent.AXIS_Z to -1f, MotionEvent.AXIS_RZ to -1f)
        assertEquals(PcPadState.REST, pad.move(*resting))
        // Before their first word the triggers read 0.
        assertEquals(PcPadState(leftX = 32767), pad.move(MotionEvent.AXIS_X to 1f))
        assertEquals(
            PcPadState(leftTrigger = 255, rightX = 32767),
            pad.move(MotionEvent.AXIS_Z to 1f, MotionEvent.AXIS_RZ to -1f, MotionEvent.AXIS_RX to 1f)
        )
    }

    @Test
    fun `the same axes on a pad that has trigger keys`() {
        val pad = pad(*four, triggerKeys = true)
        assertEquals(PcPadState(rightX = 32767), pad.move(MotionEvent.AXIS_Z to 1f))
    }

    @Test
    fun `the click of the touchpad`() {
        val sony = pad(touchpadKey = true)
        sony.key(KeyEvent.KEYCODE_BUTTON_1, true)
        assertEquals(PcPadState.TOUCHPAD, sony.state().buttons)
        val other = pad()
        other.key(KeyEvent.KEYCODE_BUTTON_1, true)
        assertEquals(0, other.state().buttons)
    }

    @Test
    fun `the cross as an axis and as keys`() {
        val pad = pad(MotionEvent.AXIS_X)
        assertEquals(
            PcPadState.LEFT or PcPadState.UP,
            pad.move(MotionEvent.AXIS_HAT_X to -1f, MotionEvent.AXIS_HAT_Y to -1f).buttons
        )
        assertEquals(0, pad.move().buttons)
        pad.key(KeyEvent.KEYCODE_DPAD_DOWN, true)
        pad.key(KeyEvent.KEYCODE_BUTTON_B, true)
        assertEquals(PcPadState.DOWN or PcPadState.B, pad.state().buttons)
        pad.key(KeyEvent.KEYCODE_DPAD_DOWN, false)
        assertEquals(PcPadState.B, pad.state().buttons)
    }

    @Test
    fun `triggers by axis, or by key where there is none`() {
        val analog = pad(MotionEvent.AXIS_BRAKE, MotionEvent.AXIS_GAS)
        analog.key(KeyEvent.KEYCODE_BUTTON_R2, true)
        assertEquals(51, analog.move(MotionEvent.AXIS_GAS to .2f).rightTrigger)
        val digital = pad(MotionEvent.AXIS_X)
        digital.key(KeyEvent.KEYCODE_BUTTON_R2, true)
        assertEquals(255, digital.state().rightTrigger)
        digital.key(KeyEvent.KEYCODE_BUTTON_R2, false)
        assertEquals(PcPadState.REST, digital.state())
    }
}
