package com.teleteh.xplayer2.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A server that reads its library again gives its addresses to other films. */
class SavedFilmsTest {
    private val hour = 3_600_000L

    private fun url(id: Int) = "http://192.168.1.100:8200/MediaItems/$id.mkv"

    private fun entry(id: Int, title: String, duration: Long, position: Long = 1_000L, at: Long = 1L) =
        RecentEntry(url(id), title, position, duration, at)

    private fun settle(entries: List<RecentEntry>, id: Int, title: String?, duration: Long) =
        SavedFilms.settle(entries, OpenedFilm(url(id), title, duration))

    @Test fun theSameFilmKeepsWhatIsSaved() {
        val entries = listOf(entry(24, "Alien", hour))
        assertNull(settle(entries, 24, "Alien", hour))
        assertNull(settle(entries, 24, null, hour))
        // The name can come from the file one time and from the server the next.
        assertNull(settle(entries, 24, "Alien 1979", hour))
        // The same name with a slightly or a very different length: the file was replaced.
        assertNull(settle(entries, 24, "Alien", hour + 90_000))
        // Nobody named it, and the length is as good as the same.
        assertNull(settle(entries, 24, null, hour + 40))
    }

    @Test fun anEntryWithoutALengthIsLeftAlone() {
        assertNull(settle(listOf(entry(24, "Alien", 0)), 24, "Heat", hour))
        assertNull(settle(listOf(entry(24, "Alien", hour)), 24, "Heat", 0))
    }

    @Test fun anotherFilmAtTheAddressGetsNothingAndTheOldOneWaits() {
        val settled = settle(listOf(entry(24, "Alien", hour)), 24, "Heat", 2 * hour)!!
        assertNull(settled.saved)
        assertTrue(settled.replaced)
        assertTrue(SavedFilms.isMoved(settled.entries.single()))
        assertEquals("Alien", settled.entries.single().title)
        assertEquals(listOf(url(24) to settled.entries.single().uri), settled.pictureMoves)
    }

    @Test fun fromTheHistoryTheLengthAloneTells() {
        assertNotNull(settle(listOf(entry(24, "Alien", hour)), 24, null, hour + 60_000))
    }

    @Test fun episodesOfAlmostTheSameLengthAreToldApartByName() {
        assertNotNull(settle(listOf(entry(24, "Show S01E01", hour)), 24, "Show S01E02", hour + 500))
    }

    @Test fun aFilmAtANewAddressTakesItsDataAlong() {
        val other = entry(7, "Heat", 2 * hour)
        val settled = settle(listOf(entry(24, "Alien", hour, position = 5_000), other), 31, "Alien", hour)!!
        assertEquals(url(31), settled.saved?.uri)
        assertEquals(5_000L, settled.saved?.lastPositionMs)
        assertEquals(listOf(settled.saved, other), settled.entries)
        assertEquals(listOf(url(24) to url(31)), settled.pictureMoves)
    }

    @Test fun titleAndLengthHaveToMatchExactly() {
        val entries = listOf(entry(24, "Alien", hour))
        assertNull(settle(entries, 31, "Alien", hour + 1))
        assertNull(settle(entries, 31, "Aliens", hour))
        assertNull(settle(entries, 31, null, hour))
        // The end of an address is no name.
        assertNull(settle(listOf(entry(24, "24.mkv", hour)), 31, "24.mkv", hour))
    }

    @Test fun allFilmsFindTheirDataAfterTheServerNumberedThemAnew() {
        var entries = listOf(entry(1, "A", hour, 11), entry(2, "B", hour + 60_000, 22), entry(3, "C", hour + 120_000, 33))
        fun open(id: Int, title: String, duration: Long): RecentEntry? {
            val settled = settle(entries, id, title, duration)!!
            entries = settled.entries
            return settled.saved
        }
        assertEquals(11L, open(2, "A", hour)?.lastPositionMs)
        assertEquals(22L, open(3, "B", hour + 60_000)?.lastPositionMs)
        assertEquals(33L, open(1, "C", hour + 120_000)?.lastPositionMs)
        assertEquals(setOf(url(1), url(2), url(3)), entries.map { it.uri }.toSet())
    }

    @Test fun ofTwoEntriesTheLastPlayedIsTaken() {
        val entries = listOf(entry(1, "A", hour, 11, at = 1), entry(2, "A", hour, 22, at = 2))
        assertEquals(22L, settle(entries, 3, "A", hour)?.saved?.lastPositionMs)
    }

    @Test fun filesOnTheDeviceAndOnDrivesAreNamedByTheirAddress() {
        val file = RecentEntry("content://media/24", "Alien", 1, hour, 1)
        assertNull(SavedFilms.settle(listOf(file), OpenedFilm(file.uri, null, 2 * hour)))
        assertNull(settle(listOf(file), 31, "Alien", hour))
    }

    @Test fun anAddressWithTheNameOfTheFilmStaysItsOwn() {
        // A recording that has grown since, or a better copy under the same name.
        for (name in listOf("Evening%20News%20Friday.ts?token=1", "%D0%9E%D0%B4%D0%B8%D0%BD%20%D0%B4%D0%BE%D0%BC%D0%B0.mkv")) {
            val uri = "http://nas/films/$name"
            val saved = RecentEntry(uri, "News", 1_000, hour, 1)
            assertNull(SavedFilms.settle(listOf(saved), OpenedFilm(uri, null, 2 * hour)))
        }
    }

    @Test fun aFilmFromAServiceKeepsItsOwnRow() {
        val vk = RecentEntry("https://vk.com/video1_2", "Alien", 1_000, hour, 1, sourceType = SourceType.VK)
        assertNull(settle(listOf(vk), 31, "Alien", hour))
        val youTube = RecentEntry("https://www.youtube.com/watch?v=abc", "Alien", 1_000, hour, 1, sourceType = SourceType.NETWORK)
        assertNull(settle(listOf(youTube), 31, "Alien", hour))
    }

    @Test fun anAddressWithTheNumberInItsQueryIsCheckedToo() {
        for (address in listOf("http://nas/get_video.php?id=24", "http://nas/get_video?id=24")) {
            val saved = RecentEntry(address, "Alien", 1_000, hour, 1)
            assertNotNull(SavedFilms.settle(listOf(saved), OpenedFilm(address, "Heat", 2 * hour)))
        }
    }
}
