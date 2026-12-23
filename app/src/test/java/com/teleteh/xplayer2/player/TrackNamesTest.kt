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

    @Test
    fun `dolby and dts are named with their channels`() {
        assertEquals("Dolby Digital 5.1", TrackNames.soundFormat("audio/ac3", 6))
        assertEquals("Dolby Digital+ 7.1", TrackNames.soundFormat("audio/eac3", 8))
        assertEquals("DTS-HD", TrackNames.soundFormat("audio/vnd.dts.hd", -1))
        // Four channels mean no one layout: Media3 keeps saying "Surround sound" beside the name.
        assertEquals("DTS", TrackNames.soundFormat("audio/vnd.dts", 4))
        assertEquals(null, TrackNames.channelLayout(4))
        assertEquals(null, TrackNames.soundFormat("audio/mp4a-latm", 6))
        assertEquals(null, TrackNames.soundFormat(null, 2))
    }

    @Test
    fun `the format stands after the language and the track's name`() {
        assertEquals(
            listOf("Russian · Dub · Dolby Digital 5.1", "DTS 5.1", "Dolby Digital 2.0"),
            names(
                Track("Russian", "Dub", format = "Dolby Digital 5.1"),
                Track("", null, format = "DTS 5.1"),
                Track("", "Dolby Digital 2.0", format = "Dolby Digital 2.0"),
            ),
        )
    }

    @Test
    fun `tracks that differ in bit rate only are numbered`() {
        assertEquals(
            listOf("Russian · Dolby Digital 5.1 (1)", "Russian · Dolby Digital 5.1 (2)"),
            names(
                Track("Russian", null, format = "Dolby Digital 5.1"),
                Track("Russian", null, format = "Dolby Digital 5.1"),
            ),
        )
    }
}
