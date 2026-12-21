package com.teleteh.xplayer2.data.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException

class NetLimitsTest {
    @Test fun acceptsOnlyHttpUrls() {
        assertTrue(NetLimits.isHttpUrl("http://192.168.1.5:8200/desc.xml"))
        assertTrue(NetLimits.isHttpUrl("HTTPS://nas.local/x"))
        assertFalse(NetLimits.isHttpUrl("file:///sdcard/a.mp4"))
        assertFalse(NetLimits.isHttpUrl("content://media/1"))
        assertFalse(NetLimits.isHttpUrl("smb://nas/share"))
        assertFalse(NetLimits.isHttpUrl("/relative/path"))
        assertFalse(NetLimits.isHttpUrl(null))
    }

    @Test fun readsWithinLimit() {
        assertEquals("héllo", NetLimits.readTextLimited(ByteArrayInputStream("héllo".toByteArray())))
    }

    /** A trickle never trips a per-read timeout and stays under the size cap for a long time. */
    @Test fun stopsReadingOnceExpired() {
        var reads = 0
        val endless = object : java.io.InputStream() {
            override fun read(): Int = 'x'.code
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                reads++
                b[off] = 'x'.code.toByte()
                return 1
            }
        }
        try {
            NetLimits.readTextLimited(endless, expired = { reads >= 5 })
            fail("expected IOException")
        } catch (_: IOException) {
        }
        assertEquals(5, reads)
    }

    @Test fun rejectsOversizedBody() {
        try {
            NetLimits.readTextLimited(ByteArrayInputStream(ByteArray(100)), maxBytes = 50)
            fail("expected IOException")
        } catch (_: IOException) {
        }
    }
}
