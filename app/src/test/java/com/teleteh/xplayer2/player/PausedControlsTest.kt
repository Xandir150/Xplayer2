package com.teleteh.xplayer2.player

import androidx.media3.common.Player
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PausedControlsTest {
    @Test
    fun aPausedFilmIsHeld() {
        assertTrue(PausedControls.held(playWhenReady = false, playbackState = Player.STATE_READY))
        // A seek while paused buffers for a moment: still the same pause.
        assertTrue(PausedControls.held(playWhenReady = false, playbackState = Player.STATE_BUFFERING))
    }

    @Test
    fun aRunningEndedOrFailedFilmIsNotHeld() {
        assertFalse(PausedControls.held(playWhenReady = true, playbackState = Player.STATE_READY))
        assertFalse(PausedControls.held(playWhenReady = false, playbackState = Player.STATE_ENDED))
        assertFalse(PausedControls.held(playWhenReady = false, playbackState = Player.STATE_IDLE))
    }

    @Test
    fun pinnedControlsAndAScreenReaderKeepThem() {
        assertTrue(PausedControls.mustStay(showTimeoutMs = 0, screenReader = false))
        assertTrue(PausedControls.mustStay(showTimeoutMs = 3000, screenReader = true))
        assertFalse(PausedControls.mustStay(showTimeoutMs = 3000, screenReader = false))
    }
}
