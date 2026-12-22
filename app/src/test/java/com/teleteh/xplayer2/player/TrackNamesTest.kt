package com.teleteh.xplayer2.player

import com.teleteh.xplayer2.player.TrackNames.Track
import org.junit.Assert.assertEquals
import org.junit.Test

class TrackNamesTest {

    private fun names(vararg tracks: Track) = TrackNames.distinct(tracks.toList(), "forced")

    @Test
    fun `the file's own label tells two tracks of one language apart`() {
        assertEquals(
            listOf("Russian, Stereo · Dub", "Russian, Stereo · Voice-over"),
            names(Track("Russian, Stereo", "Dub"), Track("Russian, Stereo", " Voice-over ")),
        )
    }

    @Test
    fun `forced subtitles are marked once`() {
        assertEquals(
            listOf("Russian · forced", "Russian", "English · Forced"),
            names(Track("Russian", null, true), Track("Russian", null), Track("English", "Forced", true)),
        )
    }

    @Test
    fun `tracks the file does not describe are numbered`() {
        assertEquals(
            listOf("Russian (1)", "English", "Russian (2)"),
            names(Track("Russian", ""), Track("English", null), Track("Russian", null)),
        )
    }

    @Test
    fun `a label that repeats the name is left out`() {
        assertEquals(listOf("Russian"), names(Track("Russian", "russian")))
    }
}
