package com.teleteh.xplayer2.player

/**
 * Decides how soon [PcStreamDecoder] may rebuild a codec that died, and when to stop keeping the
 * trouble to itself.
 *
 * A codec can start cleanly and then fail asynchronously on the first unit it is fed. Rebuilding at
 * once is right for a glitch, but a stream the decoder cannot handle fails the same way every time,
 * and the rebuild loop then runs for ever behind black glasses. What separates the two is whether
 * the picture held in between, so [STEADY_MS] of rendering is what clears the count. One frame is
 * not enough: a codec that shows the sync frame and dies on the next unit would never back off.
 *
 * Pure (the caller passes the time, no Android types), so it can be unit-tested on the JVM. Not thread-safe: the
 * decoder calls it under its own lock.
 */
internal class PcDecoderRecoveryPolicy {

    /** Rebuild after [delayMs] (0 = right now), and tell the user first if [report] is set. */
    data class Step(val delayMs: Long, val report: Boolean)

    private var failures = 0

    /** When the current codec's first frame came out, or null before it. */
    private var renderingSinceMs: Long? = null

    /** The codec died. Counts the failure and says what to do about it. */
    fun onFailure(): Step {
        if (failures < MAX_COUNTED) failures++
        renderingSinceMs = null
        val delayMs = if (failures == 1) {
            0L
        } else {
            (FIRST_BACKOFF_MS shl (failures - 2)).coerceAtMost(MAX_BACKOFF_MS)
        }
        return Step(delayMs, report = failures >= REPORT_AFTER)
    }

    /** A frame was rendered at [nowMs], on any monotonic clock. */
    fun onFrameRendered(nowMs: Long) {
        val since = renderingSinceMs ?: nowMs.also { renderingSinceMs = it }
        if (nowMs - since >= STEADY_MS) failures = 0
    }

    /** A new format or surface: what went wrong before says nothing about it. */
    fun reset() {
        failures = 0
        renderingSinceMs = null
    }

    companion object {
        const val FIRST_BACKOFF_MS = 250L
        const val MAX_BACKOFF_MS = 4_000L

        /** How long a codec has to keep rendering before its past failures are forgotten. */
        const val STEADY_MS = 3_000L

        /** The failure that is first reported: three rebuilds in a row gave no lasting picture. */
        const val REPORT_AFTER = 4

        /** Stops the counter once the back-off is at its cap, so the shift cannot overflow. */
        private const val MAX_COUNTED = 16
    }
}
