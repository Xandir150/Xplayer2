package com.teleteh.xplayer2.player

/**
 * A phone that is put to sleep turns the glasses off with it: Android has one power state for its own
 * screen and the one on the cable. To the player that looks as if the glasses were taken off, which
 * ends the film. This tells the two apart: the film waits for the phone, and the glasses get a moment
 * to light up again after it. Times are of a clock that goes on in sleep.
 */
internal class SleepHold {

    enum class Verdict {
        /** Sleep has nothing to do with it. */
        NONE,

        /** The phone sleeps: hold the film. */
        HOLD,

        /** The phone is awake, the glasses not yet: ask again in a moment. */
        WAIT,

        /** The glasses are on again after a short sleep. */
        BACK,

        /** On again, but after so long that nobody may be watching. */
        BACK_LATE,
    }

    private var asleepAtMs: Long? = null
    private var awakeAtMs: Long? = null

    /** Whether a film waits for the phone now. */
    val isHolding: Boolean get() = asleepAtMs != null

    fun judge(awake: Boolean, panelOn: Boolean, nowMs: Long): Verdict {
        if (panelOn) {
            val since = asleepAtMs ?: return Verdict.NONE
            forget()
            return if (nowMs - since <= SHORT_SLEEP_MS) Verdict.BACK else Verdict.BACK_LATE
        }
        if (!awake) {
            if (asleepAtMs == null) asleepAtMs = nowMs
            awakeAtMs = null
            return Verdict.HOLD
        }
        if (asleepAtMs == null) return Verdict.NONE
        val awakeSince = awakeAtMs ?: nowMs.also { awakeAtMs = it }
        if (nowMs - awakeSince < PANEL_WAKE_MS) return Verdict.WAIT
        forget() // taken off or unplugged meanwhile
        return Verdict.NONE
    }

    fun forget() {
        asleepAtMs = null
        awakeAtMs = null
    }

    companion object {
        /** Glasses need a second or two to show a picture again. */
        const val PANEL_WAKE_MS = 8_000L
        const val SHORT_SLEEP_MS = 10 * 60_000L
    }
}
