package com.teleteh.xplayer2.data.glasses

/**
 * Decides what [XrealImuReader]'s read loop does when a USB read fails.
 *
 * `bulkTransfer` answers a timeout and a disconnect with the same negative value, so one failure
 * says nothing: the glasses go quiet for longer than one read while they switch between 2D and 3D.
 * Only a run of failures with no data in between means the stream is gone.
 *
 * A read that timed out has already waited, but a read on a device that is gone returns at once.
 * The wait is topped up to [minIntervalMs] per attempt, so that case cannot spin the CPU and the
 * loop gives up after about the same time in both.
 *
 * Not thread-safe: it belongs to the one reader thread.
 */
internal class ImuReadFailurePolicy(
    private val maxConsecutiveFailures: Int = 15,
    private val minIntervalMs: Long = 200L,
) {
    private var consecutiveFailures = 0

    /** Data arrived, so the stream is alive and earlier failures no longer count. */
    fun onData() {
        consecutiveFailures = 0
    }

    /**
     * A read failed after [readMs] milliseconds. Returns how long to wait before the next read
     * (0 = read again now), or [GIVE_UP] when the stream should be treated as gone.
     */
    fun onFailure(readMs: Long): Long {
        consecutiveFailures++
        if (consecutiveFailures >= maxConsecutiveFailures) return GIVE_UP
        return (minIntervalMs - readMs).coerceIn(0L, minIntervalMs)
    }

    companion object {
        const val GIVE_UP = -1L
    }
}
