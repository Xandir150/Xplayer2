package com.teleteh.xplayer2.ui.pclink

import com.teleteh.xplayer2.data.network.PcLinkInputProtocol
import com.teleteh.xplayer2.data.network.PcLinkInputSender
import com.teleteh.xplayer2.data.network.PcPadState
import com.teleteh.xplayer2.data.network.PcPadTouch
import kotlin.math.hypot
import kotlin.math.min

/**
 * A controller as the mouse of the PC: Options held for a second turns it into one, and back again.
 * What its buttons, sticks and fingers say goes through here on its way to the game.
 *
 * One thread only, on which [after] calls back too.
 */
internal class PcPadMouse(
    private val game: Game,
    /** This controller is a mouse now, or a controller again. */
    private val onChange: (isMouse: Boolean) -> Unit,
    private val nowMs: () -> Long,
    private val after: (delayMs: Long, action: () -> Unit) -> Unit
) {
    interface Game {
        /** Kept with the session, for another screen may go on with it. Any thread. */
        fun isMouse(device: Int): Boolean
        fun setMouse(device: Int, isMouse: Boolean)
        fun state(device: Int, state: PcPadState)
        fun touch(device: Int, touch: PcPadTouch)
    }

    private enum class Held(val bits: Int, val button: Int? = null, val key: Int = 0) {
        LEFT(PcPadState.A or PcPadState.TOUCHPAD or RIGHT_TRIGGER, button = PcLinkInputProtocol.BUTTON_LEFT),
        RIGHT(PcPadState.B or LEFT_TRIGGER, button = PcLinkInputProtocol.BUTTON_RIGHT),
        ARROW_RIGHT(PcPadState.RIGHT, key = 0x4F),
        ARROW_LEFT(PcPadState.LEFT, key = 0x50),
        ARROW_DOWN(PcPadState.DOWN, key = 0x51),
        ARROW_UP(PcPadState.UP, key = 0x52)
    }

    private class Pad {
        var state = PcPadState.REST
        var touch = PcPadTouch.NONE

        /** The triggers that are pulled far enough for a click. */
        var pulled = 0

        /** Down since before the last change, so of no meaning for what the controller is now. */
        var ignored = 0
        var ignoresTouch = false

        /** The press of Options that may still become a long one. The game has not heard of it. */
        var hold: Any? = null

        /** What this controller holds as a mouse. */
        val held = HashSet<Held>()

        /** Its buttons and triggers now. */
        val keys: Int get() = (state.buttons or pulled) and ignored.inv()

        /** What it says now. */
        val seen: PcPadState
            get() = state.copy(
                buttons = state.buttons and ignored.inv(),
                leftTrigger = if (ignored and LEFT_TRIGGER != 0) 0 else state.leftTrigger,
                rightTrigger = if (ignored and RIGHT_TRIGGER != 0) 0 else state.rightTrigger
            )

        /** Of that, what the game hears. */
        val told: PcPadState
            get() = seen.let { if (hold == null) it else it.copy(buttons = it.buttons and PcPadState.START.inv()) }
    }

    private val pads = HashMap<Int, Pad>()
    private var pointer: PcLinkInputSender? = null

    /** The PC has no game controller to give, so there is nothing else to be. */
    @Volatile
    private var isOnly = false

    /** The height of the desktop as a part of its width. */
    private var aspect = 9f / 16
    private var isMoving = false
    private var movedAt = 0L
    private var restX = 0f
    private var restY = 0f
    private var restWheelX = 0f
    private var restWheelY = 0f

    /** Then its turns are none of the game's business. Any thread. */
    fun isMouse(device: Int): Boolean = isOnly || game.isMouse(device)

    /**
     * Null while the PC takes no mouse; it may do so again after a moment, and nothing else changes.
     * The one before has let go of everything itself.
     */
    fun setPointer(pointer: PcLinkInputSender?, width: Int, height: Int, isOnly: Boolean) {
        if (width > 0 && height > 0) aspect = height.toFloat() / width
        if (pointer !== this.pointer) {
            this.pointer = pointer
            for (pad in pads.values) pad.held.clear()
        }
        if (pointer != null && isOnly != this.isOnly) {
            this.isOnly = isOnly
            for ((device, pad) in pads) {
                if (game.isMouse(device)) continue
                letGo(pad)
                turned(device, pad)
            }
        }
        moveOn()
    }

    fun update(device: Int, state: PcPadState) {
        val pad = pads.getOrPut(device, ::Pad)
        val old = pad.keys
        pad.state = state
        pad.pulled = pulled(RIGHT_TRIGGER, state.rightTrigger, pad) or pulled(LEFT_TRIGGER, state.leftTrigger, pad)
        pad.ignored = pad.ignored and (state.buttons or pad.pulled)
        val new = pad.keys
        // Only by itself: with another button it is something that a game asks for.
        if (new == PcPadState.START && old and PcPadState.START == 0 && pointer != null && !isOnly) {
            val press = Any()
            pad.hold = press
            after(HOLD_MS) { if (pads[device]?.hold === press) change(device, pad) }
        }
        val wasShort = pad.hold != null && new != PcPadState.START
        if (wasShort) pad.hold = null
        if (isMouse(device)) {
            // The game gets its Options here too.
            if (wasShort) {
                game.state(device, PcPadState(buttons = PcPadState.START))
                game.state(device, PcPadState.REST)
            }
            press(pad)
            moveOn()
            return
        }
        if (wasShort && new and PcPadState.START == 0) {
            game.state(device, pad.seen.let { it.copy(buttons = it.buttons or PcPadState.START) })
        }
        game.state(device, pad.told)
    }

    /** Let go only well below, or a finger that trembles would click again and again. */
    private fun pulled(trigger: Int, value: Int, pad: Pad): Int =
        if (value >= if (pad.pulled and trigger != 0) RELEASED else PULLED) trigger else 0

    fun touch(device: Int, touch: PcPadTouch) {
        val pad = pads.getOrPut(device, ::Pad)
        val last = pad.touch
        if (touch == last) return
        pad.touch = touch
        if (touch == PcPadTouch.NONE) pad.ignoresTouch = false
        if (!isMouse(device)) {
            if (!pad.ignoresTouch) game.touch(device, touch)
            return
        }
        if (!touch.hasSamePlaces(last)) return
        val was = last.first ?: last.second ?: return
        val now = touch.first ?: touch.second ?: return
        // A touchpad is about twice as wide as it is high.
        move((now.x - was.x) / 65535f * TOUCH_REACH, (now.y - was.y) / 65535f * TOUCH_REACH / 2)
    }

    /** Lets go of everything, for nothing more will be heard. Not a short press of Options. */
    fun rest(device: Int) {
        val pad = pads[device] ?: return
        letGo(pad)
        pads[device] = Pad()
        game.state(device, PcPadState.REST)
        game.touch(device, PcPadTouch.NONE)
    }

    fun rest() = pads.keys.toList().forEach(::rest)

    /** Forgets all others. */
    fun keep(devices: Set<Int>) {
        for (device in pads.keys - devices) pads.remove(device)?.let(::letGo)
    }

    private fun change(device: Int, pad: Pad) {
        if (pointer == null || isOnly) {
            // The link went meanwhile. The game has it as a press that is still held.
            pad.hold = null
            if (!isMouse(device)) game.state(device, pad.told)
            return
        }
        letGo(pad)
        val isMouse = !game.isMouse(device)
        game.setMouse(device, isMouse)
        turned(device, pad)
        moveOn()
        onChange(isMouse)
    }

    /** What is still held means nothing any more, on either side. */
    private fun turned(device: Int, pad: Pad) {
        pad.hold = null
        pad.ignored = pad.state.buttons or pad.pulled
        pad.ignoresTouch = pad.touch != PcPadTouch.NONE
        // The game sees a controller at rest for as long as it is a mouse.
        game.state(device, if (isMouse(device)) PcPadState.REST else pad.told)
        game.touch(device, PcPadTouch.NONE)
    }

    private fun letGo(pad: Pad) {
        for (held in pad.held) tell(held, false)
        pad.held.clear()
    }

    private fun tell(held: Held, down: Boolean) {
        if (held.button != null) pointer?.button(held.button, down) else pointer?.key(held.key, down)
    }

    private fun press(pad: Pad) {
        if (pointer == null) return
        for (held in Held.entries) {
            val isDown = pad.keys and held.bits != 0
            if (isDown == held in pad.held) continue
            if (isDown) pad.held += held else pad.held -= held
            tell(held, isDown)
        }
    }

    /** Both in widths of the desktop. */
    private fun move(dx: Float, dy: Float) {
        val x = restX + dx * PcLinkInputProtocol.ABS_RANGE
        val y = restY + dy * PcLinkInputProtocol.ABS_RANGE / aspect
        restX = x - x.toInt()
        restY = y - y.toInt()
        pointer?.move(x.toInt(), y.toInt())
    }

    /** In notches. */
    private fun wheel(dx: Float, dy: Float) {
        val x = restWheelX + dx * PcLinkInputProtocol.WHEEL_NOTCH
        val y = restWheelY + dy * PcLinkInputProtocol.WHEEL_NOTCH
        restWheelX = x - x.toInt()
        restWheelY = y - y.toInt()
        pointer?.wheel(x.toInt(), y.toInt())
    }

    /** 0..1 each way, slow near the middle. */
    private fun push(stickX: Int, stickY: Int): Pair<Float, Float>? {
        val x = stickX / 32767f
        val y = stickY / 32767f
        val far = hypot(x, y)
        if (far <= DEAD_ZONE) return null
        val strength = min(1f, (far - DEAD_ZONE) / (1 - DEAD_ZONE)).let { it * it } / far
        return x * strength to y * strength
    }

    private fun isPushed(device: Int, pad: Pad): Boolean = isMouse(device) &&
        (push(pad.state.leftX, pad.state.leftY) != null || push(pad.state.rightX, pad.state.rightY) != null)

    /** Goes on for as long as a stick is pushed. */
    private fun moveOn() {
        if (isMoving || pointer == null || pads.none { (device, pad) -> isPushed(device, pad) }) return
        isMoving = true
        movedAt = nowMs()
        after(TICK_MS, ::moveBySticks)
    }

    private fun moveBySticks() {
        isMoving = false
        val now = nowMs()
        // After a pause the pointer goes on from where it is, and does not jump.
        val seconds = min(MOST_MS, now - movedAt) / 1000f
        for ((device, pad) in pads) {
            if (!isMouse(device)) continue
            push(pad.state.leftX, pad.state.leftY)?.let { (x, y) -> move(x * SPEED * seconds, -y * SPEED * seconds) }
            push(pad.state.rightX, pad.state.rightY)?.let { (x, y) ->
                wheel(x * WHEEL_SPEED * seconds, y * WHEEL_SPEED * seconds)
            }
        }
        moveOn()
    }

    companion object {
        const val HOLD_MS = 1000L
        private const val TICK_MS = 8L

        /** Beside the bits of the buttons. */
        private const val LEFT_TRIGGER = 1 shl 20
        private const val RIGHT_TRIGGER = 1 shl 21
        private const val PULLED = 100
        private const val RELEASED = 50
        private const val MOST_MS = 50L

        /** A resting stick is never quite at rest. */
        private const val DEAD_ZONE = .15f

        /** With a stick pushed all the way: widths of the desktop a second, notches of the wheel a second. */
        private const val SPEED = .8f
        private const val WHEEL_SPEED = 14f

        /** Widths of the desktop from one edge of the touchpad to the other. */
        private const val TOUCH_REACH = .6f
    }
}
