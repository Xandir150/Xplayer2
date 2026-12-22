package com.teleteh.xplayer2.player

/** Where a film starts when several places remember a position. */
internal object ResumePositionRule {
    /**
     * True when Recent was written after the saved state. [savedAtMs] is null for a position that did
     * not come from saved state, which is always the fresher one.
     */
    fun recentIsNewer(savedAtMs: Long?, recentAtMs: Long?): Boolean =
        savedAtMs != null && recentAtMs != null && recentAtMs > savedAtMs

    /** [requestedMs] is negative when the intent asked for no position. */
    fun pick(restoredMs: Long?, requestedMs: Long, recentMs: Long?, recentIsNewer: Boolean): Long = when {
        restoredMs != null && recentIsNewer && recentMs != null -> recentMs
        restoredMs != null -> restoredMs
        requestedMs >= 0L -> requestedMs
        else -> (recentMs ?: 0L).coerceAtLeast(0L)
    }
}
