package com.teleteh.xplayer2.player

import org.junit.Assert.assertEquals
import org.junit.Test

class SoundSheetRowsTest {

    private fun surround(spatial: Boolean, spatialActive: Boolean, sub: Boolean, subActive: Boolean) =
        SoundSheetRows.Surround(spatial, spatialActive, sub, subActive)

    @Test
    fun `switching spatial audio on leaves the subwoofer row in its place, inactive`() {
        val rows = SoundSheetRows()
        assertEquals(surround(true, true, true, true), rows.surround(true, true, true))
        assertEquals(surround(true, true, true, false), rows.surround(true, true, false))
        assertEquals(surround(true, true, true, true), rows.surround(true, true, true))
    }

    @Test
    fun `rows stay when the film turns stereo or the headphones go`() {
        val rows = SoundSheetRows()
        rows.surround(true, true, true)
        assertEquals(surround(true, false, true, false), rows.surround(false, false, false))
    }

    @Test
    fun `no row appears in a sheet that opened without it`() {
        val rows = SoundSheetRows()
        assertEquals(surround(false, false, false, false), rows.surround(false, false, false))
        assertEquals(surround(false, true, false, true), rows.surround(true, true, true))
    }

    @Test
    fun `opened with spatial audio on, both rows are there`() {
        assertEquals(surround(true, true, true, false), SoundSheetRows().surround(true, true, false))
    }

    private val two = listOf("Auto" to -1, "English" to 1, "Russian" to 2)

    @Test
    fun `the tracks and the mark stay while the player has none to tell`() {
        val rows = SoundSheetRows()
        assertEquals(SoundSheetRows.Tracks(two, 2), rows.tracks(two, 2))
        // Set up anew: nothing selected, then nothing listed.
        assertEquals(SoundSheetRows.Tracks(two, 2), rows.tracks(two, -1))
        assertEquals(SoundSheetRows.Tracks(two, 2), rows.tracks(listOf("Auto" to -1), -1))
        assertEquals(SoundSheetRows.Tracks(two, 1), rows.tracks(two, 1))
    }

    @Test
    fun `a track that comes or goes does not move the rows`() {
        val rows = SoundSheetRows()
        rows.tracks(two, 1)
        assertEquals(SoundSheetRows.Tracks(two, 1), rows.tracks(two.dropLast(1), 1))
        assertEquals(SoundSheetRows.Tracks(two, 1), rows.tracks(two + ("French" to 3), 1))
    }

    @Test
    fun `the mark follows the track when an earlier one goes`() {
        val rows = SoundSheetRows()
        rows.tracks(two, 2)
        // English went: Russian, still playing, is now the first of the player's tracks.
        assertEquals(SoundSheetRows.Tracks(two, 2), rows.tracks(listOf("Auto" to -1, "Russian" to 1), 1))
    }

    @Test
    fun `a film that lists its tracks late still gets them`() {
        val rows = SoundSheetRows()
        rows.tracks(listOf("Auto" to -1), -1)
        assertEquals(SoundSheetRows.Tracks(two, 1), rows.tracks(two, 1))
    }
}
