package com.teleteh.xplayer2.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Telling a stereo pair from an ordinary picture by shape ([SourceLayoutRule]). */
class SourceLayoutRuleTest {

    @Test
    fun `an upright phone recording is an ordinary picture`() {
        // Stored 1920x1080 with a 90 degree rotation, so it is displayed 1080x1920.
        assertEquals(SourceLayoutRule.MONO, SourceLayoutRule.guess(1080, 1920, rotationDegrees = 90))
        // The same shape with the rotation already baked in, as some editors export it.
        assertEquals(SourceLayoutRule.MONO, SourceLayoutRule.guess(1080, 1920))
        assertEquals(SourceLayoutRule.MONO, SourceLayoutRule.guess(1080, 2400))
    }

    @Test
    fun `stacked films are over-under`() {
        assertEquals(SourceLayoutRule.OU, SourceLayoutRule.guess(1920, 2160))   // two 16:9
        assertEquals(SourceLayoutRule.OU, SourceLayoutRule.guess(1440, 2160))   // two 4:3
        assertEquals(SourceLayoutRule.OU, SourceLayoutRule.guess(1920, 1920))
    }

    @Test
    fun `doubled films are side by side and ordinary films are ordinary`() {
        assertEquals(SourceLayoutRule.SBS, SourceLayoutRule.guess(3840, 1080))
        assertEquals(SourceLayoutRule.MONO, SourceLayoutRule.guess(1920, 1080))
        assertEquals(SourceLayoutRule.MONO, SourceLayoutRule.guess(1920, 804))  // scope
    }

    @Test
    fun `missing size is pending and cannot force SBS on a wide panel`() {
        for (shape in listOf(SourceLayoutRule.guess(0, 0), SourceLayoutRule.guess(-1, 720))) {
            assertEquals(SourceLayoutRule.UNKNOWN, shape)
            assertEquals(null, StereoMode.resolve(null, null, shape))
        }
    }

    @Test
    fun `OU metadata wins in either order and a provisional SBS badge never locks it out`() {
        val pending = SourceLayoutRule.UNKNOWN
        val ordinary = SourceLayoutRule.guess(1920, 1080)
        assertEquals(StereoMode.Ou, StereoMode.resolve(null, StereoMode.Ou, pending))
        assertEquals("shown whole until the picture says more", StereoMode.Off, StereoMode.resolve(null, null, ordinary))
        val provisional = StereoMode.resolve(null, null, ordinary, named = StereoMode.Sbs)
        assertEquals(StereoMode.Sbs, provisional)
        assertEquals("the picture knows better than the name", StereoMode.Off,
            StereoMode.resolve(null, null, ordinary, seen = StereoMode.Off, named = StereoMode.Sbs))
        assertEquals("a square film is no pair", StereoMode.Off,
            StereoMode.resolve(null, null, SourceLayoutRule.OU, seen = StereoMode.Off))
        assertEquals("a pair with a careless flat tag", StereoMode.Sbs,
            StereoMode.resolve(null, StereoMode.Off, ordinary, seen = StereoMode.Sbs))
        val manual = StereoMode.restoreManual(provisional!!.code, auto = true)
        assertEquals(null, manual)
        assertEquals(StereoMode.Ou, StereoMode.resolve(manual, StereoMode.Ou, ordinary))
        assertEquals(StereoMode.Ou, StereoMode.resolve(manual, null, SourceLayoutRule.OU))
        assertEquals(StereoMode.Off, StereoMode.resolve(manual, StereoMode.Off, ordinary))
    }

    @Test
    fun `manual and legacy overrides outlive late metadata and display changes`() {
        assertEquals(null, StereoMode.restoreManual(-1, auto = false))
        assertEquals(StereoMode.Off, StereoMode.restoreManual(0, auto = false))
        assertEquals(StereoMode.Ou, StereoMode.restoreManual(1, auto = false))
        val manual = StereoMode.restoreManual(2, auto = false)
        for (wide in listOf(true, false)) {
            assertEquals(StereoMode.Sbs, StereoMode.resolve(manual, StereoMode.Ou, SourceLayoutRule.OU))
        }
    }

    @Test
    fun `an eye sees the shape of the film, also when the pair was squeezed`() {
        assertEquals("full SBS", 1.78f, SourceLayoutRule.eyeAspect(3.56f, sbs = true), 0.01f)
        assertEquals("half SBS", 1.78f, SourceLayoutRule.eyeAspect(1.78f, sbs = true), 0.01f)
        assertEquals("half SBS, scope", 2.4f, SourceLayoutRule.eyeAspect(2.4f, sbs = true), 0.01f)
        assertEquals("full SBS, 4:3", 1.33f, SourceLayoutRule.eyeAspect(2.67f, sbs = true), 0.01f)
        assertEquals("full OU", 1.78f, SourceLayoutRule.eyeAspect(0.89f, sbs = false), 0.01f)
        assertEquals("half OU", 1.78f, SourceLayoutRule.eyeAspect(1.78f, sbs = false), 0.01f)
        assertEquals("full OU, scope", 2.39f, SourceLayoutRule.eyeAspect(1.195f, sbs = false), 0.01f)
        assertEquals("half OU, 4:3: not twice as flat", 1.33f, SourceLayoutRule.eyeAspect(1.33f, sbs = false), 0.01f)
    }

    @Test
    fun `square and upright pictures in a pair keep their width`() {
        assertEquals("full SBS, square eyes", 1f, SourceLayoutRule.eyeAspect(2f, sbs = true, namedFull = true), 0.01f)
        assertEquals("full SBS, upright eyes", 0.5625f, SourceLayoutRule.eyeAspect(1.125f, sbs = true), 0.01f)
        assertEquals("full OU, square eyes", 1f, SourceLayoutRule.eyeAspect(0.5f, sbs = false), 0.01f)
        assertEquals("full OU, upright eyes", 0.5625f, SourceLayoutRule.eyeAspect(0.28125f, sbs = false), 0.01f)
        assertEquals("half SBS of a 2:1 film", 2f, SourceLayoutRule.eyeAspect(2f, sbs = true), 0.01f)
        assertEquals("half OU of an upright film", 0.5625f, SourceLayoutRule.eyeAspect(0.5625f, sbs = false), 0.01f)
        assertEquals("half OU of a tall phone clip", 0.45f, SourceLayoutRule.eyeAspect(0.45f, sbs = false), 0.01f)
    }

    @Test
    fun `a name says when each eye has a whole picture`() {
        listOf(
            "Trip_VR180.mp4", "dive 180x180 LR.mkv", "Film.Full-SBS.mkv", "clip_fsbs.mp4", "Film 3D Full Side by Side",
            "reef_180_LR.mp4", "reef_LR_180.mp4", "reef_180_sbs.mp4", "Film.SBS.Full.mkv", "Film.Full.3D.SBS.mkv",
            "Film.3DFSBS.mkv", "primary:Movies/Trip.VR180.mp4"
        )
            .forEach { assertTrue(it, SourceLayoutRule.namesFullPair(it)) }
        listOf(
            "Film.Half-SBS.mkv", "Film.HSBS.mkv", "Film.2180p.mkv", "Full Metal Jacket.mkv", "Elfsbsk.mp4",
            "Film.SBS.Full HD.mkv", "Film.SBS.FullHD.mkv", "primary:VR180/Film.mkv", "VR180 Film.HSBS.mkv",
            "Film.SBS.180min.mkv", null
        )
            .forEach { assertFalse("$it", SourceLayoutRule.namesFullPair(it)) }
    }

    @Test
    fun `an upright phone and an unfolded one show one picture, a lying phone the pair`() {
        assertEquals(true, SourceLayoutRule.tooNarrowForPair(411, 860))
        assertEquals(true, SourceLayoutRule.tooNarrowForPair(840, 720))
        assertEquals(false, SourceLayoutRule.tooNarrowForPair(860, 411))
    }

    // "Auto" changes the size of the picture while a film plays: the glasses must not change their mode.
    @Test
    fun `every quality of one film is guessed alike`() {
        val films = listOf(3840 to 1080, 1920 to 2160, 1920 to 1080, 1920 to 804, 1440 to 1080)
        for ((width, height) in films) {
            val expected = SourceLayoutRule.guess(width, height)
            for (h in listOf(144, 240, 360, 480, 720, 1080, 1440, 2160)) {
                // Widths as encoders make them: even numbers.
                val w = (h.toLong() * width / height).toInt() and 1.inv()
                assertEquals("$width x $height at $h", expected, SourceLayoutRule.guess(w, h))
            }
        }
    }

    @Test
    fun `where nothing looks at the picture an ordinary tall shape is shown whole`() {
        for ((w, h) in listOf(1080 to 1080, 1080 to 1350, 1080 to 1440)) {
            assertEquals("$w x $h", SourceLayoutRule.MONO, SourceLayoutRule.guess(w, h, watched = false))
            assertEquals("$w x $h in the glasses", SourceLayoutRule.OU, SourceLayoutRule.guess(w, h))
        }
        assertEquals("two 16:9 pictures", SourceLayoutRule.OU, SourceLayoutRule.guess(1920, 2160, watched = false))
        assertEquals(SourceLayoutRule.SBS, SourceLayoutRule.guess(3840, 1080, watched = false))
    }
}
