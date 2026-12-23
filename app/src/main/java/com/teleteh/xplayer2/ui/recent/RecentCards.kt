package com.teleteh.xplayer2.ui.recent

/** How the history is laid out, and what its cards say. */
internal object RecentCards {
    /** A tile is never much narrower than this. */
    private const val TILE_DP = 200

    /** Below this width the film last watched gets a large card of its own. */
    private const val HERO_BELOW_DP = 600

    fun columns(widthDp: Int): Int = (widthDp / TILE_DP).coerceIn(2, 5)

    fun hasHero(widthDp: Int): Boolean = widthDp < HERO_BELOW_DP

    /** The watched part of a film in thousandths; null when there is none to show. */
    fun watched(positionMs: Long, durationMs: Long, completed: Boolean): Int? = when {
        completed -> 1000
        // Not started, or its length is not known: an empty bar says nothing.
        durationMs <= 0 || positionMs <= 0 -> null
        else -> (positionMs.coerceIn(0, durationMs) * 1000 / durationMs).toInt()
    }

    /** Whole minutes still to watch, rounded up; null when that cannot be said. */
    fun minutesLeft(positionMs: Long, durationMs: Long): Long? {
        if (durationMs <= 0 || positionMs <= 0 || positionMs >= durationMs) return null
        return (durationMs - positionMs + 59_999) / 60_000
    }
}
