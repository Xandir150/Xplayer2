package com.teleteh.xplayer2.data

/** A completed viewing has no resume offset, even if the stream never reported a duration. */
internal data class PlaybackProgress private constructor(val resumeMs: Long, val completed: Boolean) {
    companion object {
        fun from(positionMs: Long, durationMs: Long, ended: Boolean = false): PlaybackProgress {
            // Older entries stored the final position, with no separate completion flag.
            val completed = ended || (durationMs > 0 && positionMs >= durationMs)
            return PlaybackProgress(if (completed) 0L else positionMs.coerceAtLeast(0L), completed)
        }
    }
}
