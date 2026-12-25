package com.teleteh.xplayer2.ui.pclink

import android.content.Context
import android.hardware.input.InputManager
import android.os.Build
import android.os.CombinedVibration
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import com.teleteh.xplayer2.data.network.PcLinkPads
import com.teleteh.xplayer2.data.network.PcPadKind
import com.teleteh.xplayer2.data.network.PcPadState
import com.teleteh.xplayer2.ui.util.GamePad

/**
 * Game controllers connected to the phone, for the games of the PC. They are heard whether or not
 * the phone controls the PC's mouse: a controller has nothing else to do on this screen. That is so
 * even if the PC does not take them: then they do nothing. Only the button that leads home stays
 * the phone's own in that case. Without a session, as after a failed connection, they work the screen.
 *
 * Main thread, except for the motors.
 */
internal class PcLinkGamepads(context: Context, private val pads: () -> PcLinkPads?) :
    InputManager.InputDeviceListener {

    private val manager = context.getSystemService(InputManager::class.java)
    private val held = HashMap<Int, PadInput>()
    private var bound: PcLinkPads? = null
    private val motors: (Int, Int, Int) -> Unit = ::rumble

    fun start() {
        manager?.registerInputDeviceListener(this, null)
        sync()
    }

    fun stop() {
        manager?.unregisterInputDeviceListener(this)
        // Another screen may have taken the session over.
        if (bound?.onRumble === motors) {
            bound?.onRumble = null
            rest()
        }
    }

    /** Tells the session which controllers there are. A new session has to hear it too. */
    fun sync() {
        val session = pads()
        if (session !== bound) {
            bound?.onRumble = null
            held.clear()
            bound = session
        }
        session ?: return
        session.onRumble = motors
        val devices = InputDevice.getDeviceIds().toList().mapNotNull(InputDevice::getDevice).filter(::plays)
        held.keys.retainAll(devices.map { it.id }.toSet())
        session.connected(devices.associate { it.id to PcPadKind.of(it.vendorId, it.productId) })
    }

    /** This screen no longer hears the controllers. */
    fun rest() {
        held.clear()
        bound?.rest()
    }

    fun onKey(event: KeyEvent): Boolean {
        if (!GamePad.sent(event) || pads() == null) return false
        val device = event.device?.takeIf(::plays) ?: return !GamePad.isHome(event)
        if (!PadInput.knows(event.keyCode)) return true
        val input = input(device)
        // Android's own translation of what went unanswered, such as a cross out of a stick.
        if (event.flags and KeyEvent.FLAG_FALLBACK != 0) return send(device, input) || !GamePad.isHome(event)
        when (event.action) {
            KeyEvent.ACTION_DOWN -> input.key(event.keyCode, true)
            KeyEvent.ACTION_UP -> input.key(event.keyCode, false)
        }
        return send(device, input) || !GamePad.isHome(event)
    }

    fun onMotion(event: MotionEvent): Boolean {
        if (!event.isFromSource(InputDevice.SOURCE_JOYSTICK)) return false
        if (!GamePad.sent(event) || pads() == null) return false
        if (event.actionMasked != MotionEvent.ACTION_MOVE) {
            // Cancelled: the window hears no more of the stick, which still carries its last place.
            // Another player's controller may well go on.
            held.remove(event.deviceId)
            bound?.state(event.deviceId, PcPadState.REST)
            return true
        }
        val device = event.device?.takeIf(::plays) ?: return true
        val input = input(device)
        // A quick tap on the cross may begin and end within one event.
        for (at in 0 until event.historySize) {
            input.axes { axis -> event.getHistoricalAxisValue(axis, at) }
            send(device, input)
        }
        input.axes(event::getAxisValue)
        send(device, input)
        return true
    }

    private fun send(device: InputDevice, input: PadInput): Boolean {
        if (bound == null || bound !== pads()) sync()
        return bound?.state(device.id, input.state()) == true
    }

    private fun input(device: InputDevice): PadInput = held.getOrPut(device.id) { PadInput(layout(device)) }

    private fun layout(device: InputDevice) = PadLayout(
        triggerKeys = device.hasKeys(KeyEvent.KEYCODE_BUTTON_L2)[0],
        touchpadKey = device.vendorId == PcPadKind.SONY
    ) { axis -> device.getMotionRange(axis, InputDevice.SOURCE_JOYSTICK) != null }

    /** One whose buttons are known by name. The PC could make nothing of the others. */
    private fun plays(device: InputDevice): Boolean = GamePad.isPad(device) && GamePad.hasNamedButtons(device)

    override fun onInputDeviceAdded(deviceId: Int) = sync()
    override fun onInputDeviceRemoved(deviceId: Int) = sync()
    override fun onInputDeviceChanged(deviceId: Int) {
        // Its axes may be others now. What is held stays held.
        InputDevice.getDevice(deviceId)?.let { held[deviceId]?.layout = layout(it) }
        sync()
    }

    private fun rumble(deviceId: Int, low: Int, high: Int) {
        val device = InputDevice.getDevice(deviceId) ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val motors = device.vibratorManager
            val ids = motors.vibratorIds
            if (ids.size >= 2) {
                val both = CombinedVibration.startParallel()
                if (low > 0) both.addVibrator(ids[0], effect(motors.getVibrator(ids[0]), low))
                if (high > 0) both.addVibrator(ids[1], effect(motors.getVibrator(ids[1]), high))
                if (low > 0 || high > 0) motors.vibrate(both.combine()) else motors.cancel()
                return
            }
        }
        @Suppress("DEPRECATION")
        val motor = device.vibrator
        if (!motor.hasVibrator()) return
        val strength = maxOf(low, high)
        if (strength > 0) motor.vibrate(effect(motor, strength)) else motor.cancel()
    }

    /** Ends by itself, in case the PC's next word never comes. */
    private fun effect(motor: Vibrator, strength: Int): VibrationEffect = VibrationEffect.createOneShot(
        RUMBLE_MS, if (motor.hasAmplitudeControl()) strength else VibrationEffect.DEFAULT_AMPLITUDE
    )

    private companion object {
        const val RUMBLE_MS = 1000L
    }
}

/** Where a controller has its right stick and its triggers: not all makers agree with Android. */
internal class PadLayout(
    private val triggerKeys: Boolean = false,
    /** The click of the touchpad comes as the first unnamed button. */
    val touchpadKey: Boolean = false,
    has: (axis: Int) -> Boolean
) {
    private val leftTriggers = listOf(MotionEvent.AXIS_LTRIGGER, MotionEvent.AXIS_BRAKE).filter(has)
    private val rightTriggers = listOf(MotionEvent.AXIS_RTRIGGER, MotionEvent.AXIS_GAS).filter(has)
    private val zStick = has(MotionEvent.AXIS_Z) && has(MotionEvent.AXIS_RZ)
    private val rStick = has(MotionEvent.AXIS_RX) && has(MotionEvent.AXIS_RY)

    /** Pads of the Xbox kind that Android does not know by name: the triggers rest at -1 there. */
    private val zTriggers = zStick && rStick && leftTriggers.isEmpty() && rightTriggers.isEmpty() && !triggerKeys

    val rightX = if (zStick && !zTriggers) MotionEvent.AXIS_Z else MotionEvent.AXIS_RX
    val rightY = if (zStick && !zTriggers) MotionEvent.AXIS_RZ else MotionEvent.AXIS_RY

    /** 0..1, or null if this trigger is only a key. */
    fun left(value: (axis: Int) -> Float): Float? =
        if (zTriggers) pulled(value(MotionEvent.AXIS_Z)) else leftTriggers.maxOfOrNull(value)

    fun right(value: (axis: Int) -> Float): Float? =
        if (zTriggers) pulled(value(MotionEvent.AXIS_RZ)) else rightTriggers.maxOfOrNull(value)

    /** -1..1. Exactly 0 is a trigger that has not been touched yet, its even range has no such step. */
    private fun pulled(at: Float): Float = if (at == 0f) 0f else (at + 1f) / 2f

    /** A trigger with an axis reports a key as well, long before it is pulled through. */
    val leftByKey = !zTriggers && leftTriggers.isEmpty()
    val rightByKey = !zTriggers && rightTriggers.isEmpty()
}

/** What is held on one controller. The sticks go out as they are: the games have dead zones. */
internal class PadInput(var layout: PadLayout) {
    private var keys = 0
    private var hat = 0
    private var leftKey = false
    private var rightKey = false
    private var axes = PcPadState.REST

    fun key(code: Int, down: Boolean) {
        when (code) {
            KeyEvent.KEYCODE_BUTTON_L2 -> leftKey = down
            KeyEvent.KEYCODE_BUTTON_R2 -> rightKey = down
            else -> {
                val bit = BUTTONS[code]
                    ?: PcPadState.TOUCHPAD.takeIf { code == KeyEvent.KEYCODE_BUTTON_1 && layout.touchpadKey } ?: return
                keys = if (down) keys or bit else keys and bit.inv()
            }
        }
    }

    fun axes(value: (axis: Int) -> Float) {
        val x = value(MotionEvent.AXIS_HAT_X)
        val y = value(MotionEvent.AXIS_HAT_Y)
        hat = (if (x < -.5f) PcPadState.LEFT else 0) or (if (x > .5f) PcPadState.RIGHT else 0) or
            (if (y < -.5f) PcPadState.UP else 0) or (if (y > .5f) PcPadState.DOWN else 0)
        axes = PcPadState(
            leftTrigger = PcPadState.trigger(layout.left(value) ?: 0f),
            rightTrigger = PcPadState.trigger(layout.right(value) ?: 0f),
            // Android's down is positive, the PC's is not.
            leftX = PcPadState.stick(value(MotionEvent.AXIS_X)),
            leftY = PcPadState.stick(-value(MotionEvent.AXIS_Y)),
            rightX = PcPadState.stick(value(layout.rightX)),
            rightY = PcPadState.stick(-value(layout.rightY))
        )
    }

    fun state(): PcPadState = axes.copy(
        buttons = keys or hat,
        leftTrigger = if (!layout.leftByKey) axes.leftTrigger else if (leftKey) 255 else 0,
        rightTrigger = if (!layout.rightByKey) axes.rightTrigger else if (rightKey) 255 else 0
    )

    companion object {
        private val BUTTONS = mapOf(
            KeyEvent.KEYCODE_DPAD_UP to PcPadState.UP,
            KeyEvent.KEYCODE_DPAD_DOWN to PcPadState.DOWN,
            KeyEvent.KEYCODE_DPAD_LEFT to PcPadState.LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT to PcPadState.RIGHT,
            KeyEvent.KEYCODE_BUTTON_START to PcPadState.START,
            KeyEvent.KEYCODE_BUTTON_SELECT to PcPadState.BACK,
            // Some layouts name this button so.
            KeyEvent.KEYCODE_BACK to PcPadState.BACK,
            KeyEvent.KEYCODE_BUTTON_THUMBL to PcPadState.LEFT_STICK,
            KeyEvent.KEYCODE_BUTTON_THUMBR to PcPadState.RIGHT_STICK,
            KeyEvent.KEYCODE_BUTTON_L1 to PcPadState.LEFT_SHOULDER,
            KeyEvent.KEYCODE_BUTTON_R1 to PcPadState.RIGHT_SHOULDER,
            KeyEvent.KEYCODE_BUTTON_MODE to PcPadState.GUIDE,
            KeyEvent.KEYCODE_BUTTON_A to PcPadState.A,
            KeyEvent.KEYCODE_BUTTON_B to PcPadState.B,
            KeyEvent.KEYCODE_BUTTON_X to PcPadState.X,
            KeyEvent.KEYCODE_BUTTON_Y to PcPadState.Y
        )

        fun knows(code: Int): Boolean =
            code in BUTTONS || code == KeyEvent.KEYCODE_BUTTON_L2 || code == KeyEvent.KEYCODE_BUTTON_R2
    }
}
