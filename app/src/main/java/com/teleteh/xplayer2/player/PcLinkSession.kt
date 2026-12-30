package com.teleteh.xplayer2.player

import com.teleteh.xplayer2.R

/**
 * How the running PC Link session is doing, for everyone who is not the player.
 *
 * The session itself lives in [PcLinkCast], which [PlayerActivity] owns — the sockets, the codec, the audio track — and that
 * is where it belongs: it is the thing putting a picture on the glasses. But the *phone* is a remote
 * control in this app, and the screen the user watches the numbers on (the PC-Mirror tab, in
 * `MainActivity`) is a different activity in a different task position, often with the player
 * stopped behind it. There is no lifecycle relationship between the two, so there is no
 * `ViewModel`, no binder, no shared owner to hang this on.
 *
 * Hence a process-wide registry, exactly like [GlassesStage] next door and for the same reason: the
 * player is findable by nothing else. It holds no state of its own — the numbers are read straight
 * out of whoever is streaming, on demand — so there is nothing here to go stale, and nothing to keep
 * publishing into while the tab is closed.
 *
 * **Pull, not push.** Readers ask on their own clock (see `PcLinkStatsHistory`). A callback would
 * fire when the numbers *change*, and a desktop that nobody is touching sends no frames for minutes
 * at a time — which is precisely when "0 fps" is the answer the user came to read.
 */
object PcLinkSession {

    /** Where the link is in its own lifecycle, so a reader can say more than a number. */
    enum class Link { CONNECTING, STREAMING, RECONNECTING, FAILED }

    /**
     * One reading of a live session.
     *
     * The throughput fields are **cumulative counters**, not rates: a rate needs two readings and an
     * interval, and the interval belongs to whoever is sampling (the player's own debug overlay and
     * the tab sample at different periods). Counters restart at zero when a session reconnects, so a
     * reader that differences them must floor the result at zero rather than draw a negative dip.
     */
    data class Stats(
        /**
         * Which session these numbers belong to. Monotonic per process: a reader that keeps history
         * across readings uses a change here to know that what it has collected describes a
         * *different* session and must be thrown away — same PC and same address included.
         */
        val sessionId: Long,
        /** The PC's name as the pairing exchange proved it (never as discovery claimed it). */
        val serverName: String,
        val link: Link,
        /** Frames the decoder has actually rendered, cumulative. */
        val framesRendered: Long,
        /** Bytes read off the video socket, cumulative. */
        val videoBytes: Long,
        /** Frames thrown away to catch up, cumulative. */
        val droppedFrames: Long,
        /**
         * Round trip to the PC on the control connection; null until a pong has actually come back,
         * and again whenever there is no client to ask (parked, refused, failed). Never faked as a
         * zero — the clock behind it is millisecond-granular, so a real 0 is a same-millisecond LAN
         * round trip and has to stay tellable from "no reading yet".
         */
        val rttMs: Float?,
        /** Codec short name (`avc`, `hevc`), or null before the server's `config` arrives. */
        val codec: String?,
        val width: Int,
        val height: Int,
        /** `sbs` or `mono` — how the server packs the stream. */
        val stereo: String?,
        /** The width of the desktop one eye sees, see `PcLinkInputProtocol.contentWidthOf`. */
        val contentWidth: Int,
        /** Sample rate of the PC's sound as we are playing it, or 0 when no sound is arriving. */
        val audioRateHz: Int,
        val audioChannels: Int,
        val audioBufferedMs: Int,
        /** Times the audio ran dry: ours (the stream) plus the platform's (the track). */
        val audioDropouts: Long,
        /** (video pts − audio pts) on the server's clock; null until both are known. */
        val audioSkewMs: Long?,
        /** True while the PC's sound is being played here rather than on the PC itself. */
        val audioToGlasses: Boolean,
        /** True when there is sound to route at all — an older server sends none. */
        val audioAvailable: Boolean,
        /**
         * Whether this phone may drive the PC's mouse and keyboard, and when it may not, which of
         * the two reasons applies (`protocol.md` §2.19.1). Null before the server's first `config`.
         *
         * Carried in the stats rather than fetched separately because the remote already samples
         * these once a second and the answer changes about that often: the operator's switch on the
         * PC can flip mid-session, and the row that offers control has to follow it.
         */
        val input: com.teleteh.xplayer2.data.network.PcInputAvailability? = null,
        /**
         * The PC's last `depth` (`protocol.md` §2.20.2) — the only source of truth for the remote's
         * 3D sliders — or null before it has said anything. Null is also the whole answer against a
         * server built before that section: no `depth`, no sliders, not a pixel.
         */
        val depth: com.teleteh.xplayer2.data.network.PcDepthState? = null,
        /**
         * The PC's own figures for the stream it is sending (§2.21), or null before the first
         * `stats` — a dash on the phone, never a made-up zero.
         */
        val pcStats: com.teleteh.xplayer2.data.network.PcStreamStats? = null,
        /** Whether picture and sound arrive encrypted; null while the link has not settled it. */
        val mediaEncrypted: Boolean? = null,
        /** True when they do not, although this PC encrypted them before. */
        val mediaDowngraded: Boolean = false,
        /** Why the link was given up for good, as a string resource, when there is more to say than that. */
        val refusal: Int? = null,
        /** A renderable picture has reached the Surface on this wire, sticky until it retires. */
        val pictureReady: Boolean = false
    ) {
        /** The state line, the same on every screen that has one. */
        val stateText: Int
            get() = when (link) {
                Link.CONNECTING -> R.string.pclink_state_connecting
                Link.STREAMING ->
                    if (mediaDowngraded) R.string.pclink_state_streaming_clear
                    else R.string.pclink_state_streaming
                Link.RECONNECTING -> R.string.pclink_state_reconnecting
                Link.FAILED -> refusal ?: R.string.pclink_state_failed
            }
    }

    /**
     * Whoever is running a session. [PcLinkCast] is the only real implementation; the interface
     * exists so this can be exercised — and the tab's history driven — without an Android runtime.
     */
    interface Host {
        /** This host's session right now, or null when it isn't running one. */
        fun pcLinkStats(): Stats?

        /**
         * Put the PC's sound in the glasses, or hand it back to the PC's own speakers. The wire
         * message that releases the desktop's speakers is the host's business; this only says which
         * way the user wants it.
         */
        fun setPcLinkAudioToGlasses(enabled: Boolean)

        /** End the session and take the desktop off the glasses. */
        fun endPcLink()

        /**
         * Re-anchor the world-fixed desktop dead ahead of wherever the user is looking now. The
         * yaw this is fighting is gyro-integrated and drifts over a long session, so this is a
         * routine gesture rather than an error recovery — which is why the remote offers it as a
         * button *and* as a long-press anywhere on its surface.
         */
        fun recenterPcLink()

        /**
         * The input path of this host's session, or null when it has none (`protocol.md` §2.19).
         *
         * Handed out rather than wrapped in verbs the way audio and re-centre are, because the
         * traffic is nothing like theirs: a drag is sixty batches a second, each one a handful of
         * coalesced samples, and routing every one of them through a registry lookup and a
         * main-thread hop would cost more than the gesture. The caller holds it for the length of a
         * gesture and asks again for the next one — a session that ends in between answers null.
         */
        fun pcLinkInput(): com.teleteh.xplayer2.data.network.PcLinkInputSender? = null

        /** The game controllers of this host's session, or null when it has none. */
        fun pcLinkPads(): com.teleteh.xplayer2.data.network.PcLinkPads? = null

        /** Tells the viewer that a controller is the PC's mouse now, or a controller again. */
        fun showPcLinkPadMode(isMouse: Boolean) = Unit

        /**
         * The 3D-slider path of this host's session (`protocol.md` §2.20.3), or null when it has
         * none. Handed out like [pcLinkInput] and for the same reason: a drag is a stream of values,
         * and the coalescing that turns it into ten messages a second lives in the sender.
         */
        fun pcLinkDepth(): com.teleteh.xplayer2.data.network.PcLinkDepthSender? = null
    }

    private val hosts = ArrayList<Host>()

    /** Main thread only, like the lifecycle callbacks that drive it. */
    fun register(host: Host) {
        if (hosts.none { it === host }) hosts.add(host)
    }

    fun unregister(host: Host) {
        hosts.removeAll { it === host }
    }

    /**
     * The live session, or null when nothing is streaming.
     *
     * There can be more than one registered host — `PlayerActivity` is `singleTop` and a second
     * instance is routine (see [GlassesStage]) — but at most one of them is in PC Link mode, because
     * claiming the glasses evicts the rest. Newest first, so if that invariant ever slips the answer
     * is the session that started last rather than a corpse.
     */
    fun stats(): Stats? = liveHost()?.second

    /** Applies the routing choice to the live session; no-op when there isn't one. */
    fun setAudioToGlasses(enabled: Boolean) {
        liveHost()?.first?.setPcLinkAudioToGlasses(enabled)
    }

    /** Ends the live session; no-op when there isn't one. */
    fun end() {
        liveHost()?.first?.endPcLink()
    }

    /** Re-centres the live session's desktop; no-op when there isn't one. */
    fun recenter() {
        liveHost()?.first?.recenterPcLink()
    }

    /**
     * The live session's input path, or null when there is no session or the PC has not granted
     * input (§2.19.1).
     *
     * Null is the normal answer and the only gate a caller needs: there is nothing to check before
     * asking, and nothing that can be sent once it answers null.
     */
    fun input(): com.teleteh.xplayer2.data.network.PcLinkInputSender? = liveHost()?.first?.pcLinkInput()

    /** Where the phone's game controllers go in the live session, or null when there is none. */
    fun pads(): com.teleteh.xplayer2.data.network.PcLinkPads? = liveHost()?.first?.pcLinkPads()

    fun showPadMode(isMouse: Boolean) {
        liveHost()?.first?.showPcLinkPadMode(isMouse)
    }

    /**
     * The live session's 3D-slider path (§2.20.3), or null when there is no session. Whether there is
     * anything to adjust is a different question, answered by [Stats.depth] — a `set_depth` sent
     * while the PC is not converting still moves its saved slider, so nothing here refuses one.
     */
    fun depth(): com.teleteh.xplayer2.data.network.PcLinkDepthSender? = liveHost()?.first?.pcLinkDepth()

    private fun liveHost(): Pair<Host, Stats>? {
        for (i in hosts.indices.reversed()) {
            val host = hosts[i]
            val stats = host.pcLinkStats() ?: continue
            return host to stats
        }
        return null
    }

    private var nextSessionId = 0L

    /** A fresh id for a session that is starting now. Main thread only. */
    fun newSessionId(): Long = ++nextSessionId
}
