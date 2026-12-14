package com.teleteh.xplayer2.player

import org.junit.Assert.assertEquals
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
            assertEquals(null, StereoMode.resolve(null, null, shape, ultrawide = true))
        }
    }

    @Test
    fun `OU metadata wins in either order and a provisional SBS badge never locks it out`() {
        val pending = SourceLayoutRule.UNKNOWN
        val ordinary = SourceLayoutRule.guess(1920, 1080)
        assertEquals(StereoMode.Ou, StereoMode.resolve(null, StereoMode.Ou, pending, true))
        val provisional = StereoMode.resolve(null, null, ordinary, true)
        assertEquals(StereoMode.Sbs, provisional)
        val manual = StereoMode.restoreManual(provisional!!.code, auto = true)
        assertEquals(null, manual)
        assertEquals(StereoMode.Ou, StereoMode.resolve(manual, StereoMode.Ou, ordinary, true))
        assertEquals(StereoMode.Ou, StereoMode.resolve(manual, null, SourceLayoutRule.OU, true))
        assertEquals(StereoMode.Off, StereoMode.resolve(manual, StereoMode.Off, ordinary, true))
    }

    @Test
    fun `manual and legacy overrides outlive late metadata and display changes`() {
        assertEquals(null, StereoMode.restoreManual(-1, auto = false))
        assertEquals(StereoMode.Off, StereoMode.restoreManual(0, auto = false))
        assertEquals(StereoMode.Ou, StereoMode.restoreManual(1, auto = false))
        val manual = StereoMode.restoreManual(2, auto = false)
        for (wide in listOf(true, false)) {
            assertEquals(StereoMode.Sbs, StereoMode.resolve(manual, StereoMode.Ou, SourceLayoutRule.OU, wide))
        }
    }
}
