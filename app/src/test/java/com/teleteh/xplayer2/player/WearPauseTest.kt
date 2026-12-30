package com.teleteh.xplayer2.player

import com.teleteh.xplayer2.player.WearPause.Companion.LONG_AWAY_MS
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Test

class WearPauseTest {
    private val wear = WearPause()

    @Test
    fun `a running film stops at take-off and goes on from a little earlier`() {
        assertTrue(wear.off(playing = true, positionMs = 60_000, nowMs = 0))
        assertEquals(WearPause.Resume(stepBack = true), wear.on(positionMs = 60_000, nowMs = 20_000))
        assertNull(wear.on(positionMs = 60_000, nowMs = 21_000))
    }

    @Test
    fun `a film that the viewer paused stays paused`() {
        assertFalse(wear.off(playing = false, positionMs = 60_000, nowMs = 0))
        assertNull(wear.on(positionMs = 60_000, nowMs = 1_000))
    }

    @Test
    fun `after a long time the film stays paused`() {
        wear.off(playing = true, positionMs = 60_000, nowMs = 0)
        assertNull(wear.on(positionMs = 60_000, nowMs = LONG_AWAY_MS + 1))
    }

    @Test
    fun `just within the long time it goes on`() {
        wear.off(playing = true, positionMs = 60_000, nowMs = 0)
        assertEquals(WearPause.Resume(stepBack = true), wear.on(positionMs = 60_000, nowMs = LONG_AWAY_MS))
    }

    @Test
    fun `a second report of off keeps the first time`() {
        wear.off(playing = true, positionMs = 60_000, nowMs = 0)
        // The film is paused by now.
        assertFalse(wear.off(playing = false, positionMs = 60_000, nowMs = LONG_AWAY_MS))
        assertNull(wear.on(positionMs = 60_000, nowMs = LONG_AWAY_MS + 1))
    }

    @Test
    fun `what the viewer does on the phone takes the film out of our hands`() {
        wear.off(playing = true, positionMs = 60_000, nowMs = 0)
        wear.forget()
        assertNull(wear.on(positionMs = 60_000, nowMs = 1_000))
    }

    @Test
    fun `after a seek it goes on from the chosen place`() {
        wear.off(playing = true, positionMs = 60_000, nowMs = 0)
        assertEquals(WearPause.Resume(stepBack = false), wear.on(positionMs = 300_000, nowMs = 1_000))
    }

    @Test
    fun `glasses that only come on change nothing`() {
        assertNull(wear.on(positionMs = 0, nowMs = 0))
    }
}
