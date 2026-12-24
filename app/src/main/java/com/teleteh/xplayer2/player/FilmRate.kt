package com.teleteh.xplayer2.player

import kotlin.math.abs

/**
 * The film's frames a second, by the times in the film itself: the moments its frames are released
 * at are fitted to the refreshes of the phone's screen, which [ScreenRate] changes. [add] is called on one thread.
 */
internal class FilmRate {
    private var began = 0L
    private var last = 0L
    private var lastStep = 0L
    private var steps = 0
    private var before = 0f

    /** 0 until two counts of [STEPS] frames agree, then kept until two agree on another. Any thread. */
    @Volatile
    var rate = 0f
        private set

    fun add(timeUs: Long) {
        val step = timeUs - last
        val usual = lastStep
        last = timeUs
        lastStep = step
        // A jump, or a frame that was left out: count anew.
        if (step !in STEP_US || step > usual * 3 / 2) {
            began = timeUs
            steps = 0
            return
        }
        if (++steps < STEPS) return
        val measured = steps * 1e6f / (timeUs - began)
        began = timeUs
        steps = 0
        if (abs(measured / before - 1f) < SAME) rate = measured
        before = measured
    }

    companion object {
        const val STEPS = 48
        private const val SAME = 0.003f
        /** From 120 to 10 frames a second. */
        private val STEP_US = 8_000L..100_000L
    }
}
