package com.teleteh.xplayer2.ui.mediaserver

import org.junit.Assert.assertEquals
import org.junit.Test

class MediaServerAdapterTest {

    @Test
    fun `an episode named after its file is not named twice on its poster`() {
        assertEquals("", MediaServerAdapter.underSeries("Show S01E02", "Show S01E02"))
        assertEquals("", MediaServerAdapter.underSeries("Show S01E02", "show s01e02"))
        assertEquals("The Return", MediaServerAdapter.underSeries("Show S01E02", "The Return"))
    }
}
