package com.teleteh.xplayer2.data.depth

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DepthModelDownloadTest {
    @Test fun automaticTransfersRequireValidatedUnmeteredInternet() {
        assertTrue(DepthModelManager.allowAutomaticDownload(validated = true, unmetered = true))
        assertFalse(DepthModelManager.allowAutomaticDownload(validated = true, unmetered = false))
        assertFalse(DepthModelManager.allowAutomaticDownload(validated = false, unmetered = true))
        assertFalse(DepthModelManager.allowAutomaticDownload(validated = false, unmetered = false))
    }

    @Test fun refusesOnlyAbsurdModelSizes() {
        assertFalse("an unknown length is not a size", DepthModelManager.isTooLarge(-1))
        assertFalse("today's model", DepthModelManager.isTooLarge(65L * 1024 * 1024))
        assertFalse(DepthModelManager.isTooLarge(DepthModelManager.MAX_MODEL_BYTES))
        assertTrue(DepthModelManager.isTooLarge(DepthModelManager.MAX_MODEL_BYTES + 1))
    }
}
