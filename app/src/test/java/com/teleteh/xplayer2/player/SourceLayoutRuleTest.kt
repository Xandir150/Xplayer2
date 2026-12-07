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
        assertEquals(SourceLayoutRule.MONO, SourceLayoutRule.guess(0, 0))
    }
}
