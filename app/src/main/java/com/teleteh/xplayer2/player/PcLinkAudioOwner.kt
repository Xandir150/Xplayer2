package com.teleteh.xplayer2.player

/**
 * Owns the cast audio lane on the main thread. The network thread may read [current] to submit
 * a chunk, but only main-thread config, teardown and error callbacks change the slot.
 */
internal class PcLinkAudioOwner<T : Any>(private val release: (T) -> Unit) {
    @Volatile
    var current: T? = null
        private set

    fun replace(next: T?) {
        val previous = current
        if (previous === next) return
        // Detach before release: even a synchronous retirement callback no longer owns the slot.
        current = null
        previous?.let(release)
        current = next
    }

    /** A deferred error is allowed to retire only the exact player that reported it. */
    fun releaseIfCurrent(expected: T): Boolean {
        if (current !== expected) return false
        replace(null)
        return true
    }
}
