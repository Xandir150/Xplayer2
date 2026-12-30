package com.teleteh.xplayer2.ui.network

import com.teleteh.xplayer2.data.network.NetworkItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AddShareTest {

    @Test
    fun `the scheme may be left out and backslashes are accepted`() {
        assertEquals("smb://nas/films", smbAddress("nas/films"))
        assertEquals("smb://nas/films", smbAddress("  \\\\nas\\films "))
        assertEquals("smb://nas/films", smbAddress("//nas/films"))
        assertEquals("smb://nas/films", smbAddress("SMB://nas/films"))
        assertEquals("smb://user@192.168.1.5:1445/My Films", smbAddress("smb://user@192.168.1.5:1445/My Films"))
    }

    @Test
    fun `what names no server is refused`() {
        assertNull(smbAddress(""))
        assertNull(smbAddress("smb://"))
        assertNull(smbAddress("https://example.com/films"))
        assertNull(smbAddress("my nas/films"))
    }

    @Test
    fun `a typed name wins, but not over another folder`() {
        assertEquals("Home", shareName(" Home ", "smb://nas/films", emptyList()))
        val saved = listOf(NetworkItem.SmbShare("Home", "smb://old/films"))
        assertEquals("Home (2)", shareName("Home", "smb://nas/films", saved))
        assertEquals("Home", shareName("Home", "smb://old/films", saved))
    }

    @Test
    fun `without a name the folder names itself, else the server`() {
        assertEquals("films", shareName("", "smb://nas/media/films/", emptyList()))
        assertEquals("nas", shareName("", "smb://nas", emptyList()))
    }

    @Test
    fun `a made-up name does not take the place of another folder`() {
        val saved = listOf(
            NetworkItem.SmbShare("films", "smb://nas/films"),
            NetworkItem.SmbShare("films (2)", "smb://old/films"),
        )
        assertEquals("films (3)", shareName("", "smb://new/films", saved))
        // The same folder again keeps its name.
        assertEquals("films", shareName("", "smb://nas/films", saved))
    }

    @Test
    fun anFtpAddressIsKeptWithoutItsLogin() {
        assertEquals("ftp://nas/films", smbAddress(" ftp://ann:secret@nas/films "))
        assertEquals("ftp://nas:2121/", smbAddress("FTP://nas:2121"))
        assertNull(smbAddress("ftp://"))
        assertEquals("films", shareName("", "ftp://nas/films", emptyList()))
        assertEquals("nas", shareName("", "ftp://nas/", emptyList()))
    }
}
