package com.teleteh.xplayer2.data.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException

class NetLimitsTest {
    @Test fun acceptsOnlyHttpUrls() {
        for (ok in listOf("http://192.168.1.5:8200/desc.xml", "HTTPS://nas.local/x", "http://h/a%20b?x=1&y=[2]")) {
            assertEquals(ok, NetLimits.httpUrl(ok))
        }
        for (bad in listOf(
            "file:///sdcard/a.mp4", "content://media/1", "smb://nas/share", "/relative/path", "", null,
            "file:///sdcard/a b.mp4", "http:///a b", "http://bad host/a", "http://a\\@b/c d", "ftp://h/[x]"
        )) {
            assertNull(bad, NetLimits.httpUrl(bad))
        }
    }

    /** Servers put file names into URLs as they are; what comes out has to be playable. */
    @Test fun escapesWhatAServerLeftUnescaped() {
        assertEquals(
            "http://h:8200/My%20Movie%20%5B2020%5D.mkv",
            NetLimits.httpUrl(" http://h:8200/My Movie [2020].mkv\n")
        )
        assertEquals("http://h/a%20b%20%231%20100%25.mkv?x=1&y=2", NetLimits.httpUrl("http://h/a%20b #1 100%.mkv?x=1&y=2"))
        assertEquals("http://h/%D0%9A%20%F0%9F%8E%AC.mp4", NetLimits.httpUrl("http://h/\u041A \uD83C\uDFAC.mp4"))
        assertEquals("http://h?q=a%20b", NetLimits.httpUrl("http://h?q=a b"))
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
