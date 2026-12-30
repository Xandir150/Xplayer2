package com.teleteh.xplayer2.data

/**
 * The source owning a still request. The GL and file workers only read its immutable token,
 * not the Activity's current player, URL or lifecycle state.
 */
internal class FrameCaptureOwner {
    private val lock = Any()
    @Volatile private var epoch = Any()

    fun capture() = Capture(this, epoch)

    /** Main: retire before tearing down the old source, even if the next has the same address. */
    fun retire() = synchronized(lock) { epoch = Any() }

    class Capture internal constructor(private val owner: FrameCaptureOwner, private val epoch: Any) {
        fun isCurrent(): Boolean = owner.epoch === epoch

        /** Only the atomic rename runs here, never bitmap conversion, compression, or GL work. */
        fun publish(rename: () -> Boolean): Boolean = synchronized(owner.lock) {
            if (isCurrent()) rename() else false
        }
    }
}
