package com.teleteh.xplayer2.ui.files

import com.teleteh.xplayer2.data.RecentEntry
import com.teleteh.xplayer2.data.SourceType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalFilmsTest {

    private fun entry(
        uri: String,
        source: SourceType = SourceType.LOCAL,
        stereoMode: Int = -1,
        framePacking: Int? = null,
    ) = RecentEntry(
        uri = uri, title = uri, lastPositionMs = 0, durationMs = 0, lastPlayedAt = 0,
        sourceType = source, stereoMode = stereoMode, framePacking = framePacking,
    )

    @Test
    fun `only files of this device, in the order of the history`() {
        val other = SourceType.entries.first { it != SourceType.LOCAL }
        val films = localFilms(listOf(entry("content://b"), entry("smb://x", other), entry("content://a")))
        assertEquals(listOf("content://b", "content://a"), films.map { it.uri })
    }

    @Test
    fun `the 3D mark follows the chosen mode, else what the file says`() {
        assertTrue(isStereo(entry("u", stereoMode = 1)))
        assertTrue(isStereo(entry("u", stereoMode = 2)))
        assertFalse(isStereo(entry("u", stereoMode = 0, framePacking = 3)))
        assertTrue(isStereo(entry("u", framePacking = 3)))
        assertFalse(isStereo(entry("u")))
    }
}
