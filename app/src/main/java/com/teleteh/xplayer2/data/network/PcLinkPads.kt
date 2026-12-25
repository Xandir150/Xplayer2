package com.teleteh.xplayer2.data.network

import org.json.JSONObject

/**
 * `input.pads` of `hello` and `config`: how many game controllers can be given to the PC at a time.
 * In `config`, [max] 0 means that the PC cannot make a virtual one now. It is still told which
 * controllers the phone has, and the phone keeps them for itself.
 */
data class PcPadOffer(val max: Int, val rumble: Boolean) {
    fun toJson(): JSONObject = JSONObject().put("max", max).put("rumble", rumble)

    companion object {
        /** Null for any other shape: junk is no offer, and never the end of a session. */
        fun parse(value: Any?): PcPadOffer? {
            val obj = value as? JSONObject ?: return null
            val max = (obj.opt("max") as? Int)?.takeIf { it in 0..255 } ?: return null
            return PcPadOffer(max, obj.opt("rumble") == true)
        }
    }
}

/** The state of one controller, with the bits and ranges of XInput: up and right are positive. */
data class PcPadState(
    val buttons: Int = 0,
    val leftTrigger: Int = 0,
    val rightTrigger: Int = 0,
    val leftX: Int = 0,
    val leftY: Int = 0,
    val rightX: Int = 0,
    val rightY: Int = 0,
) {
    val atRest: Boolean get() = this == REST

    /** Whether [next] may take the place of this one unsent: no press or release would be lost. */
    fun yieldsTo(next: PcPadState): Boolean = buttons == next.buttons &&
        (leftTrigger >= PRESSED) == (next.leftTrigger >= PRESSED) &&
        (rightTrigger >= PRESSED) == (next.rightTrigger >= PRESSED)

    companion object {
        val REST = PcPadState()
        private const val PRESSED = 128

        const val UP = 1
        const val DOWN = 2
        const val LEFT = 4
        const val RIGHT = 8
        const val START = 16
        const val BACK = 32
        const val LEFT_STICK = 64
        const val RIGHT_STICK = 128
        const val LEFT_SHOULDER = 256
        const val RIGHT_SHOULDER = 512
        const val GUIDE = 1024
        const val TOUCHPAD = 2048
        const val A = 4096
        const val B = 8192
        const val X = 16384
        const val Y = 32768

        /** -1..1 as Android gives it. */
        fun stick(value: Float): Int = when {
            value.isNaN() -> 0
            value < 0f -> (value * 32768f).toInt().coerceAtLeast(-32768)
            else -> (value * 32767f).toInt().coerceAtMost(32767)
        }

        fun trigger(value: Float): Int = if (value.isNaN()) 0 else (value * 255f + .5f).toInt().coerceIn(0, 255)
    }
}

/** The names of the controllers that the PC tells apart. The rest is "generic". */
object PcPadKind {
    const val GENERIC = "generic"
    const val SONY = 0x054c

    fun of(vendor: Int, product: Int): String = when (vendor) {
        0x045e -> if (product in XBOX_360) "xbox360" else "xbox"
        SONY -> when (product) {
            0x05c4, 0x09cc, 0x0ba0 -> "dualshock4"
            0x0ce6, 0x0df2 -> "dualsense"
            else -> GENERIC
        }
        0x057e -> if (product == 0x2009) "switchpro" else GENERIC
        0x28de -> "steam"
        else -> GENERIC
    }

    private val XBOX_360 = setOf(0x028e, 0x028f, 0x0291, 0x02a1, 0x0719)
}

/**
 * The controllers of this phone in one session with a PC. The screen reports what happens to them,
 * the control writer takes what is due. Without clock or sockets, so each rule has a unit test.
 *
 * A state is the whole controller. It replaces an unsent one only where no press or release is lost,
 * and is repeated while anything is held: the PC lets go of a controller that is silent for a second.
 */
class PcLinkPads(private val wake: () -> Unit = {}) {

    private class Pad(val number: Int, val kind: String) {
        var state = PcPadState.REST
        var sentAt = 0L
        var announced = false
    }

    private val lock = Any()
    private val pads = LinkedHashMap<Int, Pad>()
    private val queue = ArrayList<PcInputEvent>()
    private var offer: PcPadOffer? = null

    /**
     * How many controllers belong to the PC. Unlike the offer it outlives a loss of the link: B
     * pressed in the middle of a game must not turn into Back while the app connects again.
     */
    private var taken = 0

    /** Plays `pad_rumble`: the device, the slow motor and the fast one, 0..255 each. Any thread. */
    @Volatile
    var onRumble: ((device: Int, low: Int, high: Int) -> Unit)? = null

    /** Each `config` replaces the offer, and is answered with every controller there is. */
    fun onConfig(received: PcPadOffer?) {
        synchronized(lock) {
            val before = offer
            offer = received
            taken = received?.max ?: 0
            // Presses from before must not arrive in what may be a new controller of the PC. That one
            // is gone still has to be said.
            if (received != before) queue.removeAll { it !is PcInputEvent.PadGone }
            if (received == null) {
                // The PC goes on with this session and may still hold what was pressed.
                if ((before?.max ?: 0) > 0) for (pad in pads.values) {
                    if (pad.announced) queue += PcInputEvent.Pad(pad.number, PcPadState.REST)
                }
                for (pad in pads.values) pad.announced = false
            }
            // What is held now is not followed while the PC does not take it, and would be old later.
            for (pad in pads.values) if (pad.number >= taken) pad.state = PcPadState.REST
            if (received != null) {
                for (pad in pads.values) announceLocked(pad)
            }
        }
        wake()
    }

    /** The controllers that are connected now, by the device's id, with their kind. */
    fun connected(devices: Map<Int, String>) {
        var changed = false
        synchronized(lock) {
            for (device in pads.keys - devices.keys) {
                val pad = pads.remove(device)!!
                queue.removeAll { it.padNumber() == pad.number }
                if (pad.announced) queue += PcInputEvent.PadGone(pad.number)
                changed = true
            }
            for ((device, kind) in devices) {
                if (device in pads) continue
                val taken = pads.values.map { it.number }
                val number = (0 until MOST).firstOrNull { it !in taken } ?: break
                val pad = Pad(number, kind)
                pads[device] = pad
                announceLocked(pad)
                changed = true
            }
        }
        if (changed) wake()
    }

    /** False if this controller is the phone's own. True also while the link is being restored. */
    fun state(device: Int, state: PcPadState): Boolean {
        synchronized(lock) {
            val pad = pads[device] ?: return false
            if (pad.number >= taken) return false
            if (pad.state == state) return true
            pad.state = state
            if (!forwardedLocked(pad)) return true
            enqueueLocked(pad)
        }
        wake()
        return true
    }

    /** The screen no longer hears the controllers, so nothing may stay pressed on the PC. */
    fun rest() {
        var changed = false
        synchronized(lock) {
            for (pad in pads.values) {
                if (pad.state.atRest) continue
                pad.state = PcPadState.REST
                if (forwardedLocked(pad)) {
                    enqueueLocked(pad)
                    changed = true
                }
            }
        }
        if (changed) wake()
    }

    fun rumble(number: Int, low: Int, high: Int) {
        val device = synchronized(lock) { pads.entries.firstOrNull { it.value.number == number }?.key } ?: return
        onRumble?.invoke(device, low, high)
    }

    /** Whether [drain] has more than a repetition. */
    fun hasNews(): Boolean = synchronized(lock) { queue.isNotEmpty() }

    /** What has to go out at [nowMs], or null. */
    fun drain(nowMs: Long): List<PcInputEvent>? = synchronized(lock) {
        for (pad in pads.values) {
            if (!forwardedLocked(pad)) continue
            if (queue.any { it is PcInputEvent.Pad && it.i == pad.number }) pad.sentAt = nowMs
            else if (!pad.state.atRest && nowMs - pad.sentAt >= REPEAT_MS) {
                queue += PcInputEvent.Pad(pad.number, pad.state)
                pad.sentAt = nowMs
            }
        }
        if (queue.isEmpty()) null else ArrayList(queue).also { queue.clear() }
    }

    /** How long until [drain] has a repeated state, or null if everything is at rest. */
    fun dueInMs(nowMs: Long): Long? = synchronized(lock) {
        pads.values.filter { forwardedLocked(it) && !it.state.atRest }
            .minOfOrNull { (it.sentAt + REPEAT_MS - nowMs).coerceAtLeast(0) }
    }

    /** The session has ended. The controllers stay for the next one, which has to be told anew. */
    fun discard() = synchronized(lock) {
        offer = null
        queue.clear()
        for (pad in pads.values) pad.announced = false
    }

    private fun forwardedLocked(pad: Pad): Boolean = pad.number < (offer?.max ?: 0)

    private fun announceLocked(pad: Pad) {
        val offer = offer ?: return
        // With 0 the PC only shows which controllers there are.
        if (offer.max != 0 && pad.number >= offer.max) {
            pad.announced = false
            return
        }
        queue += PcInputEvent.PadKind(pad.number, pad.kind)
        pad.announced = true
        if (offer.max > 0) queue += PcInputEvent.Pad(pad.number, pad.state)
    }

    private fun enqueueLocked(pad: Pad) {
        val last = queue.indexOfLast { it.padNumber() == pad.number }
        val unsent = queue.getOrNull(last) as? PcInputEvent.Pad
        if (unsent != null && unsent.state.yieldsTo(pad.state)) queue.removeAt(last)
        queue += PcInputEvent.Pad(pad.number, pad.state)
        // Only a link that has stalled gets here. What a game needs then is the present, and the
        // newest state is always the last.
        if (queue.size > UNSENT_MOST) {
            val old = queue.withIndex().indexOfFirst { (at, event) ->
                event is PcInputEvent.Pad && queue.indexOfLast { it.padNumber() == event.i } > at
            }
            if (old >= 0) queue.removeAt(old)
        }
    }

    private fun PcInputEvent.padNumber(): Int? = when (this) {
        is PcInputEvent.Pad -> i
        is PcInputEvent.PadKind -> i
        is PcInputEvent.PadGone -> i
        else -> null
    }

    companion object {
        /** The most controllers this app forwards, as it says in `hello`. */
        const val MOST = 4
        const val REPEAT_MS = 250L
        private const val UNSENT_MOST = 256
    }
}
