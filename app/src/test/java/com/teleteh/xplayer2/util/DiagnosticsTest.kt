package com.teleteh.xplayer2.util

import com.teleteh.xplayer2.data.SourceType
import com.teleteh.xplayer2.util.Diagnostics.Screen
import com.teleteh.xplayer2.util.Diagnostics.Setup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticsTest {
    private val air = Screen("Air 2 Pro", 3840, 1080, "direct", builtIn = false)

    @Test
    fun `glasses in 2D and in 3D are the same setup`() {
        val flat = Setup(listOf("XREAL Air 2 Pro 3318:0432"), listOf(air.copy(width = 1920)))
        val wide = Setup(listOf("XREAL Air 2 Pro 3318:0432"), listOf(air))
        assertEquals(flat.key, wide.key)
    }

    @Test
    fun `the parameters say what is plugged in, and none for what is not`() {
        val p = Setup(emptyList(), listOf(air)).params()
        assertEquals("none", p["glasses"])
        assertEquals("Air 2 Pro", p["screen"])
        assertEquals("3840x1080", p["screen_size"])
        assertEquals("direct", p["screen_sink"])
        assertEquals("external", p["screen_taken"])
    }

    @Test
    fun `no value is longer than Analytics takes`() {
        val long = Setup(listOf("x".repeat(300)), emptyList()).params()
        assertEquals(100, long.getValue("glasses").length)
    }

    @Test
    fun `the same setup is sent once a day`() {
        val day = 24 * 60 * 60 * 1000L
        assertTrue(Diagnostics.isDue(0L, 5L))
        assertFalse(Diagnostics.isDue(1_000L, 1_000L + day - 1))
        assertTrue(Diagnostics.isDue(1_000L, 1_000L + day))
        assertTrue(Diagnostics.isDue(1_000L, 500L)) // the clock was set back
    }

    @Test
    fun `nothing plugged in is nothing to send`() {
        assertTrue(Setup(emptyList(), emptyList()).isEmpty)
    }

    @Test
    fun `a film's source says the kind of place, never the place`() {
        assertEquals("file", Diagnostics.filmSource(SourceType.LOCAL, "content", false))
        assertEquals("smb", Diagnostics.filmSource(SourceType.NETWORK, "smb", true))
        assertEquals("ftp", Diagnostics.filmSource(SourceType.NETWORK, "FTP", true))
        assertEquals("home_network", Diagnostics.filmSource(SourceType.NETWORK, "http", true))
        assertEquals("web", Diagnostics.filmSource(SourceType.NETWORK, "https", false))
        assertEquals("youtube", Diagnostics.filmSource(SourceType.YOUTUBE, "https", false))
        assertEquals("other", Diagnostics.filmSource(SourceType.UNKNOWN, "rtsp", false))
    }

    @Test
    fun `a screen named by its owner is not named`() {
        assertEquals("other", Diagnostics.screenName(false, "Anna's TV"))
        assertEquals("XREAL Air 2 Pro", Diagnostics.screenName(true, "XREAL Air 2 Pro"))
    }

    @Test
    fun `values of a film are short words from a small set`() {
        assertEquals("hevc", Diagnostics.codecName("video/hevc"))
        assertEquals("unknown", Diagnostics.codecName(null))
        assertEquals("1920x1080", Diagnostics.sizeName(1920, 1080))
        assertEquals("unknown", Diagnostics.sizeName(0, 0))
        assertEquals("under_2s", Diagnostics.loadTimeName(1_999))
        assertEquals("2_to_5s", Diagnostics.loadTimeName(2_000))
        assertEquals("over_10s", Diagnostics.loadTimeName(10_000))
    }

}
