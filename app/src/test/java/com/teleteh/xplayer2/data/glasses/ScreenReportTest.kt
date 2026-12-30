package com.teleteh.xplayer2.data.glasses

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ScreenReportTest {

    /** A report as XREAL Air 2 Pro sent it, padded to the full packet. */
    private fun packet(start: String): ByteArray =
        start.chunked(2).map { it.toInt(16).toByte() }.toByteArray().copyOf(GlassesProtocol.MCU_PACKET_SIZE)

    private val off = packet("fd94c4b4501200000000008929cf1d046c000000000000")
    private val on = packet("fd4235d95b120000000000dc77261e046c000000000001")

    private fun read(packet: ByteArray, length: Int = packet.size) =
        GlassesProtocol.screenOnFromReport(packet, length)

    @Test
    fun `the glasses say that their screen went off and came on`() {
        assertEquals(false, read(off))
        assertEquals(true, read(on))
    }

    @Test
    fun `other packets of the same queue say nothing`() {
        // The panel's own report, which a change between 2D and 3D sends too.
        assertNull(read(off.copyOf().also { it[15] = 0x18 }))
        // The answer to "read display mode".
        assertNull(read(off.copyOf().also { it[15] = 0x07; it[16] = 0x00 }))
        assertNull(read(off.copyOf().also { it[0] = 0x00 }))
    }

    @Test
    fun `a packet that is cut short or carries another value says nothing`() {
        assertNull(read(off, length = 22))
        assertNull(read(off.copyOf().also { it[5] = 17 }))
        assertNull(read(off.copyOf().also { it[22] = 2 }))
        assertNull(read(ByteArray(0), length = 0))
    }
}
