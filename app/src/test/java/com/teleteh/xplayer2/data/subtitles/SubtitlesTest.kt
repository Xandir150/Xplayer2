package com.teleteh.xplayer2.data.subtitles

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitlesTest {
    private fun video(name: String) = name.endsWith(".mkv")

    @Test
    fun `the files named like the film are its own`() {
        val names = listOf(
            "Film.mkv", "film.srt", "Film.ru.srt", "Film.ko.smi", "Film 2.srt", "Filmography.srt",
            "Film.jpg", "Film.txt",
        )
        assertEquals(
            listOf("film.srt", "Film.ko.smi", "Film.ru.srt"),
            Subtitles.beside("Film.mkv", names, ::video)
        )
    }

    @Test
    fun `one that fits another film better is left to it`() {
        val names = listOf("Show.mkv", "Show.Extra.mkv", "Show.srt", "Show.Extra.srt", "Show.Extra.en.srt", "Show.en.srt")
        assertEquals(listOf("Show.srt", "Show.en.srt"), Subtitles.beside("Show.mkv", names, ::video))
        assertEquals(
            listOf("Show.Extra.srt", "Show.Extra.en.srt"),
            Subtitles.beside("Show.Extra.mkv", names, ::video)
        )
    }

    @Test
    fun `the word after the film's name says the language`() {
        assertEquals("ko", Subtitles.languageTag("Film.mkv", "Film.ko.smi"))
        assertEquals("eng", Subtitles.languageTag("Film.mkv", "film.ENG.sdh.srt"))
        assertEquals("en", Subtitles.languageTag("Film.mkv", "Film.sdh.en.srt"))
        assertNull(Subtitles.languageTag("Film.mkv", "Film.srt"))
        assertNull(Subtitles.languageTag("Film.mkv", "Film.forced.srt"))
    }

    @Test
    fun `a file in another encoding reaches the player in utf 8`() {
        val srt = "1\n00:00:01,000 --> 00:00:02,000\nПривет, как дела у тебя сегодня?\n"
        val track = Subtitles.read("a.SRT", srt.toByteArray(charset("windows-1251")), "en-US", null, null).single()
        assertEquals(srt, String(track.bytes, Charsets.UTF_8))
        assertEquals("application/x-subrip", track.mime)
        assertEquals("SRT", track.label)
    }

    @Test
    fun `sami is handed over as subrip`() {
        val track = Subtitles.read(
            "a.smi", "<SAMI><BODY><SYNC Start=0>Hi</BODY></SAMI>".toByteArray(), "en", "ko", null
        ).single()
        assertEquals("srt", track.extension)
        assertEquals("ko", track.language)
        assertEquals("SMI", track.label)
        assertTrue("-->" in String(track.bytes))
    }

    @Test
    fun `what cannot be shown gives no track`() {
        assertTrue(Subtitles.read("a.srt", ByteArray(0), "en", null, null).isEmpty())
        assertTrue(Subtitles.read("a.srt", "no times here".toByteArray(), "en", null, null).isEmpty())
        // Media3 fails the whole film on a WebVTT file without its first line.
        assertTrue(Subtitles.read("a.vtt", "<html>404</html>".toByteArray(), "en", null, null).isEmpty())
        assertTrue(Subtitles.read("a.ass", "<html>404</html>".toByteArray(), "en", null, null).isEmpty())
        val vtt = "\uFEFFWEBVTT\n\n00:00.000 --> 00:01.000\nHi\n"
        assertEquals(1, Subtitles.read("a.vtt", vtt.toByteArray(), "en", null, null).size)
        assertTrue(Subtitles.read("a.txt", "-->".toByteArray(), "en", null, null).isEmpty())
        assertTrue(Subtitles.read("a.srt", ByteArray(Subtitles.MAX_BYTES + 1), "en", null, null).isEmpty())
    }
}
