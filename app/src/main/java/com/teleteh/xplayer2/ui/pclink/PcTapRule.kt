package com.teleteh.xplayer2.ui.pclink

/**
 * Whether lifting the finger ends a tap on [PcLinkInputSurface].
 *
 * A finger that stays put is a tap right up to the moment the long press takes over. The platform's
 * tap timeout is not the limit: it is only about 100 ms, and an ordinary unhurried tap that lasted
 * longer than that, but not long enough for a long press, used to do nothing at all.
 *
 * Pure (no Android types), so it can be unit-tested on the JVM.
 */
internal class PcTapRule(private val longPressTimeoutMs: Long) {

    private var possible = false

    /** The first finger went down. */
    fun down() {
        possible = true
    }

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
