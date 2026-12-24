package com.teleteh.xplayer2.player

/**
 * Decides how large the renderer draws its picture. A device that cannot fill the screen in time
 * loses frames of the film, and motion matters more than sharpness: the picture is then drawn
 * smaller and the display stretches it, with the same colours. It only watches what became of the
 * frames, so it needs no list of devices, and one that keeps up stays at full size.
 *
 * Down is quick. Up is a try after a calm while; each try that loses frames again doubles the wait,
 * and after [MAX_PROBES] of them the size stays.
 */
class PictureLoad(remembered: Memory = Memory(0, 0)) {

    /** What is worth keeping for the next film: a step of [SCALES] and the tries that failed. */
    data class Memory(val level: Int, val failedProbes: Int)

    var memory = Memory(remembered.level.coerceIn(SCALES.indices), remembered.failedProbes.coerceAtLeast(0))
        private set
    private var level = memory.level

    /** The share of the screen's width, and of its height, the picture is drawn at. */
    val scale: Float get() = SCALES[level]

    private var lastMs: Long? = null
    private var lastReleased = 0
    private var lastDrawn = 0
    /** The window after a change of size or a break holds the change itself. */
    private var settle = true
    private var badWindows = 0
    private var calmSinceMs: Long? = null
    private var probeSinceMs: Long? = null
    /** A step down that has not yet shown that it helps. */
    private var untried = false
    /** The smallest size lost frames too: the size is not what is wrong. */
    private var givenUp = false

    /** Starts the count anew, after a break in which there was nothing to count. */
    fun restart() {
        lastMs = null
        settle = true
        badWindows = 0
        calmSinceMs = null
    }

    /**
     * The film's frames since the player began, at [nowMs]: how many were handed to the screen and
     * how many were drawn. [hz] is the screen's refresh rate. To be asked every [WINDOW_MS].
     * True if [scale] is another one now.
     */
    fun sample(nowMs: Long, released: Int, drawn: Int, hz: Float): Boolean {
        val since = lastMs
        val frames = released - lastReleased
        val shown = drawn - lastDrawn
        lastMs = nowMs
        lastReleased = released
        lastDrawn = drawn
        if (since == null) return false
        val ms = nowMs - since
        // A window that says nothing: the app slept, the film stood, nobody drew, or the film ran
        // faster than the screen can show.
        if (ms > 2 * WINDOW_MS || frames < MIN_FRAMES || shown <= 0 || (hz > 0 && frames * 1000f / ms > hz * 1.05f)) {
            badWindows = 0
            calmSinceMs = null
            return false
        }
        if (settle) {
            settle = false
            return false
        }
        return if (frames - shown > frames * LOST_SHARE) lost() else kept(since, nowMs)
    }

    private fun lost(): Boolean {
        calmSinceMs = null
        if (++badWindows < BAD_WINDOWS) return false
        badWindows = 0
        if (probeSinceMs != null) {
            probeSinceMs = null
            memory = memory.copy(failedProbes = memory.failedProbes + 1)
            return to(level + 1)
        }
        if (givenUp) return false
        if (level < SCALES.lastIndex) {
            untried = true
            return to(level + 1)
        }
        givenUp = true
        untried = false
        return level != 0 && to(0)
    }

    private fun kept(since: Long, nowMs: Long): Boolean {
        badWindows = 0
        if (untried) {
            untried = false
            memory = memory.copy(level = level)
        }
        probeSinceMs?.let {
            if (nowMs - it >= PROBE_TRIAL_MS) {
                probeSinceMs = null
                memory = Memory(level, 0)
            }
            return false
        }
        if (level == 0 || givenUp || memory.failedProbes >= MAX_PROBES) return false
        val calm = calmSinceMs ?: since.also { calmSinceMs = it }
        if (nowMs - calm < PROBE_AFTER_MS shl memory.failedProbes) return false
        probeSinceMs = nowMs
        return to(level - 1)
    }

    private fun to(next: Int): Boolean {
        level = next
        settle = true
        calmSinceMs = null
        return true
    }

    companion object {
        val SCALES = floatArrayOf(1f, 2f / 3f, 0.5f)
        const val WINDOW_MS = 3000L
        /** A window with fewer frames says nothing. */
        const val MIN_FRAMES = 30
        /** Lost frames above this share make a window bad. */
        const val LOST_SHARE = 0.05f
        const val BAD_WINDOWS = 2
        const val PROBE_AFTER_MS = 120_000L
        const val PROBE_TRIAL_MS = 30_000L
        const val MAX_PROBES = 3
    }
}
