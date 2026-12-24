package com.teleteh.xplayer2.ui.network

import com.teleteh.xplayer2.R
import com.teleteh.xplayer2.data.network.NetworkItem
import com.teleteh.xplayer2.data.network.ServerUnreachableException
import com.teleteh.xplayer2.data.network.WebSourceType
import com.teleteh.xplayer2.ui.util.CardPosition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException

class NetworkRowsTest {

    private val share = NetworkItem.SmbShare("films", "smb://nas/films")
    private val found = NetworkItem.SmbServer("NAS", "192.168.1.10", 445)

    private fun headers(rows: List<NetworkRow>) = rows.filterIsInstance<NetworkRow.Header>()

    @Test
    fun `with nothing saved the own section is the row that adds a folder`() {
        val mine = sourceSections(emptyList(), searching = false, allowed = true).mine
        assertEquals(
            listOf(
                NetworkRow.Header(R.string.network_my_folders),
                NetworkRow.AddFolder(CardPosition.SINGLE),
            ),
            mine,
        )
    }

    @Test
    fun `saved folders and the adding row make one card`() {
        val mine = sourceSections(listOf(share), searching = false, allowed = true).mine
        assertEquals(CardPosition.FIRST, (mine[1] as NetworkRow.Source).place)
        assertEquals(NetworkRow.AddFolder(CardPosition.LAST), mine[2])
    }

    @Test
    fun `an empty search says so only when it has ended`() {
        val searching = sourceSections(emptyList(), searching = true, allowed = true).others
        assertEquals(listOf(NetworkRow.Header(R.string.network_found_nearby, searching = true)), searching)

        val done = sourceSections(emptyList(), searching = false, allowed = true).others
        assertEquals(NetworkRow.Note(R.string.network_nothing_found), done[1])
    }

    @Test
    fun `without the permission the section says why and does not spin`() {
        val others = sourceSections(emptyList(), searching = true, allowed = false).others
        assertFalse(headers(others).single().searching)
        assertEquals(NetworkRow.Note(R.string.network_not_allowed), others[1])
    }

    @Test
    fun `links have their own section, shown only when there are any`() {
        val link = NetworkItem.WebSource(WebSourceType.VK_GROUP, "A link", "https://example.com")
        val others = sourceSections(listOf(found, link), searching = false, allowed = true).others
        assertEquals(
            listOf(R.string.network_found_nearby, R.string.network_links),
            headers(others).map { it.title },
        )
        assertEquals(1, headers(sourceSections(listOf(found), false, true).others).size)
    }

    @Test
    fun `a source carries its state`() {
        val rows = folderRows(listOf(share, found)) { if (it == found) RowState.FAILED else RowState.IDLE }
        assertEquals(
            listOf(RowState.IDLE, RowState.FAILED),
            rows.map { (it as NetworkRow.Source).state },
        )
    }

    @Test
    fun `a folder with nothing but the way back says that it is empty`() {
        val empty = NetworkRow.Note(R.string.folder_empty)
        assertEquals(empty, folderRows(listOf(NetworkItem.SmbUp("Films"))).last())
        assertEquals(empty, folderRows(listOf(NetworkItem.DlnaUp("Films"))).last())
        val film = NetworkItem.SmbEntryItem("Film.mkv", "smb://nas/Films/Film.mkv", false, 1)
        assertFalse(empty in folderRows(listOf(NetworkItem.SmbUp("Films"), film)))
    }

    @Test
    fun `silence is unreachable, an answer that refuses is not`() {
        assertTrue(isUnreachable(SocketTimeoutException()))
        assertTrue(isUnreachable(IOException("wrapped", ConnectException())))
        assertFalse(isUnreachable(IOException("access denied")))
        assertTrue(isUnreachable(ServerUnreachableException(slow = true, cause = null)))
    }

    @Test
    fun `the up row of a network drive names the folder it is in`() {
        assertEquals("Films", folderName("smb://nas/video/Films/"))
        assertEquals("Family Video Archive", folderName("smb://nas/Family Video Archive"))
        assertEquals("nas", folderName("smb://nas/"))
        assertEquals("nas", folderName("smb://alex:secret@nas"))
        assertEquals("films@home", folderName("smb://alex@nas/films@home"))
    }
}
