package com.teleteh.xplayer2.ui.network

import org.junit.Assert.assertEquals
import org.junit.Test

class MediaDetailsTest {
    @Test fun saysWhatTheServerSaidAndNothingElse() {
        assertEquals("1:58:33 · 18 GB", mediaDetails("1:58:33", "18 GB"))
        assertEquals("18 GB", mediaDetails(null, "18 GB"))
        assertEquals("1:58:33", mediaDetails("1:58:33", null))
        assertEquals("", mediaDetails(null, null))
    }
}
