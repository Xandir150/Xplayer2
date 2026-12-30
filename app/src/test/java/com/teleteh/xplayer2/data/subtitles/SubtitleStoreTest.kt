package com.teleteh.xplayer2.data.subtitles

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SubtitleStoreTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun track(text: String, language: String? = "en") =
        Subtitles.Track(text.toByteArray(), "text/vtt", "vtt", language, "VTT")

    @Test
    fun `what was saved for a film is there again`() {
        val saved = SubtitleStore(folder.root).save("smb://pi/a.mkv", listOf(track("one"), track("two", null)))
        val loaded = SubtitleStore(folder.root).load("smb://pi/a.mkv")
        assertEquals(saved, loaded)
        assertEquals("two", File(loaded[1].path).readText())
        assertTrue(SubtitleStore(folder.root).load("smb://pi/b.mkv").isEmpty())
    }

    @Test
    fun `a new save replaces the old one and an empty one removes it`() {
        val store = SubtitleStore(folder.root)
        store.save("film", listOf(track("one"), track("two")))
        store.save("film", listOf(track("three")))
        assertEquals(listOf("three"), store.load("film").map { File(it.path).readText() })
        store.save("film", emptyList())
        assertTrue(store.load("film").isEmpty())
    }

    @Test
    fun `only so many films are kept`() {
        val store = SubtitleStore(folder.root)
        repeat(105) { store.save("film $it", listOf(track("$it"))) }
        assertEquals(100, folder.root.listFiles()!!.size)
        assertEquals(1, store.load("film 104").size)
    }
}
