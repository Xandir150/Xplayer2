package com.teleteh.xplayer2.player

import com.teleteh.xplayer2.data.depth.DepthFrameWorker
import com.teleteh.xplayer2.data.depth.DepthFrameWorker.Generation

/**
 * The film's decoder queue can span a seek. Both discontinuity and release are reported on
 * ExoPlayer's playback thread, in order. The application thread's speculative SEEK event and
 * possibly later SEEK_ADJUSTMENT cannot establish that order.
 */
internal class DepthTimeline {
    // Separate from the pacing queue, which drops entries before depth sees the latched image.
    private val stamps = LongArray(64)
    private val epochs = LongArray(stamps.size)
    private var next = 0
    private var evictedThrough = 0L
    private var released = false
    private var producer: Producer? = null
    @Volatile var oneEyeGeneration: Generation? = null
        private set

    @Volatile var epoch = 1L
        private set
    @Volatile var target: DepthRenderGate? = null
        private set
    /** The epoch of the last picture given to the depth model; 0 before the first one. */
    private var mappedEpoch = 0L

    /** [of] is the epoch the picture was proven in: the player may have moved on since. */
    @Synchronized fun mapped(of: Long) { mappedEpoch = of }

    /** A seek, or another player, since the last picture given to the depth model. */
    @Synchronized fun soughtSinceMapped() = mappedEpoch != 0L && mappedEpoch != epoch

    @Synchronized fun bind(worker: DepthFrameWorker, redraw: () -> Unit): DepthRenderGate =
        DepthRenderGate(this, worker, redraw).also { target = it }

    @Synchronized fun detach() {
        target = null
        oneEyeGeneration = null
    }

    // A display switch replaces the gate while the same worker can still own a frozen map.
    @Synchronized fun changePair(view: DepthRenderGate, pair: Boolean, keepFrozen: Boolean) {
        if (target !== view) return
        if (!pair) {
            if (oneEyeGeneration == null) oneEyeGeneration = view.worker.generation
            return
        }
        if (!keepFrozen && oneEyeGeneration === view.worker.generation) view.worker.invalidate()
        oneEyeGeneration = null
    }

    /** Install both callbacks with the same identity before constructing the next player. */
    fun newProducer(): Producer {
        val next = Producer()
        val view = synchronized(this) {
            val replacing = producer != null
            producer = next
            if (replacing) advance() else null
        }
        view?.redraw?.invoke()
        return next
    }

    private fun advance(): DepthRenderGate? {
        released = false
        epoch++
        return target?.also { it.worker.invalidate() }
    }

    inner class Producer {
        fun release(stamp: Long): Boolean = synchronized(this@DepthTimeline) {
            if (producer !== this) return@synchronized false
            // Never turn an ambiguous stamp into proof by evicting the older occurrence.
            evictedThrough = maxOf(evictedThrough, stamps[next])
            stamps[next] = stamp
            epochs[next] = epoch
            next = (next + 1) % stamps.size
            released = true
            true
        }

        fun discontinuity() {
            val view = synchronized(this@DepthTimeline) {
                // Several selections/periods may report one reset. No picture between them.
                if (producer !== this || !released) return
                advance()
            }
            view?.redraw?.invoke()
        }
    }

    /**
     * MediaCodecVideoRenderer's timed releaseOutputBuffer(index, releaseTimeNs) sets the
     * Surface timestamp (Android M+). Require the actual SurfaceTexture stamp to match.
     * A scheduled release can be later than the next seek's immediate frame. Neither a
     * clock threshold nor the film PTS (which repeats on replay) identifies that frame.
     */
    @Synchronized fun identifies(stamp: Long, expected: Long): Boolean {
        if (expected != epoch || stamp <= evictedThrough) return false
        var found = false
        for (i in stamps.indices) {
            if (stamps[i] != stamp) continue
            if (epochs[i] != expected) return false
            found = true
        }
        return found
    }
}

/** One binding to one GL view. */
internal class DepthRenderGate(
    private val film: DepthTimeline,
    val worker: DepthFrameWorker,
    val redraw: () -> Unit,
) {
    // Main tick, re-armed by EGL recreation or by binding a different view.
    @Volatile private var sent: DepthFrameWorker.Result? = null

    fun takeForUpload(): DepthFrameWorker.Result? {
        val map = worker.latest ?: return null
        if (sent === map || !isCurrent(map.generation)) return null
        sent = map
        return map
    }

    // GL-thread only.
    private var verified = 0L
    private var verifiedStamp = 0L
    private var captured: Generation? = null
    private var texture: Generation? = null
    private var guide: Generation? = null
    private var refinedTexture: Generation? = null

    fun wantsPair(pair: Boolean, frozen: Boolean, latchChanged: Boolean): Boolean {
        // Only the same uninterrupted latch on this surface can keep a frozen pair.
        // Losing proof on the first one-eye draw or the first stereo draw counts too.
        val paused = film.oneEyeGeneration != null
        if (pair && !paused) return true
        if (latchChanged) verified = 0L
        if (pair || !paused) film.changePair(this, pair, keepFrozen = frozen && verified == film.epoch)
        return pair
    }

    fun newSurface() {
        sent = null
        verified = 0L
        captured = null
        texture = null
        guide = null
        refinedTexture = null
    }

    fun isCurrent(generation: Generation) =
        film.target === this && generation === worker.generation

    /** A proven still survives ring eviction. A different stamp needs its own proof. */
    fun picture(stamp: Long, hasFrame: Boolean): Generation? {
        val generation = worker.generation
        val epoch = film.epoch
        if (!hasFrame || film.target !== this) return null
        if (verified != epoch || verifiedStamp != stamp) {
            verified = 0L
            if (!film.identifies(stamp, epoch)) return null
            verifiedStamp = stamp
            verified = epoch
        }
        return generation.takeIf { isCurrent(it) }
    }

    fun shouldCapture(
        generation: Generation, fresh: Boolean, pacing: DepthReadbackGate, now: Long, interval: Long
    ): Boolean {
        if (!isCurrent(generation)) return false
        // A paused seek may release just this one frame, even within the old pacing interval.
        val first = captured !== generation
        // Stopped for the heat (Long.MAX_VALUE): no stream of maps, but a seek has retired the last
        // one and the film would stay flat until the phone cools. One map for where it landed.
        val stopped = interval == Long.MAX_VALUE
        if (stopped && !(first && film.soughtSinceMapped())) return false
        if (first) pacing.reset()
        if (!pacing.shouldCapture(first || fresh, now, if (stopped) 0L else interval)) return false
        captured = generation
        film.mapped(verified)
        return true
    }

    // The guide FBO exists before it contains any valid picture after EGL recreation.
    fun guideCaptured(generation: Generation) {
        if (isCurrent(generation)) guide = generation
    }

    fun canRefine(generation: Generation): Boolean = guide === generation && isCurrent(generation)

    fun uploaded(generation: Generation, refined: Boolean = false) {
        texture = generation
        refinedTexture = if (refined) generation else null
    }

    fun usesRefinedTexture(): Boolean = texture != null && refinedTexture === texture

    fun canDraw(): Boolean = texture?.let { verified == film.epoch && isCurrent(it) } == true
}
