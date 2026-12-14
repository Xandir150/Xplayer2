package com.teleteh.xplayer2.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackProgressTest {
    @Test fun endedRestartsAtZeroEvenWhenDurationIsUnknownOrLonger() {
        for (duration in listOf(-1L, 0L, 60_000L)) {
            val progress = PlaybackProgress.from(59_999L, duration, ended = true)
            assertTrue(progress.completed)
            assertEquals(0L, progress.resumeMs)
            assertEquals(progress, PlaybackProgress.from(0L, duration, progress.completed))
        }
    }

    @Test fun oldEntriesAtOrPastTheEndRestart() {
        for (position in listOf(60_000L, 60_001L)) {
            val progress = PlaybackProgress.from(position, 60_000L)
            assertTrue(progress.completed)
            assertEquals(0L, progress.resumeMs)
        }
    }

    @Test fun incompleteViewingRetainsTheExactOffset() {
        for (duration in listOf(-1L, 0L, 60_000L)) {
            val progress = PlaybackProgress.from(59_999L, duration)
            assertFalse(progress.completed)
            assertEquals(59_999L, progress.resumeMs)
        }
        assertFalse(PlaybackProgress.from(0, 0).completed)
        assertEquals(0L, PlaybackProgress.from(-1, 60_000).resumeMs)
    }
}
