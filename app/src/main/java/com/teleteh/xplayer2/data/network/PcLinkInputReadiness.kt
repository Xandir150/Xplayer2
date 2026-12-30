package com.teleteh.xplayer2.data.network

/** Opaque identity of one actual control/video connection, never reused even by a new client. */
class PcLinkWire internal constructor() {
    // The decoder can still be unwinding an output when the socket ends. Retirement is monotonic
    // and lets it reject that output even before the next Main-thread wire notification arrives.
    @Volatile internal var retired = false
        private set
    internal fun retire() { retired = true }
}

/**
 * A negotiated input grant is not a picture. Keep both facts scoped to one wire and expose the
 * grant only after a renderable picture from that wire reaches the decoder's output surface.
 * Picture readiness is sticky (the desktop may not move); a wire ending is the only reset.
 */
internal class PcLinkInputReadiness(
    private val pads: PcLinkPads,
    private val wake: () -> Unit = {}
) {
    enum class Rendered { STALE, FIRST, CURRENT }

    private val lock = Any()
    @Volatile private var wire: PcLinkWire? = null
    private var ready = false
    private var grant: PcInputAvailability? = null
    private var sender: PcLinkInputSender? = null
    private var inputLive = false

    fun owns(expected: PcLinkWire): Boolean = wire === expected && !expected.retired
    val pictureReady: Boolean get() = synchronized(lock) { wire != null && ready }
    val availability: PcInputAvailability? get() = synchronized(lock) {
        // A real refusal is useful to show immediately; a valid grant before the first picture
        // isn't yet an actionable switch. Do not mislabel it as a refusal or a dead connection.
        if (grant is PcInputAvailability.Live && !ready) null else grant
    }
    val input: PcLinkInputSender? get() = synchronized(lock) { if (inputLive) sender else null }
    val senderForWriter: PcLinkInputSender? get() = synchronized(lock) { sender }

    fun begin(): PcLinkWire = synchronized(lock) {
        resetLocked()
        PcLinkWire().also { wire = it }
    }

    fun end(expected: PcLinkWire? = null) {
        synchronized(lock) {
            if (wire != null && (expected == null || wire === expected)) resetLocked()
        }
    }

    private fun resetLocked() {
        wire?.retire()
        wire = null
        ready = false
        grant = null
        inputLive = false
        sender?.retire()
        sender = null
        // The old receiver releases held input on its own teardown. Pad identity/taken (including
        // held state across reconnect) stays as before, while old wire offers/queues go away.
        pads.discard()
    }

    fun offer(expected: PcLinkWire, received: PcInputOffer?, encrypted: Boolean) {
        synchronized(lock) {
            if (wire !== expected) return
            grant = PcInputAvailability.of(received, encrypted)
            applyLocked()
        }
    }

    fun rendered(expected: PcLinkWire): Rendered = synchronized(lock) {
        if (wire !== expected) return@synchronized Rendered.STALE
        if (ready) return@synchronized Rendered.CURRENT
        ready = true
        applyLocked()
        Rendered.FIRST
    }

    private fun applyLocked() {
        val offer = (grant as? PcInputAvailability.Live)?.offer
        if (offer == null) {
            if (grant == null) return
            if (inputLive) {
                inputLive = false
                // Same wire: the receiver is NOT tearing down, so let go explicitly. Revoke
                // feeding even cached sender references, but keep its releases for the writer.
                sender?.setAccepting(false)
                wake()
            }
            pads.onConfig(null)
            return
        }
        if (!ready) return
        // Repeated same-wire offers (mute/stereo/config): retain sender and pad identity and
        // outstanding releases/departures. Do not configure a pad against a waiting wire.
        pads.onConfig(offer.pads)
        if (sender == null) sender = PcLinkInputSender(offer, wake)
        sender?.setAccepting(true)
        inputLive = true
        pads.changed()
    }
}
