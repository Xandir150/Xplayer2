package com.teleteh.xplayer2.data

/** What picture a film has. */
internal enum class Kept { NOTHING, FIRST_FRAME, FRAME, POSTER }

/** When a film without a poster is given a picture from what is playing, and which frames will do. */
internal object FramePolicy {
    enum class Look { DONE, WAIT, TAKE_FIRST, TAKE_BETTER }

    /**
     * What to do now. A film gets its first good frame as soon as it plays, and later one from
     * further in, past the logos. Not before it is [settled] whether the film is a pair: both
     * halves in one picture would stay for ten minutes. A picture taken
     * before that was [known] is [unsure], and is taken again once it is.
     */
    fun look(
        kept: Kept, positionMs: Long, durationMs: Long, settled: Boolean, known: Boolean = true, unsure: Boolean = false,
    ): Look = when {
        kept == Kept.POSTER -> Look.DONE
        kept == Kept.FRAME -> if (!unsure) Look.DONE else if (known && positionMs >= captureAfterMs(durationMs)) Look.TAKE_BETTER else Look.WAIT
        !settled -> Look.WAIT
        positionMs >= captureAfterMs(durationMs) -> Look.TAKE_BETTER
        kept == Kept.NOTHING || (unsure && known) -> Look.TAKE_FIRST
        else -> Look.WAIT
    }

    /** About the tenth minute: past the logos and the opening titles. */
    private const val AT_MS = 10 * 60_000L

    /** A shorter video is read this far in. */
    private const val SHARE = 0.4

    /** A pixel this bright or brighter is something to see. */
    private const val LIT = 48

    /** Pixels that differ less than this from their average, on average, show no picture. */
    private const val FLAT = 6

    /** With fewer lit pixels than this share, a frame says nothing: a fade, or a night. */
    private const val MIN_LIT_SHARE = 0.08

    /** The position from which the better frame is taken. An unknown duration (a live stream) is zero. */
    fun captureAfterMs(durationMs: Long): Long =
        if (durationMs > 0) minOf(AT_MS, (durationMs * SHARE).toLong()) else AT_MS

    /** Darker than this in every pixel, a row belongs to a black bar. */
    private const val BAR = 24

    /** How many rows a wide film's black bars take at the top and at the bottom alike; 0 without any. */
    fun barHeight(argb: IntArray, width: Int): Int {
        if (width <= 0 || argb.size < width) return 0
        val height = argb.size / width
        fun black(row: Int): Boolean {
            for (i in row * width until (row + 1) * width) if (luma(argb[i]) >= BAR) return false
            return true
        }
        // More than a quarter on each side is a dark picture, not a bar.
        val most = height / 4
        var bar = 0
        while (bar <= most && black(bar) && black(height - 1 - bar)) bar++
        return if (bar > most) 0 else bar
    }

    private fun luma(p: Int): Int =
        (((p shr 16) and 0xFF) * 54 + ((p shr 8) and 0xFF) * 183 + (p and 0xFF) * 19) shr 8

    /** Whether [argb] pixels are black or almost black. */
    fun isNearlyBlack(argb: IntArray): Boolean {
        if (argb.isEmpty()) return true
        var lit = 0
        for (p in argb) {
            if (luma(p) >= LIT) lit++
        }
        return lit < argb.size * MIN_LIT_SHARE
    }

    /** Whether [argb] pixels are all about alike: a fade to white, a plain screen. */
    fun isFlat(argb: IntArray): Boolean {
        if (argb.isEmpty()) return true
        // By colour, not by brightness alone: red beside green is something to see.
        fun spread(shift: Int): Long {
            val mean = argb.sumOf { ((it shr shift) and 0xFF).toLong() } / argb.size
            return argb.sumOf { kotlin.math.abs(((it shr shift) and 0xFF) - mean) } / argb.size
        }
        return spread(16) < FLAT && spread(8) < FLAT && spread(0) < FLAT
    }
}
