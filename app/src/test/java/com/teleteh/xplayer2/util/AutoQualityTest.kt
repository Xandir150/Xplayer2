package com.teleteh.xplayer2.util

import com.teleteh.xplayer2.util.VideoStreamExtractor.StreamVariant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test

class AutoQualityTest {
    private val fixed = listOf(StreamVariant("1080p", "https://h/1080"), StreamVariant("480p", "https://h/480"))
    private val both = AutoQuality.withAuto(fixed, "https://h/video.m3u8?x=1")
    private val io = 2004
    private val parsing = 3002

    @Test
    fun autoComesFirstAndTheFixedQualitiesStay() {
        assertEquals(StreamVariant("Auto", "https://h/video.m3u8?x=1"), both.first())
        assertEquals(listOf(true, false, false), both.map { it.adaptive })
        assertEquals(fixed, both.drop(1))
    }

    @Test
    fun withoutAPlaylistThereIsNoAuto() {
        for (url in listOf(null, "", "null")) assertEquals(fixed, AutoQuality.withAuto(fixed, url))
    }

    @Test
    fun aFilmOpensWithAuto() {
        assertEquals(0, AutoQuality.startIndex(both, autoFailed = false))
        assertEquals(0, AutoQuality.startIndex(fixed, autoFailed = false))
        assertEquals(0, AutoQuality.startIndex(emptyList(), autoFailed = false))
    }

    @Test
    fun afterAutoFailedTheBestFixedQualityOpens() {
        assertEquals(1, AutoQuality.startIndex(both, autoFailed = true))
        assertEquals(0, AutoQuality.startIndex(both.take(1), autoFailed = true))
    }

    @Test
    fun anAutoThatDoesNotOpenGivesWayToAFile() {
        for (code in listOf(1002, 2000, 2004, parsing, 4001)) {
            assertEquals("$code", 1, AutoQuality.fallbackIndex(both, current = 0, opened = false, errorCode = code))
        }
    }

    // The file needs the same network: with none, it would fail too, and Auto would be lost.
    @Test
    fun noConnectionIsNotAReasonToLeaveAuto() {
        for (code in listOf(2001, 2002)) {
            assertNull("$code", AutoQuality.fallbackIndex(both, current = 0, opened = false, errorCode = code))
        }
    }

    @Test
    fun aPlayingAutoIsLeftOnlyWhenThePlayerCannotReadOrDecodeIt() {
        for (code in listOf(1002, 1003, 2001, 2004, 5001)) {
            assertNull("$code", AutoQuality.fallbackIndex(both, current = 0, opened = true, errorCode = code))
        }
        for (code in listOf(parsing, 4001)) {
            assertEquals("$code", 1, AutoQuality.fallbackIndex(both, current = 0, opened = true, errorCode = code))
        }
    }

    @Test
    fun aFixedQualityOrAnAutoAloneHasNowhereToGo() {
        assertNull(AutoQuality.fallbackIndex(both, current = 1, opened = false, errorCode = io))
        assertNull(AutoQuality.fallbackIndex(both.take(1), current = 0, opened = false, errorCode = io))
        assertNull(AutoQuality.fallbackIndex(emptyList(), current = 0, opened = false, errorCode = io))
    }

    // YouTube's VP9 list of an HDR film has both kinds under one codec, so the player would mix them.
    @Test
    fun theCodecNamesTellHdrFromSdr() {
        for (codecs in listOf("vp09.02.51.10.01.09.16.09.00", "vp09.03.10.12", "hvc1.2.4.L150.B0", "hev1.2.4.L153", "av01.0.12M.10")) {
            assertTrue(codecs, AutoQuality.isHdrCodec(codecs))
        }
        for (codecs in listOf("vp09.00.50.08", "avc1.64002a", "hvc1.1.6.L150", "av01.0.08M.08", "vp9", null)) {
            assertFalse("$codecs", AutoQuality.isHdrCodec(codecs))
        }
    }

    @Test
    fun aListWithBothKindsKeepsTheSdrOnesThatCanPlay() {
        val hdr = listOf(false, true, false, true, false)
        val usable = listOf(true, true, true, true, false)
        val heights = listOf(720, 720, 2160, 2160, 1080)
        assertEquals(listOf(0, 2), AutoQuality.sdrOnly(hdr, usable, heights))
    }

    @Test
    fun aListOfOneKindIsLeftToThePlayer() {
        val heights = listOf(720, 1080)
        assertNull(AutoQuality.sdrOnly(listOf(false, false), listOf(true, true), heights))
        assertNull(AutoQuality.sdrOnly(listOf(true, true), listOf(true, true), heights))
        // The only SDR one cannot play here: better HDR than nothing.
        assertNull(AutoQuality.sdrOnly(listOf(false, true), listOf(false, true), heights))
    }

    // 10 bit is not always HDR: a list may go on in it above its 8 bit sizes. Nothing is left out
    // then, or the film would stay small.
    @Test
    fun tenBitSizesAboveTheEightBitOnesAreNotTakenForASecondPicture() {
        assertNull(AutoQuality.sdrOnly(listOf(false, false, true), listOf(true, true, true), listOf(360, 720, 2160)))
    }
}
