package com.teleteh.xplayer2.player

/**
 * Evens out the moments at which a PC's pictures go to the display.
 *
 * A picture is shown at the first refresh after it is ready. When pictures get ready close to the edge
 * of a refresh, a few milliseconds more or less on the way put one of them a refresh early and the
 * next one late, and an even movement jerks. The PC stamps each picture on its own clock, so how much
 * longer than usual one was on its way can be told from the stamps. One that was quicker waits for the
 * moment the slower ones reach, never longer than [MAX_HOLD_NANOS]: no picture is kept in reserve.
 */
internal class PcFramePacer {
    /** Time here minus the PC's stamp, of the last pictures. */
    private val ways = LongArray(MEMORY)
    private val sorted = LongArray(MEMORY)
    private var count = 0

    /** How long the picture stamped [ptsUs] that is ready at [nowNanos] should wait. */
    fun hold(ptsUs: Long, nowNanos: Long): Long {
        val way = nowNanos - ptsUs * 1_000L
        // Another clock, or a way that changed for good: what was known tells nothing any more.
        if (count > 0 && Math.abs(way - ways[(count - 1) % MEMORY]) > FORGET_NANOS) count = 0
        ways[count % MEMORY] = way
        count++
        val known = minOf(count, MEMORY)
        if (known < ENOUGH) return 0L
        System.arraycopy(ways, 0, sorted, 0, known)
        sorted.sort(0, known)
        // Pictures that a stall of the network held up are no measure: waiting for them would slow the
        // catching up after it. Nor is the slowest of the others, a single one would hold back the rest.
        val usual = sorted[known / 2] + STALL_NANOS
        var judged = known
        while (sorted[judged - 1] > usual) judged--
        val early = sorted[(judged - 1) * 9 / 10] - way
        // So early that the wait would not make it even either.
        return if (early > HOPELESS_NANOS) 0L else early.coerceIn(0L, MAX_HOLD_NANOS)
    }

    companion object {
        const val MAX_HOLD_NANOS = 4_000_000L
        private const val STALL_NANOS = 8_000_000L
        private const val HOPELESS_NANOS = 3 * MAX_HOLD_NANOS
        private const val FORGET_NANOS = 250_000_000L
        private const val MEMORY = 60
        private const val ENOUGH = 10
    }
}
