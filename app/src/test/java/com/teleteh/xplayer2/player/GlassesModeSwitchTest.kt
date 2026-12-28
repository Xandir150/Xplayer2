package com.teleteh.xplayer2.player

import com.teleteh.xplayer2.data.glasses.GlassesController.Brand
import com.teleteh.xplayer2.data.glasses.GlassesProtocol
import com.teleteh.xplayer2.player.GlassesModeSwitch.Verdict.GONE
import com.teleteh.xplayer2.player.GlassesModeSwitch.Verdict.WAIT
import org.junit.Assert.assertEquals
import org.junit.Test

class GlassesModeSwitchTest {
    private val flat = GlassesProtocol.MCU_DISPLAY_MODE_1920x1080_60
    private val wide = GlassesProtocol.MCU_DISPLAY_MODE_3840x1080_90_SBS

    private fun judge(
        requested: Long? = null, lost: Long = 1_300, usb: Boolean = true,
        before: Int? = flat, now: Int? = flat, brand: Brand? = Brand.XREAL,
    ) = GlassesModeSwitch.judge(brand, requested, lost, usb, before, now)

    @Test fun `glasses taken off stop the film at once`() = assertEquals(GONE, judge())

    @Test fun `a pulled cable stops the film, also during a switch`() {
        assertEquals(GONE, judge(usb = false, now = null))
        assertEquals(GONE, judge(usb = false, requested = 500, now = null))
    }

    @Test fun `a switch asked for here is waited for, but not for ever`() {
        assertEquals(WAIT, judge(requested = 2_000))
        assertEquals(GONE, judge(requested = GlassesModeSwitch.LIMIT_MS, lost = 6_900))
        assertEquals("an old request does not excuse it", GONE, judge(requested = 60_000))
    }

    @Test fun `a switch with the glasses' own button is seen by the mode`() {
        assertEquals(WAIT, judge(now = wide))
        assertEquals(GONE, judge(now = wide, lost = GlassesModeSwitch.LIMIT_MS))
    }

    @Test fun `glasses that do not tell their mode get a shorter wait`() {
        assertEquals(WAIT, judge(now = null))
        assertEquals(GONE, judge(now = null, lost = GlassesModeSwitch.UNSURE_LIMIT_MS))
    }

    @Test fun `other brands may drop USB while they switch`() {
        assertEquals(WAIT, judge(brand = Brand.RAYNEO, usb = false, requested = 1_500, now = null))
        assertEquals(GONE, judge(brand = Brand.RAYNEO, usb = false, now = null))
    }

    @Test fun `the best mode of those offered comes first and nothing else is sent`() {
        val offered = listOf(flat, GlassesProtocol.MCU_DISPLAY_MODE_1920x1080_90,
            GlassesProtocol.MCU_DISPLAY_MODE_3840x1080_60_SBS, wide, GlassesProtocol.MCU_DISPLAY_MODE_3840x1080_72_SBS)
        assertEquals(listOf(wide, GlassesProtocol.MCU_DISPLAY_MODE_3840x1080_72_SBS, GlassesProtocol.MCU_DISPLAY_MODE_3840x1080_60_SBS),
            GlassesModeSwitch.modesFor(stereo = true, offered))
        assertEquals(listOf(GlassesProtocol.MCU_DISPLAY_MODE_1920x1080_90, flat), GlassesModeSwitch.modesFor(stereo = false, offered))
        assertEquals(emptyList<Int>(), GlassesModeSwitch.modesFor(stereo = true, listOf(flat)))
    }

    @Test fun `another rate keeps 2D and 3D as they are`() {
        val flat90 = GlassesProtocol.MCU_DISPLAY_MODE_1920x1080_90
        val wide60 = GlassesProtocol.MCU_DISPLAY_MODE_3840x1080_60_SBS
        val offered = listOf(flat, flat90, wide60, wide)
        assertEquals(flat, GlassesModeSwitch.sameAtRate(flat90, 60, offered))
        assertEquals(wide60, GlassesModeSwitch.sameAtRate(wide, 60, offered))
        assertEquals(wide, GlassesModeSwitch.sameAtRate(wide60, 90, offered))
        assertEquals("already there", null, GlassesModeSwitch.sameAtRate(flat, 60, offered))
        assertEquals("a mode the app never sends", null,
            GlassesModeSwitch.sameAtRate(GlassesProtocol.MCU_DISPLAY_MODE_1920x1080_120, 60, offered))
        assertEquals("not a rate of theirs", null, GlassesModeSwitch.sameAtRate(flat, 72, offered))
    }

    @Test fun `glasses with a plain switch between 2D and 3D have no rates`() {
        assertEquals(false, GlassesModeSwitch.hasRates(listOf(flat, wide)))
        assertEquals(false, GlassesModeSwitch.hasRates(emptyList()))
        assertEquals(true, GlassesModeSwitch.hasRates(listOf(flat, GlassesProtocol.MCU_DISPLAY_MODE_1920x1080_90, wide)))
    }

    @Test fun `a phone that cannot send 3D is told by the small picture`() {
        assertEquals(true, GlassesModeSwitch.isFallbackPicture(640, 480))
        assertEquals("they stayed in 2D", false, GlassesModeSwitch.isFallbackPicture(1920, 1080))
        assertEquals(false, GlassesModeSwitch.isFallbackPicture(3840, 1080))
        assertEquals("not known", false, GlassesModeSwitch.isFallbackPicture(0, 0))
    }
}
