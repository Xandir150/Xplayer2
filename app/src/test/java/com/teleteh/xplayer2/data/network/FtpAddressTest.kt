package com.teleteh.xplayer2.data.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FtpAddressTest {
    @Test
    fun `an address is taken apart and put together again`() {
        val at = FtpAddress.parse("FTP://nas:2121/films/Die%20Hard.mkv")!!
        assertEquals("nas", at.host)
        assertEquals(2121, at.port)
        assertEquals(listOf("films", "Die Hard.mkv"), at.path)
        assertEquals("ftp://nas:2121/films/Die%20Hard.mkv", at.uri())
        assertEquals("ftp://nas:2121/films/", at.parent().uri(folder = true))
        assertEquals("ftp://nas/", FtpAddress.parse("ftp://nas")!!.uri())
    }

    @Test
    fun `the bytes of a name stay the server's own`() {
        // "Фильм" as an old server has it, in Windows-1251.
        val address = "ftp://nas/%D4%E8%EB%FC%EC.avi"
        val at = FtpAddress.parse(address)!!
        assertEquals(address, at.uri())
        assertEquals("Фильм.avi", FtpAddress.display(at.path.single(), "ru"))
        // Typed letters go as UTF-8.
        assertEquals("ftp://nas/%D0%A4.avi", FtpAddress.parse("ftp://nas/Ф.avi")!!.uri())
    }

    @Test
    fun `signs that mean something in an address are escaped`() {
        val at = FtpAddress.parse("ftp://nas/films")!!.child("#1 what? 100%.mkv")
        assertEquals("ftp://nas/films/%231%20what%3F%20100%25.mkv", at.uri())
        assertEquals(at, FtpAddress.parse(at.uri()))
    }

    @Test
    fun `a login is read and not kept in the address`() {
        val at = FtpAddress.parse("ftp://ann:p%40ss@[fe80::1]:21/x")!!
        assertEquals("ann", at.user)
        assertEquals("p@ss", at.password)
        assertEquals("ftp://[fe80::1]/x", at.uri())
        assertEquals("ftp://nas", FtpAddress.parse("ftp://NAS:21/x")!!.key)
        assertNull(FtpAddress.parse("ftp://nas/x")!!.user)
    }

    @Test
    fun `what could carry another command or leave the folder is refused`() {
        assertNull(FtpAddress.parse("ftp://nas/a%0D%0ADELE%20b"))
        assertNull(FtpAddress.parse("ftp://a%0Ab:x@nas/"))
        assertNull(FtpAddress.parse("ftp://nas/a/../b"))
        assertNull(FtpAddress.parse("ftp://nas/%2e%2e/b"))
        assertNull(FtpAddress.parse("ftp://nas:99999/"))
        assertNull(FtpAddress.parse("ftp:///x"))
        assertNull(FtpAddress.parse("smb://nas/x"))
    }
}
