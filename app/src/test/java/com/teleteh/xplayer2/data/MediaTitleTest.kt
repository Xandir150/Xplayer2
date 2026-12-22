package com.teleteh.xplayer2.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaTitleTest {
    @Test fun delayedProbeCannotRenameAnotherFilmOrAReopenedUri() {
        val probe = TitleProbe(1, "content://provider/A")
        assertTrue(probe.matches(1, "content://provider/A"))
        assertFalse(probe.matches(2, "content://provider/B"))
        assertFalse(probe.matches(2, "content://provider/A"))
        assertFalse(probe.matches(1, "content://provider/B"))
        assertFalse(probe.matches(1, null))
    }

    @Test fun providerCanReplaceAnIdButNotAMetadataTitle() {
        assertTrue(needsDisplayName("345", "345"))
        assertTrue(needsDisplayName("msf:345", "345"))
        assertTrue(needsDisplayName(null, "345"))
        assertFalse(needsDisplayName("My Film", "345"))
    }

    @Test fun aTagInTheFileOnlyReplacesANameThatSaysNothing() {
        for (name in listOf("24.mkv", "31.mkv", "video.mp4", "Avatar.mkv", "a8f3c9e1.mkv", "", null)) {
            assertTrue("$name", needsTagTitle("http", name))
        }
        assertFalse(needsTagTitle("https", "Avatar.The.Way.2022.3D.mkv"))
        assertFalse(needsTagTitle("https", "Гадкий я.Полный фильм.mkv"))
        assertFalse(needsTagTitle("smb", "24.mkv"))
        assertFalse(needsTagTitle("file", "24.mkv"))
        assertTrue(needsTagTitle("content", "msf:345"))
    }
}
