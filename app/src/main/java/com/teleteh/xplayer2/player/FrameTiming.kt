package com.teleteh.xplayer2.player

/**
 * When a decoded frame belongs on the screen.
 *
 * The player releases a frame up to 50 ms early and stamps it with the moment it is meant for. Drawn
 * as soon as it arrived, it came a refresh early or late at random, and a slow pan stuttered. A
 * stamp further ahead than [AHEAD_NANOS] is no moment of this clock: a PC desktop carries its own,
 * and is shown at once.
 */
internal object FrameTiming {
    private const val AHEAD_NANOS = 100_000_000L
    /** About how long a frame drawn at one refresh takes to be seen. */
    private const val DRAW_NANOS = 30_000_000L
    /** The player releases a frame no earlier than this before its moment. */
    private const val RELEASE_NANOS = 50_000_000L
    private const val SPARE_NANOS = 2_000_000L
    /** NATIVE_WINDOW_TIMESTAMP_AUTO: as if no time was ever given. Pictures are shown in turn. */
    const val IN_TURN = Long.MIN_VALUE
    private val PERIODS = 7_000_000L..17_500_000L

    fun isAhead(stampNanos: Long, nowNanos: Long): Boolean =
        stampNanos - nowNanos in 1..AHEAD_NANOS

    /**
     * True if the frame for [momentNanos] should wait for a later refresh than [refreshNanos].
     * [stepNanos] is the shortest step between the last frames, [drawDelayNanos] how long after a
     * refresh the drawing usually comes. Without a known [periodNanos] nothing waits.
     */
    fun tooEarly(
        momentNanos: Long, stepNanos: Long, refreshNanos: Long, periodNanos: Long, drawDelayNanos: Long
    ): Boolean {
        if (periodNanos !in PERIODS || !isAhead(momentNanos, refreshNanos)) return false
        // The player aims a fifth of a refresh before one, so the distances are 0.2, 1.2, 2.2 …
        // refreshes. The limit lies half way between two of them, or a tremor would flip frames.
        val refreshes = Math.round(DRAW_NANOS.toDouble() / periodNanos - 0.7)
        if (momentNanos - refreshNanos <= (refreshes + 0.7) * periodNanos) return false
        // The queue of the texture keeps one frame, and the next to come overwrites it: this one has
        // to be out of it at the next refresh, before then.
        val nextComes = momentNanos + stepNanos - RELEASE_NANOS
        return nextComes - (refreshNanos + periodNanos) >= maxOf(SPARE_NANOS, drawDelayNanos)
    }

    /**
     * The time to give the display. Always one: the last one given would stay in force. Not the time
     * now: of two pictures that came close together, the display would drop the first.
     */
    fun presentAt(newFrame: Boolean, stampNanos: Long, nowNanos: Long): Long =
        if (newFrame && isAhead(stampNanos, nowNanos)) stampNanos else IN_TURN

    /** The length of a refresh from two that followed each other, or [known] if one was missed. */
    fun period(gapNanos: Long, known: Long): Long = if (gapNanos in PERIODS) gapNanos else known
}

/**
 * The shortest step between the last frames. 25 fps at 72 Hz has six or seven steps of three
 * refreshes and then one of two, so a short memory would miss the one that matters.
 */
internal class FrameSteps {
    private val steps = LongArray(12)
    private var next = 0
    private var last = 0L

    fun shortest(momentNanos: Long): Long {
        steps[next] = momentNanos - last
        next = (next + 1) % steps.size
        last = momentNanos
        return steps.min()
    }
}
