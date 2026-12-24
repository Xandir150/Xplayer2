package com.teleteh.xplayer2.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PcAvSkewTest {
    private val skew = PcAvSkew()

    @Test fun aLateSoundIsPositiveAndAnEarlyOneNegative() {
        skew.onPicture(1_000_000, 980_000)
        assertEquals(20L, skew.ms)
        skew.onPicture(1_000_000, 1_015_000)
        assertEquals(-15L, skew.ms)
    }

    /** The defect: half a second into a still picture the sound's own progress counted as skew. */
    @Test fun aStillDesktopKeepsTheSkewOfItsLastPicture() {
        var heardUs = 980_000L
        skew.onPicture(1_000_000, heardUs)
        heardUs += 500_000
        assertEquals(20L, skew.ms)
        skew.onPicture(1_500_000, heardUs)
        assertEquals(20L, skew.ms)
    }

    @Test fun withoutSoundThereIsNoNumber() {
        skew.onPicture(1_000_000, 980_000)
        skew.onPicture(1_500_000, null)
        assertNull(skew.ms)
        skew.onPicture(1_000_000, 0)
        assertNull(skew.ms)
        skew.onPicture(1_000_000, 980_000)
        skew.reset()
        assertNull(skew.ms)
    }
}
