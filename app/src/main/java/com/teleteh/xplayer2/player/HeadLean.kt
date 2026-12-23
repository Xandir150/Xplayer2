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

    // The last angles, and those of the usual place of the head: by the gyro and by gravity.
    private var gyro = 0f
    private var gravity = 0f
    private var restGyro = 0f
    private var restGravity = 0f

    // The usual place before this one. It counts until a time, 0 when there is none.
    private var oldGyro = 0f
    private var oldGravity = 0f
    private var oldUntilMs = 0L
    private var visited = false

    private var started = false
    private var fired = false
    private var firedLean = 0f
    private var lastMs = 0L
    private var heldSinceMs = 0L
    private var stillSinceMs = 0L
    private var stillGyro = 0f
    private var stillGravity = 0f

    fun reset() {
        started = false
        clearHold()
        lean = 0f
        oldUntilMs = 0L
        fired = false
    }

    /**
     * Takes the current angles (right is more) and returns the side once its hold is complete. A
     * lean is what both see: a turn with the head bowed looks like one to the gyro, a turn by
     * somebody reclined looks like one to gravity.
     */
    fun update(gyroDeg: Float, gravityDeg: Float, nowMs: Long): Side? {
        gyro = gyroDeg
        gravity = gravityDeg
        if (!started) {
            started = true
            restHere()
            lastMs = nowMs
            restStill(nowMs)
            return null
        }
        // Nobody saw the head for a moment (one screen gave way to another): the usual place is still
        // the same, but a hold has to be done in full on this side of it.
        if (nowMs - lastMs > MAX_GAP_MS) {
            clearHold()
            restStill(nowMs)
        }
        val dt = (nowMs - lastMs).coerceIn(0L, MAX_GAP_MS)
        lastMs = nowMs
        lean = leanFrom(restGyro, restGravity)
        if (abs(gyro - stillGyro) > STILL_DEG || abs(gravity - stillGravity) > STILL_DEG) restStill(nowMs)

        if (nowMs < oldUntilMs && abs(lean) >= START_DEG && abs(leanFrom(oldGyro, oldGravity)) < START_DEG) {
            returnToOldRest(nowMs)
        }
        if (abs(lean) < KEEP_DEG) {
            clearHold()
            fired = false
            // Follows the slow drift and a changing posture, too slowly to eat a lean.
            restGyro += (gyro - restGyro) * dt / REST_FOLLOW_MS
            restGravity += (gravity - restGravity) * dt / REST_FOLLOW_MS
            return null
        }
        if (nowMs - stillSinceMs >= if (fired) NEW_REST_AFTER_GESTURE_MS else NEW_REST_MS) {
            oldGyro = restGyro
            oldGravity = restGravity
            oldUntilMs = Long.MAX_VALUE
            visited = false
            restHere()
            lean = 0f
            clearHold()
            fired = false
            return null
        }
        // Coming back most of the way is enough to lean again.
        if (fired && abs(lean) < minOf(START_DEG, firedLean - COME_BACK_DEG)) fired = false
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
        firedLean = abs(lean)
        return now
    }

    /**
     * Back from a place that had become the usual one: the old one is usual again. The place left
     * behind counts for a while longer, in case this was only a visit; but only once, or somebody
     * who leans again and again would never be understood.
     */
    private fun returnToOldRest(nowMs: Long) {
        val leftGyro = restGyro
        val leftGravity = restGravity
        restGyro = oldGyro
        restGravity = oldGravity
        oldGyro = leftGyro
        oldGravity = leftGravity
        oldUntilMs = when {
            oldUntilMs != Long.MAX_VALUE -> { visited = true; Long.MAX_VALUE }
            visited -> 0L
            else -> nowMs + VISIT_MS
        }
        lean = leanFrom(restGyro, restGravity)
    }

    private fun leanFrom(gyroRest: Float, gravityRest: Float): Float {
        val byGyro = gyro - gyroRest
        val byGravity = gravity - gravityRest
        return when {
            byGyro * byGravity <= 0f -> 0f
            abs(byGyro) < abs(byGravity) -> byGyro
            else -> byGravity
        }
    }

    private fun restHere() {
        restGyro = gyro
        restGravity = gravity
    }

    private fun clearHold() {
        side = null
        progress = 0f
    }

    private fun restStill(nowMs: Long) {
        stillGyro = gyro
        stillGravity = gravity
        stillSinceMs = nowMs
    }

    internal companion object {
        /** A lean starts here and lasts down to [KEEP_DEG], so a hand's tremble does not break it. */
        const val START_DEG = 15f
        const val KEEP_DEG = 10f
        const val MAX_DEG = 60f
        const val BUSY_DEG = 8f
        const val HOLD_MS = 600L
        const val MAX_GAP_MS = 200L
        const val STILL_DEG = 6f
        /** How long after coming back the place left behind still counts as usual. */
        const val VISIT_MS = 10_000L
        /** Leaned and still for this long is how the person sits now, not a gesture. */
        const val COME_BACK_DEG = 10f
        const val NEW_REST_MS = 4_000L
        /** After a gesture it may just be a long hold. */
        const val NEW_REST_AFTER_GESTURE_MS = 10_000L
        const val REST_FOLLOW_MS = 5_000f
    }
}
