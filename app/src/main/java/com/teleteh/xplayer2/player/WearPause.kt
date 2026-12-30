package com.teleteh.xplayer2.player

/**
 * The pause of a film whose glasses were taken off.
 *
 * The pause is soft: nothing is held back, and whatever the viewer does on the phone takes the film
 * out of these rules. So a report that never comes cannot leave a film that refuses to play.
 */
internal class WearPause {

    /** Go on; [stepBack] to see again what ran while the glasses were coming off. */
    data class Resume(val stepBack: Boolean)

    private class Taken(val positionMs: Long, val atMs: Long)

    private var taken: Taken? = null

    /**
     * The glasses' screen went off. [playing] is whether the film runs, or waits to run.
     * @return true when the film is to be paused.
     */
    fun off(playing: Boolean, positionMs: Long, nowMs: Long): Boolean {
        if (!playing) return false
        taken = Taken(positionMs, nowMs)
        return true
    }

    /** The glasses' screen came on. Null when the film is to be left as it is. */
    fun on(positionMs: Long, nowMs: Long): Resume? {
        val was = taken ?: return null
        taken = null
        if (nowMs - was.atMs > LONG_AWAY_MS) return null
        // A seek made meanwhile has chosen the place.
        return Resume(stepBack = kotlin.math.abs(positionMs - was.positionMs) < MOVED_MS)
    }

    /**
     * The viewer played or paused, another film came, or the film is to stay paused.
     * @return true when a pause was waiting for the glasses.
     */
    fun forget(): Boolean = (taken != null).also { taken = null }

    companion object {
        /** After longer than this the viewer starts the film when they are ready. */
        const val LONG_AWAY_MS = 5 * 60_000L

        /** How much of the film is shown again. */
        const val STEP_BACK_MS = 5_000L

        private const val MOVED_MS = 2_000L
    }
}
