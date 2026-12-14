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
}
