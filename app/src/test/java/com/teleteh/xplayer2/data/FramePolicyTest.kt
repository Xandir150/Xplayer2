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

    private val film = 2 * 3_600_000L

    @Test fun aFilmGetsAFrameInTheFirstSecondsAndABetterOneLater() {
        assertEquals(FramePolicy.Look.TAKE_FIRST, FramePolicy.look(Kept.NOTHING, 5_000, film, settled = true))
        assertEquals(FramePolicy.Look.WAIT, FramePolicy.look(Kept.FIRST_FRAME, 5_000, film, settled = true))
        assertEquals(FramePolicy.Look.TAKE_BETTER, FramePolicy.look(Kept.FIRST_FRAME, 600_000, film, settled = true))
        assertEquals(FramePolicy.Look.DONE, FramePolicy.look(Kept.FRAME, 700_000, film, settled = true))
    }

    @Test fun wellIntoAFilmTheFirstFrameIsTheBetterOneAtOnce() {
        assertEquals(FramePolicy.Look.TAKE_BETTER, FramePolicy.look(Kept.NOTHING, 900_000, film, settled = true))
    }

    @Test fun aPosterIsNeverReplacedByAFrame() {
        assertEquals(FramePolicy.Look.DONE, FramePolicy.look(Kept.POSTER, 900_000, film, settled = true))
    }

    @Test fun noFrameIsTakenBeforeItIsKnownWhetherTheFilmIsAPair() {
        assertEquals(FramePolicy.Look.WAIT, FramePolicy.look(Kept.NOTHING, 5_000, film, settled = false))
        assertEquals(FramePolicy.Look.WAIT, FramePolicy.look(Kept.NOTHING, 900_000, film, settled = false))
    }

    @Test fun aPictureTakenTooEarlyIsTakenAgainWhenThePairIsKnown() {
        fun look(kept: Kept, positionMs: Long, known: Boolean) =
            FramePolicy.look(kept, positionMs, 7_200_000, settled = true, known, unsure = true)
        assertEquals(FramePolicy.Look.TAKE_FIRST, look(Kept.FIRST_FRAME, 20_000, known = true))
        assertEquals(FramePolicy.Look.WAIT, look(Kept.FIRST_FRAME, 20_000, known = false))
        assertEquals(FramePolicy.Look.TAKE_BETTER, look(Kept.FRAME, 900_000, known = true))
        assertEquals(FramePolicy.Look.WAIT, look(Kept.FRAME, 900_000, known = false))
        // Watched again from the start: no logo in place of a frame from further in.
        assertEquals(FramePolicy.Look.WAIT, look(Kept.FRAME, 20_000, known = true))
        assertEquals(FramePolicy.Look.DONE, look(Kept.POSTER, 20_000, known = true))
    }

    @Test fun aPlainScreenIsRefusedAndAPictureIsNot() {
        assertTrue(FramePolicy.isFlat(IntArray(0)))
        assertTrue(FramePolicy.isFlat(IntArray(1000) { -1 }))
        assertTrue(FramePolicy.isFlat(IntArray(1000) { if (it % 2 == 0) 0xFF808080.toInt() else 0xFF848484.toInt() }))
        assertFalse(FramePolicy.isFlat(IntArray(1000) { if (it < 300) 0xFF606060.toInt() else 0xFFA0A0A0.toInt() }))
        // Equally bright, not equally coloured.
        assertFalse(FramePolicy.isFlat(IntArray(1000) { if (it < 500) 0xFFFF0000.toInt() else 0xFF004B00.toInt() }))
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
