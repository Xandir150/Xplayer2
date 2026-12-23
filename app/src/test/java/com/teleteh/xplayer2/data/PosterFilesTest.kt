package com.teleteh.xplayer2.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class PosterFilesTest {
    @get:Rule val folder = TemporaryFolder()

    private fun dir() = File(folder.root, "posters")

    private fun PosterFiles.save(target: File, text: String) =
        write(target) { it.write(text.toByteArray()); true }

    @Test fun picturesAreStillThereAfterARestart() {
        PosterFiles(dir()).run { assertTrue(save(frame("content://a"), "frame")) }
        // A new instance is all a restarted app has.
        assertEquals("frame", PosterFiles(dir()).find("content://a")?.readText())
    }

    @Test fun aDoubtAboutAFrameOutlivesARestartAndGoesWithTheFilm() {
        PosterFiles(dir()).markUnsure("a", true)
        val files = PosterFiles(dir())
        assertTrue(files.isUnsure("a"))
        assertEquals(Kept.NOTHING, files.kept("a"))
        files.markUnsure("a", false)
        assertFalse(files.isUnsure("a"))
        files.markUnsure("a", true)
        files.delete("a")
        assertFalse(files.isUnsure("a"))
    }

    @Test fun aPosterBeatsAFrame() {
        val files = PosterFiles(dir())
        files.save(files.frame("a"), "frame")
        files.save(files.poster("a"), "poster")
        assertEquals("poster", files.find("a")?.readText())
    }

    @Test fun theFirstFrameGivesWayToEveryOther() {
        val files = PosterFiles(dir())
        assertEquals(Kept.NOTHING, files.kept("a"))
        files.save(files.firstFrame("a"), "first")
        assertEquals(Kept.FIRST_FRAME, files.kept("a"))
        assertEquals("first", files.find("a")?.readText())
        files.save(files.frame("a"), "frame")
        assertEquals("frame", files.find("a")?.readText())
        files.save(files.poster("a"), "poster")
        assertEquals(Kept.POSTER, files.kept("a"))
        files.delete("a")
        assertEquals(Kept.NOTHING, files.kept("a"))
    }

    @Test fun picturesMoveWithTheirFilmAndLeaveNothingOfTheOneBefore() {
        val files = PosterFiles(dir())
        files.save(files.frame("a"), "frame of a")
        files.markUnsure("a", true)
        files.save(files.poster("b"), "poster of b")
        files.move("b", "waiting")
        files.move("a", "b")
        assertEquals("frame of a", files.find("b")?.readText())
        assertTrue(files.isUnsure("b"))
        assertNull(files.find("a"))
        assertEquals("poster of b", files.find("waiting")?.readText())
        // Nothing to move takes the place of what was there.
        files.move("nothing", "b")
        assertNull(files.find("b"))
    }

    @Test fun removingAFilmTakesItsPicturesAndNoOthers() {
        val files = PosterFiles(dir())
        files.save(files.frame("a"), "1")
        files.save(files.poster("a"), "2")
        files.save(files.frame("b"), "3")
        files.delete("a")
        assertNull(files.find("a"))
        assertEquals("3", files.find("b")?.readText())
    }

    @Test fun pruningKeepsTheFilmsOfTheHistory() {
        val files = PosterFiles(dir())
        files.save(files.frame("kept"), "1")
        files.save(files.poster("gone"), "2")
        files.keepOnly(listOf("kept", "never-had-one"))
        assertEquals("1", files.find("kept")?.readText())
        assertNull(files.find("gone"))
    }

    @Test fun aFailedWriteLeavesNothingBehind() {
        val files = PosterFiles(dir())
        assertFalse(files.write(files.frame("a")) { false })
        assertFalse(files.write(files.frame("a")) { throw IOException("disk full") })
        assertNull(files.find("a"))
        assertTrue(dir().listFiles().orEmpty().isEmpty())
    }
}
