package com.teleteh.xplayer2.player

import androidx.media3.common.Player

/**
 * A paused film is a picture to look at: its controls leave it after a while. Media3 alone keeps
 * them up for as long as the pause lasts.
 */
object PausedControls {
    const val TIMEOUT_MS = 4000

    /**
     * Whether the film is held, so the controls should count down. A film that has ended or has
     * failed keeps them: there is nothing else to do with it.
     */
    fun held(playWhenReady: Boolean, playbackState: Int): Boolean =
        !playWhenReady && (playbackState == Player.STATE_READY || playbackState == Player.STATE_BUFFERING)

    /**
     * Whether the controls have to stay after all. [showTimeoutMs] is the player view's own: zero
     * means they are pinned, as beside a half folded screen or under an open list. A screen reader
     * walks the controls at its own pace.
     */
    fun mustStay(showTimeoutMs: Int, screenReader: Boolean): Boolean = showTimeoutMs <= 0 || screenReader
}
