package com.teleteh.xplayer2.data.glasses

import com.teleteh.xplayer2.data.glasses.VitureProtocol.Generation.FIRST
import com.teleteh.xplayer2.data.glasses.VitureProtocol.Generation.SECOND
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VitureProtocolTest {

    private fun packet(hex: String, size: Int = 64) = ByteArray(size).also { p ->
        hex.split(' ').forEachIndexed { i, b -> p[i] = b.toInt(16).toByte() }
    }

    /** What VITURE's own library (Android SDK 1.0.7) builds for these commands, run on a phone. */
    @Test
    fun `the first generation gets the same bytes as from VITURE's library`() {
        assertArrayEquals(packet("ff fe 54 36 0d 00 00 00 00 00 00 00 00 00 08 00 00 00 31"), FIRST.setMode(VitureProtocol.MODE_2D))
        assertArrayEquals(packet("ff fe 37 06 0d 00 00 00 00 00 00 00 00 00 08 00 00 00 32"), FIRST.setMode(VitureProtocol.MODE_3D))
        assertArrayEquals(packet("ff fe e3 47 0c 00 00 00 00 00 00 00 00 00 07 00 00 00"), FIRST.getMode())
    }

    /** After the published notes on the protocol of the Pro 2. */
    @Test
    fun `the second generation`() {
        assertArrayEquals(packet("10 00 41 01 01 00 32 00 32", 9), SECOND.setMode(VitureProtocol.MODE_3D))
        assertArrayEquals(packet("10 00 41 31 00 00 00 00", 8), SECOND.getMode())
    }

    @Test
    fun `the answers give the mode`() {
        assertEquals(0x32, FIRST.modeFromReply(packet("ff fd 00 00 0e 00 00 00 00 00 00 00 00 00 07 00 00 00 00 32"), 64))
        assertEquals(0x31, SECOND.modeFromReply(packet("10 00 41 51 02 00 31 00 00 31"), 64))
    }

    @Test
    fun `other packets in the queue give no mode`() {
        assertNull("motion", FIRST.modeFromReply(packet("ff fc 00 00 0e 00 00 00 00 00 00 00 00 00 07 00 00 00 00 32"), 64))
        assertNull("the answer to a set", FIRST.modeFromReply(packet("ff fd 00 00 0d 00 00 00 00 00 00 00 00 00 08 00 00 00 00"), 64))
        assertNull("refused", FIRST.modeFromReply(packet("ff fd 00 00 0e 00 00 00 00 00 00 00 00 00 07 00 00 00 04 32"), 64))
        assertNull("cut short", FIRST.modeFromReply(packet("ff fd 00 00 0e 00 00 00 00 00 00 00 00 00 07 00 00 00 00 32"), 19))
        assertNull("motion", SECOND.modeFromReply(packet("10 00 08 73 18 00 00 00 00 31"), 64))
        assertNull("refused", SECOND.modeFromReply(packet("10 00 41 51 02 00 32 00 01 31"), 64))
    }

    @Test
    fun `3D modes are the wide ones`() {
        assertEquals(listOf(0x32, 0x35, 0x42, 0x45), (0x31..0x45).filter(VitureProtocol::is3d))
    }
}
