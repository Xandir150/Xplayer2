package com.teleteh.xplayer2.player

import kotlinx.coroutines.Job

/** Main-thread ownership of one conversion attempt. A retry on the same clip gets a new session. */
internal class DepthSession(private val source: Long) {
    var download: Job? = null

    fun isCurrent(active: DepthSession?, generation: Long): Boolean =
        this === active && source == generation

    fun cancelDownload() {
        download?.cancel()
        download = null
    }
}
