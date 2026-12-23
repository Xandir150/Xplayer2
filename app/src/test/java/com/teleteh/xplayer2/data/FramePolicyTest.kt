package com.teleteh.xplayer2.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FramePolicyTest {
    @Test fun aLongFilmIsReadAtTheTenthMinute() {
        assertEquals(600_000, FramePolicy.captureAfterMs(2 * 3_600_000))
    }

    @Test fun aShortVideoIsReadAtTwoFifthsOfItsLength() {
        assertEquals(24_000, FramePolicy.captureAfterMs(60_000))
    }

    @Test fun anUnknownLengthWaitsTenMinutes() {
        assertEquals(600_000, FramePolicy.captureAfterMs(0))
    }

    @Test fun blackAndNearlyBlackFramesAreRefused() {
        assertTrue(FramePolicy.isNearlyBlack(IntArray(1000) { 0xFF000000.toInt() }))
        assertTrue(FramePolicy.isNearlyBlack(IntArray(1000) { 0xFF101010.toInt() }))
        // A few bright dots, as of credits on black.
        assertTrue(FramePolicy.isNearlyBlack(IntArray(1000) { if (it < 40) -1 else 0xFF000000.toInt() }))
    }

    @Test fun aDarkSceneWithSomethingToSeeIsKept() {
        assertFalse(FramePolicy.isNearlyBlack(IntArray(1000) { if (it < 150) 0xFF808080.toInt() else 0xFF000000.toInt() }))
    }
}
