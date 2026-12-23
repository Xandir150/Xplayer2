package com.teleteh.xplayer2.data

/** When a film without a poster is given a picture from what is playing, and which frames will do. */
internal object FramePolicy {
    /** About the tenth minute: past the logos and the opening titles. */
    private const val AT_MS = 10 * 60_000L

    /** A shorter video is read this far in. */
    private const val SHARE = 0.4

    /** A pixel this bright or brighter is something to see. */
    private const val LIT = 48

    /** With fewer lit pixels than this share, a frame says nothing: a fade, or a night. */
    private const val MIN_LIT_SHARE = 0.08

    /** The position from which a frame is taken. An unknown duration (a live stream) is zero. */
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
}
