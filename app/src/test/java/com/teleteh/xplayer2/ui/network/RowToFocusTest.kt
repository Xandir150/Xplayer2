package com.teleteh.xplayer2.ui.network

import com.teleteh.xplayer2.data.network.NetworkItem
import org.junit.Assert.assertEquals
import org.junit.Test

class RowToFocusTest {
    private val share = NetworkItem.SmbShare("Films", "smb://nas/films/")
    private fun folder(name: String) = NetworkItem.SmbEntryItem(name, "smb://nas/films/$name/", true, 0)
    private fun container(id: String) = NetworkItem.DlnaContainer(id, id, "0", "http://box/", "http://box/ctl")

    @Test
    fun aFolderStartsAtItsFirstEntryAfterTheUpRow() {
        assertEquals(1, rowToFocus(listOf(NetworkItem.SmbUp("films"), folder("a"), folder("b")), null))
    }

    @Test
    fun aMediaServerFolderStartsAtItsFirstEntryAfterTheUpRow() {
        assertEquals(1, rowToFocus(listOf(NetworkItem.DlnaUp("Server"), container("1"), container("2")), null))
        assertEquals(0, rowToFocus(listOf(NetworkItem.DlnaUp("Server")), null))
    }

    @Test
    fun goingUpReturnsToTheFolderLeft() {
        assertEquals(2, rowToFocus(listOf(NetworkItem.SmbUp("films"), folder("a"), folder("b")), folder("b").uri))
        assertEquals(1, rowToFocus(listOf(container("1"), container("2")), "2"))
        assertEquals(1, rowToFocus(listOf(NetworkItem.DlnaDevice("Box", "http://box/", null, null), share), share.uri))
    }

    @Test
    fun aFolderThatIsGoneFallsBackToTheFirstEntry() {
        assertEquals(1, rowToFocus(listOf(NetworkItem.SmbUp("films"), folder("a")), "smb://nas/films/gone/"))
    }

    @Test
    fun anEmptyFolderStartsAtTheUpRowAndNoRowsAtNothing() {
        assertEquals(0, rowToFocus(listOf(NetworkItem.SmbUp("films")), null))
        assertEquals(-1, rowToFocus(emptyList(), null))
    }
}
