package com.teleteh.xplayer2.player

import kotlinx.coroutines.Job
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DepthSessionTest {
    @Test fun `a result must belong to the active attempt and the current movie`() {
        val original = DepthSession(7L)
        assertTrue(original.isCurrent(original, 7L))
        assertFalse(original.isCurrent(null, 7L))
        assertFalse(original.isCurrent(original, 8L))
        assertFalse(original.isCurrent(DepthSession(7L), 7L))
        assertFalse(original.isCurrent(DepthSession(8L), 8L))
    }

    @Test fun `replacing a movie cancels its download without affecting a new attempt`() {
        val original = DepthSession(1L)
        val download = Job()
        original.download = download
        val next = DepthSession(2L)
        val nextDownload = Job()
        next.download = nextDownload

        original.cancelDownload()
        original.cancelDownload()

        assertTrue(download.isCancelled)
        assertNull(original.download)
        assertTrue(nextDownload.isActive)
        next.cancelDownload()
    }
}
