package com.teleteh.xplayer2.ui.pclink

import android.content.Context
import android.hardware.input.InputManager
import android.os.Build
import android.os.CombinedVibration
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import com.teleteh.xplayer2.data.network.PcLinkInputSender
import com.teleteh.xplayer2.data.network.PcLinkPads
import com.teleteh.xplayer2.data.network.PcPadKind
import com.teleteh.xplayer2.data.network.PcPadState
import com.teleteh.xplayer2.data.network.PcPadTouch
import com.teleteh.xplayer2.data.network.PcPadWish
import com.teleteh.xplayer2.player.PcLinkSession
import com.teleteh.xplayer2.ui.util.GamePad
import kotlin.math.roundToInt

/**
 * Game controllers connected to the phone, for the games of the PC. They are heard whether or not
 * the phone controls the PC's mouse: a controller has nothing else to do on this screen. That is so
 * even if the PC does not take them: then they are its mouse, or do nothing. Only the button that leads home stays
 * the phone's own in that case. Without a session, as after a failed connection, they work the screen.
 *
 * Main thread, except for the motors and the sensors.
 */
internal class PcLinkGamepads(
    context: Context,
    private val pads: () -> PcLinkPads? = PcLinkSession::pads,
    /** Moves the pointer of the PC, or null while it takes no mouse. */
    private val pointer: () -> PcLinkInputSender? = PcLinkSession::input,
    /** Width and height of the desktop, if known. */
    private val desktop: () -> Pair<Int, Int>? = { PcLinkSession.stats()?.let { it.contentWidth to it.height } },
    /** A controller has become the mouse of the PC, or a controller again. */
    private val onMouse: (Boolean) -> Unit = PcLinkSession::showPadMode,
    /** [wantsCapture] may have changed. */
    private val onTouchpads: () -> Unit = {}
) : InputManager.InputDeviceListener {

    private val manager = context.getSystemService(InputManager::class.java)
    private val held = HashMap<Int, PadInput>()

    @Volatile
    private var bound: PcLinkPads? = null
    private val motors: (Int, Int, Int) -> Unit = ::rumble
    private val main = Handler(Looper.getMainLooper())
    private val refresh = Runnable(::follow)
    private val change: () -> Unit = {
        main.removeCallbacks(refresh)
        main.post(refresh)
    }

    /** Whether this screen hears the controllers. What they are told is wanted for as long. */
    @Volatile
    private var hears = false
    private val fingers = HashMap<Int, PadFingers>()

    private val mouse = PcPadMouse(
        game = object : PcPadMouse.Game {
            override fun isMouse(device: Int): Boolean = bound?.isMouse(device) == true

            override fun setMouse(device: Int, isMouse: Boolean) {
                bound?.setMouse(device, isMouse)
            }

            override fun state(device: Int, state: PcPadState) {
                bound?.state(device, state)
            }

            override fun touch(device: Int, touch: PcPadTouch) {
                bound?.touch(device, touch)
            }
        },
        onChange = onMouse,
        nowMs = SystemClock::uptimeMillis,
        after = { delayMs, action -> main.postDelayed(action, delayMs) }
    )

    private val hardware = PcPadHardware(
        context.applicationContext,
        onMotion = { device, motion -> if (!mouse.isMouse(device)) bound?.motion(device, motion) },
        onBattery = { device, battery -> bound?.battery(device, battery) }
    )

    fun start() {
        manager?.registerInputDeviceListener(this, null)
        listen()
    }

    /** This screen hears the controllers again. */
    fun listen() {
        hears = true
        sync()
    }

    fun stop() {
        manager?.unregisterInputDeviceListener(this)
        // Another screen may have taken the session over.
        if (bound?.onRumble === motors) {
            rest()
            bound?.onRumble = null
            bound?.onChange = null
        }
        main.removeCallbacksAndMessages(null)
        mouse.keep(emptySet())
        hardware.stop()
    }

    /** Tells the session which controllers there are. A new session has to hear it too. */
    fun sync() {
        val session = pads()
        if (session !== bound) {
            if (bound?.onRumble === motors) {
                bound?.onRumble = null
                bound?.onChange = null
            }
            held.clear()
            mouse.keep(emptySet())
            bound = session
        }
        if (session == null) {
            follow()
            return
        }
        // Another screen that hears them has the session.
        if (hears) {
            session.onRumble = motors
            session.onChange = change
        }
        val devices = devices().filter(::plays)
        val ids = devices.map { it.id }.toSet()
        held.keys.retainAll(ids)
        fingers.keys.retainAll(ids)
        mouse.keep(ids)
        session.connected(devices.associate { it.id to PcPadKind.of(it.vendorId, it.productId) })
        follow()
    }

    /** What the PC gives and wants now. */
    private fun follow() {
        val session = bound
        val (width, height) = desktop() ?: (0 to 0)
        mouse.setPointer(if (session == null) null else pointer(), width, height, isOnly = session?.gives == false)
        val wishes = if (hears) session?.wishes().orEmpty() else emptyMap()
        // First, as the sensors wait until that is over.
        onTouchpads()
        if (applyAgain || wishes != followed) hardware.apply(wishes)
        applyAgain = false
        followed = wishes
    }

    private var followed: Map<Int, PcPadWish> = emptyMap()
    private var applyAgain = false

    /**
     * Whether there is a touchpad that is heard only while the pointer is captured. Not with a mouse
     * besides, which would no longer work this screen then.
     */
    fun wantsCapture(): Boolean = hears && (bound?.gives == true || bound != null && pointer() != null) &&
        !hasMouse() && hasTouchpad()

    /** Whether a controller here has one. */
    fun hasTouchpad(): Boolean = devices().any(::isTouchpad)

    /** Whether a real mouse or trackpad is attached to this phone right now. */
    fun hasMouse(): Boolean = devices().any {
        // Built-in devices are not mice, whatever they say: Samsung's touchpad mode for the screen
        // is always listed, as a mouse, and the pad said "Mouse captured" on every such phone.
        !it.isVirtual && it.isExternal && !isTouchpad(it) &&
            (it.supportsSource(InputDevice.SOURCE_MOUSE) || it.supportsSource(InputDevice.SOURCE_MOUSE_RELATIVE))
    }

    /** Of a controller. Until it is captured, older versions of Android call it a mouse. */
    private fun isTouchpad(device: InputDevice): Boolean = (device.supportsSource(InputDevice.SOURCE_TOUCHPAD) ||
        device.vendorId == PcPadKind.SONY && device.supportsSource(InputDevice.SOURCE_MOUSE)) &&
        PcPadHardware.padOf(device) != null

    private fun devices(): List<InputDevice> = InputDevice.getDeviceIds().toList().mapNotNull(InputDevice::getDevice)

    /** An event of the captured pointer. False if it is not of a controller. */
    fun onCaptured(event: MotionEvent): Boolean {
        if (!event.isFromSource(InputDevice.SOURCE_TOUCHPAD)) return false
        val part = event.device ?: return false
        val pad = PcPadHardware.padOf(part)?.let(InputDevice::getDevice) ?: return false
        if (pads() == null) return true
        if (!hears || bound !== pads()) listen()
        fingers.getOrPut(pad.id) { PadFingers() }.read(event)?.let { mouse.touch(pad.id, it) }
        val input = input(pad)
        val isClicked = event.actionMasked != MotionEvent.ACTION_CANCEL &&
            event.buttonState and MotionEvent.BUTTON_PRIMARY != 0
        if (input.isClicked != isClicked) {
            input.isClicked = isClicked
            send(pad, input)
        }
        return true
    }

    /** The touchpads are heard no more, and everything else still is. */
    fun captureLost() {
        for ((device, fingers) in fingers) mouse.touch(device, fingers.none())
        for ((device, input) in held) {
            if (!input.isClicked) continue
            input.isClicked = false
            mouse.update(device, input.state())
        }
    }

    /** This screen no longer hears the controllers. */
    fun rest() {
        hears = false
        held.clear()
        fingers.clear()
        mouse.rest()
        bound?.rest()
        follow()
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
            mouse.rest(event.deviceId)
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
        if (!hears || bound !== pads()) listen()
        mouse.update(device.id, input.state())
        return bound?.takes(device.id) == true
    }

    private fun input(device: InputDevice): PadInput = held.getOrPut(device.id) { PadInput(layout(device)) }

    private fun layout(device: InputDevice) = PadLayout(
        triggerKeys = device.hasKeys(KeyEvent.KEYCODE_BUTTON_L2)[0],
        touchpadKey = device.vendorId == PcPadKind.SONY
    ) { axis -> device.getMotionRange(axis, InputDevice.SOURCE_JOYSTICK) != null }

    /** One whose buttons are known by name. The PC could make nothing of the others. */
    private fun plays(device: InputDevice): Boolean = PcPadHardware.plays(device)

    override fun onInputDeviceAdded(deviceId: Int) {
        PcPadHardware.calm.disturb()
        applyAgain = true   // the light or the sensors may have come after their controller
        sync()
    }

    override fun onInputDeviceRemoved(deviceId: Int) {
        PcPadHardware.calm.disturb()
        sync()
    }

    override fun onInputDeviceChanged(deviceId: Int) {
        PcPadHardware.calm.disturb()
        // Its axes may be others now. What is held stays held.
        InputDevice.getDevice(deviceId)?.let { held[deviceId]?.layout = layout(it) }
        applyAgain = true
        sync()
    }

    private fun rumble(deviceId: Int, low: Int, high: Int) {
        if (!hears) return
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
        RUMBLE_MS, if (motor.hasAmplitudeControl()) amplitude(strength) else VibrationEffect.DEFAULT_AMPLITUDE
    )

    companion object {
        private const val RUMBLE_MS = 1000L

        /** A weak one has to be felt as well: a DualShock 4 at 27 % was not. */
        private const val WEAKEST = .45f

        fun amplitude(strength: Int): Int =
            if (strength <= 0) 0 else (255 * WEAKEST + (1 - WEAKEST) * strength).roundToInt().coerceAtMost(255)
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

    /** The touchpad, where it is a pointer to Android. */
    var isClicked = false

    fun state(): PcPadState = axes.copy(
        buttons = keys or hat or (if (isClicked) PcPadState.TOUCHPAD else 0),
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
            code in BUTTONS || code == KeyEvent.KEYCODE_BUTTON_L2 || code == KeyEvent.KEYCODE_BUTTON_R2 ||
                code == KeyEvent.KEYCODE_BUTTON_1
    }
}
