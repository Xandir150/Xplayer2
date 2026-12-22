package com.teleteh.xplayer2.player

import org.junit.Assert.assertEquals
import org.junit.Test

class PcVideoSizeTest {
    @Test
    fun `the padding of a 1080 line picture is not a part of it`() {
        assertEquals(1080, PcVideoSize.of(1088, 0, 1079))
        assertEquals(1920, PcVideoSize.of(1920, 0, 1919))
    }

    @Test
    fun `without a usable crop the buffer is the picture`() {
        assertEquals(1088, PcVideoSize.of(1088, null, null))
        assertEquals(1088, PcVideoSize.of(1088, 0, -1))
        assertEquals(1088, PcVideoSize.of(1088, 0, 2000))
        assertEquals(0, PcVideoSize.of(null, null, null))
    }
}
