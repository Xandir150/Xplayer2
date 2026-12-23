package com.teleteh.xplayer2.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StallTrackerTest {
    private val tracker = StallTracker()

    @Test
    fun theFirstFillIsNotAStop() {
        assertFalse(tracker.buffering(nowMs = 0, playWhenReady = true))
        assertNull(tracker.ready(nowMs = 900))
    }

    @Test
    fun aPlayingFilmThatRunsDryIsAStopAndIsTimed() {
        tracker.ready(nowMs = 0)
        assertTrue(tracker.buffering(nowMs = 5_000, playWhenReady = true))
        assertEquals(3_200L, tracker.ready(nowMs = 8_200))
        assertNull(tracker.ready(nowMs = 9_000))
    }

    @Test
    fun theWaitAfterASeekIsNotAStop() {
        tracker.ready(nowMs = 0)
        tracker.reset()
        assertFalse(tracker.buffering(nowMs = 100, playWhenReady = true))
        assertNull(tracker.ready(nowMs = 700))
    }

    @Test
    fun aStopAfterASeekWithinTheBufferIsStillSeen() {
        tracker.ready(nowMs = 0)
        tracker.reset()
        tracker.buffering(nowMs = 100, playWhenReady = true)
        tracker.ready(nowMs = 120)
        assertTrue(tracker.buffering(nowMs = 60_000, playWhenReady = true))
    }

    @Test
    fun aPausedFilmThatBuffersIsNotAStop() {
        tracker.ready(nowMs = 0)
        assertFalse(tracker.buffering(nowMs = 100, playWhenReady = false))
        assertNull(tracker.ready(nowMs = 700))
    }

    @Test
    fun aSeekDuringAStopForgetsIt() {
        tracker.ready(nowMs = 0)
        tracker.buffering(nowMs = 100, playWhenReady = true)
        tracker.reset()
        assertNull(tracker.ready(nowMs = 700))
    }
}
