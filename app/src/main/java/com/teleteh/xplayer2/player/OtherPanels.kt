package com.teleteh.xplayer2.player

/**
 * The external screens beside the one the film is on. A television that was there all along must not
 * take the film from glasses that were taken off.
 *
 * Glasses that change between 2D and 3D come back as a new display, and a slow system may report it
 * a moment before the old one is gone. That is no television, so a screen that was added just
 * before the loss does not count.
 */
internal class OtherPanels {
    var beside: Set<Int> = emptySet()
    /** When a screen was plugged in. One that was there before the player has no entry. */
    private val addedAtMs = HashMap<Int, Long>()

    fun onAdded(id: Int, nowMs: Long) {
        addedAtMs[id] = nowMs
    }

    fun longBefore(lossMs: Long): Set<Int> =
        // Added after the loss is a television that went away and is back.
        beside.filterTo(HashSet()) { id -> addedAtMs[id]?.let { lossMs - it !in 0 until CHANGE_MS } ?: true }

    private companion object {
        /** Longer than the old and the new display of the same glasses are there together. */
        const val CHANGE_MS = 3_000L
    }
}
