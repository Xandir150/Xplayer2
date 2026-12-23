package com.teleteh.xplayer2.ui.pclink

import com.teleteh.xplayer2.data.network.PcLinkPairing
import com.teleteh.xplayer2.data.network.PcLinkServer
import com.teleteh.xplayer2.ui.util.CardPosition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PcListTest {

    private fun pc(id: String, host: String? = null) = PcLinkPairing(
        serverId = id, name = id, ltk = ByteArray(32),
        createdAt = "2026-01-01T00:00:00Z", lastSeenAt = "2026-01-01T00:00:00Z", lastHost = host,
    )

    private fun server(host: String, id: String?) =
        PcLinkServer("pc", host, 1, 2, 1, id)

    @Test
    fun `no computers, no rows`() {
        assertEquals(emptyList<PcRow>(), pcRows(emptyList(), Presence.NOT_SEEN))
    }

    @Test
    fun `one computer is its card and the way to add another`() {
        val only = pc("a")
        assertEquals(
            listOf(PcRow.Hero(only, Presence.LOOKING), PcRow.Add(CardPosition.SINGLE)),
            pcRows(listOf(only), Presence.LOOKING),
        )
    }

    @Test
    fun `the others stand under a heading, in one card with the adding row`() {
        val rows = pcRows(listOf(pc("a"), pc("b"), pc("c")), Presence.ONLINE)
        assertEquals(PcRow.OthersHeader, rows[1])
        assertEquals(
            listOf(CardPosition.FIRST, CardPosition.MIDDLE),
            rows.filterIsInstance<PcRow.Other>().map { it.place },
        )
        assertEquals(PcRow.Add(CardPosition.LAST), rows.last())
    }

    @Test
    fun `a server is known by what it says it is, and by its address only if it says nothing`() {
        val saved = pc("abc", host = "10.0.0.2")
        assertTrue(isSameComputer(server("10.0.0.9", "ABC"), saved))
        assertFalse(isSameComputer(server("10.0.0.2", "other"), saved))
        assertTrue(isSameComputer(server("10.0.0.2", null), saved))
        assertFalse(isSameComputer(server("10.0.0.9", null), saved))
    }
}
