package com.teleteh.xplayer2.player

/**
 * Decides how large the renderer draws a film. A device that cannot fill the screen in time loses
 * frames, and motion matters more than sharpness: the picture is then drawn smaller and the display
 * stretches it, with the same colours. It only watches what became of the frames, so it needs no
 * list of devices, and one that keeps up stays at full size.
 *
 * Down is quick. Up is a try after [PROBE_AFTER] windows that kept up. A size is remembered only
 * once a try to leave it has failed: until then the loss may have had a passing cause. Each failed
 * try doubles the wait, and after [MAX_PROBES] of them the remembered size stays.
 */
class PictureLoad(remembered: Memory = Memory()) {

    /**
     * What is kept for the next film: a step of [SCALES], the tries to leave it that failed, and
     * how often even the smallest size did not help.
     */
    data class Memory(val level: Int = 0, val failedProbes: Int = 0, val gaveUp: Int = 0)

    var memory = Memory(
        remembered.level.coerceIn(SCALES.indices),
        remembered.failedProbes.coerceIn(0, MAX_PROBES),
        remembered.gaveUp.coerceAtLeast(0),
    )
        private set
    private var level = memory.level

    /** The share of the screen's width, and of its height, the picture is drawn at. */
    val scale: Float get() = SCALES[level]

    private var lastMs: Long? = null
    private var lastReleased = 0
    private var lastDrawn = 0
    /** The window after a change of size or a break holds the change itself. */
    private var settle = true
    /** A bad window counts two, a good one takes one back: losses in every other window count too. */
    private var badness = 0
    /** Good windows since the size last changed or frames were last lost. */
    private var calm = 0
    private var probing = false
    /** The smallest size lost frames too: the size is not what is wrong, so none smaller is taken. */
    private var sizeIsNoHelp = memory.gaveUp >= MAX_GIVE_UPS

    /** After a break in which there was nothing to count. */
    fun restart() {
        lastMs = null
        settle = true
        badness = 0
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
            return false
        }
        if (settle) {
            settle = false
            return false
        }
        return if (frames - shown > frames * LOST_SHARE) lost() else kept()
    }

    private fun lost(): Boolean {
        badness += 2
        if (badness < BADNESS_TO_STEP) return false
        badness = 0
        calm = 0
        if (probing) {
            probing = false
            // The size we tried to leave is one this device needs.
            memory = Memory(level + 1, memory.failedProbes + 1)
            return to(level + 1)
        }
        if (sizeIsNoHelp) return false
        if (level < SCALES.lastIndex) return to(level + 1)
        sizeIsNoHelp = true
        // Back to what is known: the size learned before, or else full.
        if (memory.level == 0) memory = Memory(gaveUp = memory.gaveUp + 1)
        return level != memory.level && to(memory.level)
    }

    private fun kept(): Boolean {
        badness = (badness - 1).coerceAtLeast(0)
        calm++
        if (probing) {
            if (calm >= PROBE_TRIAL) {
                probing = false
                calm = 0
                // A smaller size holds no more than was proven before.
                if (level < memory.level) memory = Memory(level)
            }
            return false
        }
        // Keeping up at full size: what was given up on had a passing cause.
        if (level == 0 && calm >= PROBE_AFTER && memory.gaveUp > 0) memory = memory.copy(gaveUp = 0)
        if (level == 0) return false
        // A size nothing has proven is left as after a first step; a proven one more rarely.
        val proven = level <= memory.level
        if (proven && memory.failedProbes >= MAX_PROBES) return false
        if (calm < PROBE_AFTER shl if (proven) memory.failedProbes else 0) return false
        probing = true
        calm = 0
        return to(level - 1)
    }

    private fun to(next: Int): Boolean {
        level = next
        settle = true
        return true
    }

    companion object {
        val SCALES = floatArrayOf(1f, 2f / 3f, 0.5f)
        const val WINDOW_MS = 3000L
        /** A window with fewer frames says nothing. */
        const val MIN_FRAMES = 30
        /** Lost frames above this share make a window bad. */
        const val LOST_SHARE = 0.05f
        /** Two bad windows in a row. */
        const val BADNESS_TO_STEP = 4
        /** Good windows before a larger size is tried, and before it is trusted. */
        const val PROBE_AFTER = 10
        const val PROBE_TRIAL = 10
        const val MAX_PROBES = 3
        const val MAX_GIVE_UPS = 2
    }
}
