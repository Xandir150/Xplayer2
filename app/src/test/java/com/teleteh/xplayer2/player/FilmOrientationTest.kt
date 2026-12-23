package com.teleteh.xplayer2.player

import com.teleteh.xplayer2.player.FilmOrientation.AS_HELD
import com.teleteh.xplayer2.player.FilmOrientation.LYING
import com.teleteh.xplayer2.player.FilmOrientation.UPRIGHT
import org.junit.Assert.assertEquals
import org.junit.Test

class FilmOrientationTest {

    private fun phone(width: Int, height: Int, stereo: StereoMode = StereoMode.Off) =
        FilmOrientation.of(onPhone = true, width, height, stereo)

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
            assertEquals(UPRIGHT, FilmOrientation.of(onPhone = false, 3840, 1080, stereo))
        }
    }

    @Test
    fun `glasses plugged in and removed during a film turn the phone up and back`() {
        assertEquals(LYING, FilmOrientation.of(onPhone = true, 1920, 1080, StereoMode.Off))
        assertEquals(UPRIGHT, FilmOrientation.of(onPhone = false, 1920, 1080, StereoMode.Off))
        assertEquals(LYING, FilmOrientation.of(onPhone = true, 1920, 1080, StereoMode.Off))
    }

    @Test
    fun `before the size is known nothing turns`() {
        assertEquals(UPRIGHT, phone(0, 0))
    }
}
