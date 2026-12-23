package com.teleteh.xplayer2.player

import org.junit.Assert.assertEquals
import org.junit.Test

class PictureAspectTest {
    @Test fun manualRatiosOverrideBothUnknownAndKnownSourceSizes() {
        val ratios = listOf(16f / 9, 4f / 3, 21f / 9, 32f / 9, 1f, 2.39f)
        ratios.forEachIndexed { index, ratio ->
            assertEquals(ratio, getTargetAspectRatio(index + 1, 0f), 0f)
            assertEquals(ratio, getTargetAspectRatio(index + 1, 1.85f), 0f)
        }
    }

    @Test fun autoAndUnknownHistoryModesUseTheNativeAspect() {
        for (mode in listOf(0, -1, 99)) {
            assertEquals(1.85f, getTargetAspectRatio(mode, 1.85f), 0f)
        }
    }

    @Test fun aFrameOfNarrowPixelsIsShownAtTheShapeItWasMadeFor() {
        // A PAL disc: 720x576 stored, 16:9 shown.
        assertEquals(16f / 9, frameShape(720, 576, 64f / 45), 0.001f)
        assertEquals(1.25f, frameShape(720, 576, 1f), 0f)
    }

    @Test fun aPixelRatioNobodyStatedCountsAsSquare() {
        assertEquals(16f / 9, frameShape(1920, 1080, 0f), 0.001f)
    }
}
