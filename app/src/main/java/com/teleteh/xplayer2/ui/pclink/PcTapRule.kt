package com.teleteh.xplayer2.ui.pclink

import kotlin.math.abs

/**
 * Whether lifting the finger ends a tap on [PcLinkInputSurface].
 *
 * A finger that stays put is a tap right up to the moment the long press takes over. The platform's
 * tap timeout is not the limit: it is only about 100 ms, and an ordinary unhurried tap that lasted
 * longer than that, but not long enough for a long press, used to do nothing at all.
 *
 * Pure (no Android types), so it can be unit-tested on the JVM.
 */
internal class PcTapRule(private val longPressTimeoutMs: Long, private val touchSlop: Int) {

    private var possible = false
    private var anchorX = 0f
    private var anchorY = 0f

    /** The first finger went down. */
    fun down() {
        possible = true
    }

    /**
     * Measures the slop from here on. Called again whenever a finger joins or leaves: the tracked
     * point then jumps between a finger and the centroid of two, and that jump is not a movement.
     */
    fun anchor(x: Float, y: Float) {
        anchorX = x
        anchorY = y
    }

    /** True once the tracked point is too far from the anchor to still be a tap. */
    fun isBeyondSlop(x: Float, y: Float): Boolean =
        abs(x - anchorX) > touchSlop || abs(y - anchorY) > touchSlop

    /** The gesture became something else: it moved, the long press fired, or it was abandoned. */
    fun rejectTap() {
        possible = false
    }

    /**
     * True if the last finger lifting after [heldMs] is a tap. One finger needs no time limit here,
     * because the long press itself ends the window. A second finger cancels the long press, so for
     * [maxPointers] of two or more the same length of time is checked instead.
     */
    fun isTap(maxPointers: Int, heldMs: Long): Boolean =
        possible && (maxPointers < 2 || heldMs < longPressTimeoutMs)
}
