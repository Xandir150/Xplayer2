package com.teleteh.xplayer2.util

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.FileNotFoundException

class ScrubTest {

    private fun clean(text: String, vararg secrets: String) {
        val out = Scrub.text(text)
        for (secret in secrets) assertFalse("$secret is left in: $out", out.contains(secret))
    }

    @Test
    fun `paths, names and addresses are removed`() {
        clean("/storage/emulated/0/Movies/My Home Video (2020).mkv: open failed: ENOENT (No such file)", "Movies", "Home", "Video")
        clean("open /sdcard/Download/secret film.srt", "secret", "film")
        clean("No subtitles in Birthday of Ann.smi", "Birthday", "Ann")
        clean("ftp://ann:pass@nas/Private/x failed: 550", "ann", "pass", "Private")
        clean("Cannot read content://media/external/video/media/42", "media/external")
        clean("bad address https://user:pass@nas.example.com:8080/films/a.mp4?t=1", "nas.example", "pass", "films")
        clean("smb://192.168.1.10/share/Private/x.avi failed", "192.168", "Private")
        clean("""Unable to resolve host "nas.local": No address associated with hostname""", "nas.local")
        clean("failed to connect to mypc.lan/192.168.1.5 (port 47984) from /10.0.0.2", "mypc", "192.168", "10.0.0")
        clean("""STATUS_ACCESS_DENIED on \\server\Family\holiday""", "Family", "holiday")
        clean("Could not play Our Wedding.mp4", "Our", "Wedding")
        clean("connect failed from /fe80::1c2d:3eff:fe4f:5a6b%wlan0 to fd12::5", "1c2d", "5a6b", "fd12")
        clean("from /fd12::5: ECONNREFUSED, addr:fd13::6 and fe80::1c2d:3eff: unreachable", "fd12", "fd13", "1c2d")
        clean("Hostname nas.example.org not verified:\n    DN: CN=nas.example.org\n    subjectAltNames: [a.example.org]", "example")
    }

    @Test
    fun `what tells the fault stays`() {
        for (text in listOf(
            "IllegalStateException: Fragment not attached to an activity",
            "Unable to start activity ComponentInfo{com.teleteh.xplayer2/com.teleteh.xplayer2.MainActivity}",
            "GPU allowed for the model: true; IllegalArgumentException: Internal error: Failed to apply delegate",
            "'other' came up as 1920x1080, mime video/hevc, version 1.1.5",
            "NoSuchMethodError: com.example.Foo::add at 12:34",
        )) assertEquals(text, Scrub.text(text))
        assertTrue(Scrub.text("/storage/emulated/0/a.mkv: open failed: EACCES (Permission denied)").contains("EACCES"))
        assertTrue(Scrub.text("first line\nat /sdcard/a b\nlast line").endsWith("last line"))
    }

    @Test
    fun `an error with nothing to remove is left as it is`() {
        val error = IllegalStateException("no surface", RuntimeException("codec"))
        assertSame(error, Scrub.throwable(error))
    }

    @Test
    fun `an error with a path keeps its trace and its kind, not the path`() {
        val cause = FileNotFoundException("/storage/emulated/0/Movies/Trip.mkv: open failed: ENOENT")
        val error = RuntimeException("Cannot start", cause)
        val out = Scrub.throwable(error)
        assertNotSame(error, out)
        assertArrayEquals(error.stackTrace, out.stackTrace)
        assertArrayEquals(cause.stackTrace, out.cause!!.stackTrace)
        assertFalse(out.stackTraceToString().contains("Trip"))
        assertTrue(out.cause!!.message!!.startsWith("java.io.FileNotFoundException"))
    }

    @Test
    fun `an error that causes itself does not loop`() {
        val a = RuntimeException("/sdcard/a.mkv")
        val b = RuntimeException("b", a)
        a.initCause(b)
        assertFalse(Scrub.throwable(a).stackTraceToString().contains("a.mkv"))
    }
}
