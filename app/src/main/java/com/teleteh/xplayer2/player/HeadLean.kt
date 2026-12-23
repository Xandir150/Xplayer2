package com.teleteh.xplayer2.player

import kotlin.math.abs

/**
 * "Lean the head to a shoulder and hold it there": right starts the highlighted item, left goes
 * back. Holding is what tells it from a jerk, a glance or the glasses being put on.
 *
 * The lean is measured from where the head usually is, so it works sitting, reclined or lying. A
 * head that stays leaned becomes the new usual place, and coming back from it is not a gesture.
 */
class HeadLean {

    enum class Side { LEFT, RIGHT }

    /** Where the hold is going; null while the head is not leaned far enough. */
    var side: Side? = null
        private set

    /** How much of the hold is done, 0 to 1. */
    var progress = 0f
        private set

    /** True while the head is on its way or leaned: a nod or a turn seen now belongs to the lean. */
    val busy: Boolean get() = abs(lean) > BUSY_DEG

    private var lean = 0f
    private var rest = 0f
    private var lastRest = Float.NaN
    private var lastRestUntilMs = 0L
    private var started = false
    private var fired = false
    private var lastMs = 0L
    private var heldSinceMs = 0L
    private var stillSinceMs = 0L
    private var stillAt = 0f

    fun reset() {
        started = false
        clearHold()
        lean = 0f
        lastRest = Float.NaN
        fired = false
    }

    /** Takes the current angle (right is more) and returns the side once its hold is complete. */
    fun update(angleDeg: Float, nowMs: Long): Side? {
        if (!started) {
            started = true
            rest = angleDeg
            lastMs = nowMs
            restStill(angleDeg, nowMs)
            return null
        }
        val dt = (nowMs - lastMs).coerceIn(0L, 200L)
        lastMs = nowMs
        lean = angleDeg - rest
        if (abs(angleDeg - stillAt) > STILL_DEG) restStill(angleDeg, nowMs)

        // Back from a place that had become the usual one: the old one is usual again. The other one
        // is remembered for a while, in case this was only a visit, and for good if it was.
        if (nowMs > lastRestUntilMs) lastRest = Float.NaN
        if (!lastRest.isNaN() && abs(lean) >= START_DEG && abs(angleDeg - lastRest) < START_DEG) {
            val left = rest
            rest = lastRest
            lastRest = left
            lastRestUntilMs = if (lastRestUntilMs == Long.MAX_VALUE) nowMs + VISIT_MS else Long.MAX_VALUE
            lean = angleDeg - rest
        }
        if (abs(lean) < KEEP_DEG) {
            clearHold()
            fired = false
            // Follows the slow drift and a changing posture, too slowly to eat a lean.
            rest += lean * dt / REST_FOLLOW_MS
            return null
        }
        if (nowMs - stillSinceMs >= NEW_REST_MS) {
            lastRest = rest
            lastRestUntilMs = Long.MAX_VALUE
            rest = angleDeg
            lean = 0f
            clearHold()
            fired = false
            return null
        }
        if (fired) return null

        val now = if (lean > 0) Side.RIGHT else Side.LEFT
        if (side != now) {
            clearHold()
            // Further than a neck goes: lying down on a side, or glasses in a hand.
            if (abs(lean) !in START_DEG..MAX_DEG) return null
            side = now
            heldSinceMs = nowMs
        }
        if (abs(lean) > MAX_DEG) {
            clearHold()
            return null
        }
        // Only a head that stays put holds: lying down passes through the same angles.
        progress = ((nowMs - maxOf(heldSinceMs, stillSinceMs)).toFloat() / HOLD_MS).coerceAtMost(1f)
        if (progress < 1f) return null
        clearHold()
        fired = true
        return now
    }

    private fun clearHold() {
        side = null
        progress = 0f
    }

    private fun restStill(angleDeg: Float, nowMs: Long) {
        stillAt = angleDeg
        stillSinceMs = nowMs
    }

    internal companion object {
        /** A lean starts here and lasts down to [KEEP_DEG], so a hand's tremble does not break it. */
        const val START_DEG = 15f
        const val KEEP_DEG = 10f
        const val MAX_DEG = 60f
        const val BUSY_DEG = 8f
        const val HOLD_MS = 600L
        const val STILL_DEG = 6f
        /** How long after coming back the place left behind still counts as usual. */
        const val VISIT_MS = 10_000L
        /** Leaned and still for this long is how the person sits now, not a gesture. */
        const val NEW_REST_MS = 4_000L
        const val REST_FOLLOW_MS = 5_000f
    }
}
