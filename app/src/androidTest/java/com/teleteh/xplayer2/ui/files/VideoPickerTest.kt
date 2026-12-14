package com.teleteh.xplayer2.ui.files

import android.content.ActivityNotFoundException
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class VideoPickerTest {
    @Test fun missingOrRestrictedDocumentProviderOffersFallback() {
        assertFalse(tryOpenVideo { throw ActivityNotFoundException() })
        assertFalse(tryOpenVideo { throw SecurityException() })
    }

    @Test fun installedProviderReceivesTheVideoFilterOnce() {
        var calls = 0
        assertTrue(tryOpenVideo {
            calls++
            assertEquals(listOf("video/*"), it.toList())
        })
        assertEquals(1, calls)
    }
}
