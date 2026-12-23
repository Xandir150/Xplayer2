package com.teleteh.xplayer2.player

import com.teleteh.xplayer2.player.RenditionRule.Rendition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RenditionRuleTest {

    private fun flat(width: Int, height: Int, zoom: Float = 1f) =
        VideoOutput(width, height, splitForEyes = false, pixelAspect = 1f, packing = Packing.MONO, zoom = zoom)

    /** Glasses in 3D: one picture for each eye, 1920 x 1080 each. */
    private val glasses3d = VideoOutput(3840, 1080, splitForEyes = true, pixelAspect = 1f, packing = Packing.MONO, zoom = 1f)

    private fun sizes(vararg pairs: Pair<Int, Int>) = pairs.map { Rendition(it.first, it.second) }

    private val wide = sizes(640 to 360, 854 to 480, 1280 to 720, 1920 to 1080, 2560 to 1440, 3840 to 2160)

    private fun kept(renditions: List<Rendition>, output: VideoOutput?) =
        RenditionRule.keep(renditions, output).map { renditions[it].height }

    @Test
    fun aFlatFilmOn1080pGlassesStopsAt1080p() {
        assertEquals(listOf(360, 480, 720, 1080), kept(wide, flat(1920, 1080)))
        assertEquals(listOf(360, 480, 720, 1080), kept(wide, glasses3d))
    }

    @Test
    fun a1200pPanelShowsNoMoreOfAWideFilmThan1080p() {
        assertEquals(listOf(360, 480, 720, 1080), kept(wide, flat(1920, 1200)))
    }

    @Test
    fun a4kScreenKeepsAll() {
        assertEquals(listOf(360, 480, 720, 1080, 1440, 2160), kept(wide, flat(3840, 2160)))
    }

    @Test
    fun withNoExactSizeTheNextOneUpIsTaken() {
        // A phone of 3088 x 1440 shows a 16:9 film 2560 wide.
        assertEquals(1440, kept(wide, flat(3088, 1440)).max())
        assertEquals(1080, kept(sizes(1280 to 720, 1920 to 1080, 3840 to 2160), flat(1600, 900)).max())
    }

    @Test
    fun aScopeFilmIsMeasuredByItsWidth() {
        val scope = sizes(854 to 358, 1280 to 536, 1920 to 800, 3840 to 1600)
        assertEquals(listOf(358, 536, 800), kept(scope, flat(1920, 1080)))
    }

    @Test
    fun halfSideBySideNeedsTheWholeWidthForEachEye() {
        val output = glasses3d.copy(packing = Packing.SBS)
        assertEquals(2160, kept(wide, output).max())
        assertFalse(RenditionRule.covers(Rendition(2560, 1440), output))
        assertTrue(RenditionRule.covers(Rendition(3840, 2160), output))
    }

    @Test
    fun fullSideBySideIsEnoughAt1080LinesForEachEye() {
        val pair = sizes(1920 to 540, 3840 to 1080, 7680 to 2160)
        assertEquals(listOf(540, 1080), kept(pair, glasses3d.copy(packing = Packing.SBS)))
    }

    @Test
    fun overUnderNeedsBothPicturesInTheHeight() {
        assertEquals(2160, kept(wide, glasses3d.copy(packing = Packing.OU)).max())
    }

    @Test
    fun aHalfWidthPairOnAnOrdinaryPanelNeedsNoMoreThanItsLines() {
        val half = VideoOutput(1920, 1080, splitForEyes = true, pixelAspect = 2f, packing = Packing.MONO, zoom = 1f)
        assertEquals(1080, kept(wide, half).max())
    }

    @Test
    fun aPinnedScreenLargerThanTheViewAsksForMore() {
        assertEquals(2160, kept(wide, flat(1920, 1080, zoom = 1.5f)).max())
    }

    @Test
    fun anUprightFilmIsMeasuredByWhatFitsTheScreen() {
        val upright = sizes(360 to 640, 720 to 1280, 1080 to 1920, 2160 to 3840)
        assertEquals(listOf(640, 1280), kept(upright, flat(1920, 1080)))
    }

    @Test
    fun squeezedPixelsAreMeasuredByTheShapeShown() {
        // 1440 x 1080 with wide pixels is a 16:9 picture: the screen shows it 1920 wide.
        assertFalse(RenditionRule.covers(Rendition(1440, 1080, pixelRatio = 4f / 3f), flat(1920, 1080)))
        assertTrue(RenditionRule.covers(Rendition(1440, 1080), flat(1920, 1080)))
    }

    @Test
    fun withNoneLargeEnoughOrNoSizeKnownAllStay() {
        assertEquals(listOf(360, 720), kept(sizes(640 to 360, 1280 to 720), flat(3840, 2160)))
        val unknown = listOf(Rendition(-1, -1), Rendition(1920, 1080), Rendition(3840, 2160))
        assertEquals(listOf(0, 1), RenditionRule.keep(unknown, flat(1920, 1080)))
        assertEquals(listOf(0, 1, 2), RenditionRule.keep(unknown, null))
    }

    @Test
    fun hdrPicturesAreLeftOutBeforeTheSizeIsChosen() {
        val both = listOf(
            Rendition(1280, 720), Rendition(1280, 720, hdr = true),
            Rendition(3840, 2160), Rendition(3840, 2160, hdr = true),
        )
        assertEquals(listOf(0, 2), RenditionRule.keep(both, flat(3840, 2160)))
        assertEquals(listOf(0), RenditionRule.keep(both, flat(1280, 720)))
    }
}
