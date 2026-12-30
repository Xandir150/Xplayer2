package com.teleteh.xplayer2.data.depth

import android.app.ApplicationExitInfo

/**
 * What is kept on disk about loading the depth model on the GPU, whose driver can take the whole
 * app down. [probing] is set for as long as a load runs, so one found set did not finish.
 *
 * Only a failure counts: a crash, a hang or the system killing the app for memory, see [isFailure].
 * An app closed or updated during the load says nothing about the driver. Two failures in a row
 * are a ban. A ban holds until something that could mend it changes, and then gets one more try.
 */
internal data class GpuGuard(
    val probing: Boolean = false,
    /** Loads in a row that failed, before the one that runs. */
    val unfinished: Int = 0,
    /** The setup the ban was made on, see [next], or null without one. */
    val bannedOn: String? = null,
) {
    val banned: Boolean get() = bannedOn != null

    /**
     * The state to write before the next load on [setup], which names what can change whether the
     * driver fails: the system and the GPU library. The GPU is tried unless it is [banned].
     * [harmless]: the load that did not finish was cut short by something that is no failure.
     */
    fun next(setup: String, harmless: Boolean = false): GpuGuard {
        if (bannedOn == setup) return this
        // One failure bans again.
        if (banned) return GpuGuard(probing = true, unfinished = 1)
        val failed = when {
            !probing -> 0
            harmless -> unfinished
            else -> unfinished + 1
        }
        return if (failed >= 2) GpuGuard(bannedOn = setup) else GpuGuard(probing = true, unfinished = failed)
    }

    companion object {
        /** Whether an exit for [reason] can be the driver's doing. Null: the system does not say. */
        fun isFailure(reason: Int?): Boolean = reason == null || reason in FAILURES

        private val FAILURES = setOf(
            ApplicationExitInfo.REASON_UNKNOWN,
            ApplicationExitInfo.REASON_EXIT_SELF,
            ApplicationExitInfo.REASON_SIGNALED,
            ApplicationExitInfo.REASON_LOW_MEMORY,
            ApplicationExitInfo.REASON_CRASH,
            ApplicationExitInfo.REASON_CRASH_NATIVE,
            ApplicationExitInfo.REASON_ANR,
            ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE,
        )
    }
}
