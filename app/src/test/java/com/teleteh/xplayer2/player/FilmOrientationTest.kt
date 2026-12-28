package com.teleteh.xplayer2.player

import com.teleteh.xplayer2.player.FilmOrientation.AS_HELD
import com.teleteh.xplayer2.player.FilmOrientation.LYING
import com.teleteh.xplayer2.player.FilmOrientation.UPRIGHT
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FilmOrientationTest {

    private fun phone(width: Int, height: Int, stereo: StereoMode? = StereoMode.Off) =
        FilmOrientation.of(onPhone = true, soundOnly = false, width, height, stereo)

    @Test
    fun `a wide film lies down`() {
        assertEquals(LYING, phone(1920, 1080))
        assertEquals(LYING, phone(1918, 804))
        assertEquals("4 by 3", LYING, phone(640, 480))
    }

    @Test
    fun `an upright or square video stays upright`() {
        assertEquals(UPRIGHT, phone(1080, 1920))
        assertEquals(UPRIGHT, phone(1080, 1350))
        assertEquals(UPRIGHT, phone(1080, 1080))
    }

    @Test
    fun `what the phone makes of an untagged clip, from its shape to the screen`() {
        fun clip(width: Int, height: Int) = phone(width, height,
            StereoMode.resolve(null, null, SourceLayoutRule.guess(width, height, watched = false)))
        assertEquals(UPRIGHT, clip(1080, 1080))
        assertEquals(UPRIGHT, clip(1080, 1350))
        assertEquals(UPRIGHT, clip(1080, 1440))
        assertEquals(UPRIGHT, clip(1080, 1920))
        assertEquals(LYING, clip(1920, 1080))
        assertEquals("a stacked film keeps its shape", AS_HELD, clip(1920, 2160))
        assertEquals(AS_HELD, clip(3840, 1080))
    }

    @Test
    fun `the shape of one eye decides for a pair, and the hand turns it`() {
        assertEquals("two full pictures", AS_HELD, phone(3840, 1080, StereoMode.Sbs))
        assertEquals("two squeezed ones", AS_HELD, phone(1920, 1080, StereoMode.Sbs))
        assertEquals("stacked, the frame itself is not wide", AS_HELD, phone(1920, 2160, StereoMode.Ou))
        assertEquals("stacked and squeezed", AS_HELD, phone(1920, 1080, StereoMode.Ou))
        assertEquals("a square frame of two", UPRIGHT, phone(1080, 1080, StereoMode.Sbs))
    }

    @Test
    fun `with the picture in the glasses the phone is an upright remote`() {
        for (stereo in listOf(StereoMode.Off, StereoMode.Sbs, StereoMode.Ou)) {
            assertEquals(UPRIGHT, FilmOrientation.of(onPhone = false, soundOnly = false, 3840, 1080, stereo))
        }
    }

    @Test
    fun `while the size is unknown the screen stays as it is, for a film loaded anew must not turn it`() {
        assertNull(phone(0, 0))
        assertNull("nor before it is known to be a pair or not", phone(1920, 1080, null))
        assertEquals("but not for the glasses", UPRIGHT, FilmOrientation.of(false, false, 0, 0, StereoMode.Off))
    }

    @Test
    fun `sound without a picture is upright, also after a film that lay`() {
        assertEquals(UPRIGHT, FilmOrientation.of(onPhone = true, soundOnly = true, 0, 0, StereoMode.Off))
        assertEquals(UPRIGHT, FilmOrientation.of(onPhone = true, soundOnly = true, 1920, 1080, StereoMode.Off))
    }

    @Test
    fun `a desktop on the phone's own screen turns with the phone, and in the glasses it does not`() {
        assertEquals(FilmOrientation.AS_USER, FilmOrientation.ofDesktop(onPhone = true))
        assertEquals(UPRIGHT, FilmOrientation.ofDesktop(onPhone = false))
    }
}
