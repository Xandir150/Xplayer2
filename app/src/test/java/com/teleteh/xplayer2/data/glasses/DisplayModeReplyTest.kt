package com.teleteh.xplayer2.data.glasses

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Packets recorded from an XREAL Air 2 Pro. */
class DisplayModeReplyTest {

    private fun mode(hex: String, length: Int = 64): Int? {
        val bytes = ByteArray(64)
        hex.split(' ').forEachIndexed { i, b -> bytes[i] = b.toInt(16).toByte() }
        return GlassesProtocol.displayModeFromReply(bytes, length)
    }

    @Test
    fun `the answer gives the mode`() {
        assertEquals(GlassesProtocol.MCU_DISPLAY_MODE_3840x1080_90_SBS,
            mode("fd 94 c2 74 03 16 00 00 00 00 00 52 a7 e4 07 07 00 00 00 00 00 00 00 09"))
        assertEquals(GlassesProtocol.MCU_DISPLAY_MODE_1920x1080_72,
            mode("fd b1 ff 85 dc 16 00 00 00 00 00 0a a8 99 08 07 00 00 00 00 00 00 00 05"))
        assertEquals("the mode alone", 3, mode("fd 00 00 00 00 12 00 00 00 00 00 00 00 00 00 07 00 00 00 00 00 00 03"))
    }

    @Test
    fun `an event in the same queue is no answer`() {
        // The panel is on again. The 01 in it was taken for "2D 60 Hz".
        assertNull(mode("fd 85 b0 35 6d 12 00 00 00 00 00 9f 11 bf 08 18 6c 00 00 00 00 00 01"))
        assertNull(mode("fd d5 fa 0c 59 13 00 00 00 00 00 dc 98 bb 07 02 6c 00 00 00 00 00 28 00"))
    }

    @Test
    fun `a refusal or a cut packet is no mode`() {
        assertNull(mode("fd 00 00 00 00 16 00 00 00 00 00 00 00 00 00 07 00 00 00 00 00 00 01 00"))
        assertNull(mode("fd 94 c2 74 03 16 00 00 00 00 00 52 a7 e4 07 07 00 00 00 00 00 00 00 09", length = 12))
        assertNull(mode("00"))
    }
}
