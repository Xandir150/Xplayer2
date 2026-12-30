package com.teleteh.xplayer2.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TrackChoiceTest {
    private val ac3 = "audio/ac3"
    private fun track(language: String?, label: String?, index: Int, mime: String = ac3, channels: Int = 6) =
        TrackChoice(language, label, mime, channels, index)

    /** Four Russian dubs and the original, as in one of the test films. */
    private val film = listOf(
        track("ru", "Red Head Sound", 0), track("ru", "TVShows", 1),
        track("ru", "LostFilm", 2), track("ru", "А. Кашкин", 3), track("en", null, 4),
    )

    @Test fun theSameDubIsFoundAgain() {
        film.forEach { assertEquals(it.index, it.findIn(film)) }
    }

    @Test fun aDubIsKnownByItsNameWhereverItStands() {
        val again = film.reversed().mapIndexed { i, t -> t.copy(index = i) }
        assertEquals(2, film[2].findIn(again))
        assertEquals(0, film[4].findIn(again))
        assertEquals(1, track("RU", "lostfilm ", 0).findIn(listOf(track("en", null, 0), track("ru", "LostFilm", 1))))
    }

    @Test fun ofTracksWithOneNameTheKindAndThenThePlaceDecide() {
        val twice = listOf(
            track("ru", null, 0, "audio/mp4a-latm", 2), track("ru", null, 1), track("ru", null, 2),
        )
        assertEquals(0, twice[0].findIn(twice))
        assertEquals(1, twice[1].findIn(twice))
        assertEquals(2, twice[2].findIn(twice))
        assertEquals(1, track("ru", null, 7).findIn(twice))
    }

    @Test fun aMissingDubLeavesTheLanguage() {
        assertEquals(0, track("ru", "Gone", 3).findIn(film))
        assertNull(track("de", "Gone", 3).findIn(film))
    }

    @Test fun aTrackThatSaysNothingIsKnownByItsPlaceAlone() {
        val silent = listOf(track(null, null, 0), track("", " ", 1))
        assertEquals(1, track(null, null, 1).findIn(silent))
        assertNull(track(null, null, 2).findIn(silent))
        assertNull(track(null, null, 0).findIn(film))
        assertNull(track(null, "Commentary", 0).findIn(silent))
    }

    @Test fun itIsKeptWhole() {
        for (t in film + track(null, null, 5)) {
            assertEquals(t, TrackChoice.fromJson(JSONObject(t.toJson().toString())))
        }
        assertNull(TrackChoice.fromJson(null))
    }

    @Test fun offIsAPickThatMeansNoTrack() {
        assertNull(TrackChoice.OFF.findIn(film))
        assertEquals(TrackChoice.OFF, TrackChoice.fromJson(JSONObject(TrackChoice.OFF.toJson().toString())))
    }
}
