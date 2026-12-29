package com.teleteh.xplayer2.data.depth

/**
 * What is kept on disk about loading the depth model on the GPU, whose driver can take the whole
 * app down. [probing] is set for as long as a load runs, so one found set did not finish.
 *
 * That is a crash, or the system killing the app for memory at the wrong moment, so only twice in a
 * row is a ban, until a system update brings another driver. An app that the user closed during the
 * load is no failure of the driver and is not counted.
 */
internal data class GpuGuard(
    val probing: Boolean = false,
    /** Loads in a row that did not finish, before the one that runs. */
    val unfinished: Int = 0,
    /** The system the ban was made on, or null without one. */
    val bannedOn: String? = null,
) {
    val banned: Boolean get() = bannedOn != null

    /**
     * The state to write before the next load on [system]. The GPU is tried unless it is [banned].
     * [closedByUser]: the load that did not finish ended because the user closed the app.
     */
    fun next(system: String, closedByUser: Boolean = false): GpuGuard {
        if (bannedOn == system) return this
        val failed = when {
            banned || !probing -> 0
            closedByUser -> unfinished
            else -> unfinished + 1
        }
        return if (failed >= 2) GpuGuard(bannedOn = system) else GpuGuard(probing = true, unfinished = failed)
    }
}
