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

    /** 16 x 36, black in the first [top] and the last [bottom] rows. */
    private fun picture(top: Int, bottom: Int) = IntArray(16 * 36) {
        val row = it / 16
        if (row < top || row >= 36 - bottom) 0xFF030303.toInt() else 0xFF606060.toInt()
    }

    @Test fun blackBarsAreMeasuredAlikeOnBothSides() {
        assertEquals(0, FramePolicy.barHeight(picture(0, 0), 16))
        assertEquals(4, FramePolicy.barHeight(picture(4, 4), 16))
        // Something is written in the lower bar.
        assertEquals(0, FramePolicy.barHeight(picture(4, 0), 16))
        assertEquals(2, FramePolicy.barHeight(picture(4, 2), 16))
    }

    @Test fun aDarkPictureIsNotCutDown() {
        assertEquals(0, FramePolicy.barHeight(picture(14, 14), 16))
        assertEquals(0, FramePolicy.barHeight(picture(36, 0), 16))
        assertEquals(0, FramePolicy.barHeight(IntArray(0), 16))
    }
}
