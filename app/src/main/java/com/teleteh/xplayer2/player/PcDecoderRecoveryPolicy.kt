package com.teleteh.xplayer2.player

/**
 * Decides how soon [PcStreamDecoder] may rebuild a codec that died, and when to stop keeping the
 * trouble to itself.
 *
 * A codec can start cleanly and then fail asynchronously on the first unit it is fed. Rebuilding at
 * once is right for a glitch, but a stream the decoder cannot handle fails the same way every time,
 * and the rebuild loop then runs for ever behind black glasses. What separates the two is whether a
 * frame was rendered in between, so that is what clears the count.
 *
 * Pure (no clock, no Android types), so it can be unit-tested on the JVM. Not thread-safe: the
 * decoder calls it under its own lock.
 */
internal class PcDecoderRecoveryPolicy {

    /** Rebuild after [delayMs] (0 = right now), and tell the user first if [report] is set. */
    data class Step(val delayMs: Long, val report: Boolean)

    private var failures = 0

    /** The codec died. Counts the failure and says what to do about it. */
    fun onFailure(): Step {
        if (failures < MAX_COUNTED) failures++
        val delayMs = if (failures == 1) {
            0L
        } else {
            (FIRST_BACKOFF_MS shl (failures - 2)).coerceAtMost(MAX_BACKOFF_MS)
        }
        return Step(delayMs, report = failures >= REPORT_AFTER)
    }

    /** A picture came out, so whatever went wrong before is over. Also for a new format or surface. */
    fun reset() {
        failures = 0
    }

    companion object {
        const val FIRST_BACKOFF_MS = 250L
        const val MAX_BACKOFF_MS = 4_000L

        /** The failure that is first reported: three rebuilds in a row gave no picture. */
        const val REPORT_AFTER = 4

        /** Stops the counter once the back-off is at its cap, so the shift cannot overflow. */
        private const val MAX_COUNTED = 16
    }
}
