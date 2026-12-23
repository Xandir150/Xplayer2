package com.teleteh.xplayer2.data.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.InterruptedIOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket

class ServerReachTest {
    private val here = listOf(InetAddress.getByName("127.0.0.1"))

    private fun closedPort() = ServerSocket(0, 1, here[0]).use { it.localPort }

    /** A server whose queue is full takes no connection and refuses none, like an address nobody has. */
    private fun <T> silent(block: (Int) -> T): T = ServerSocket(0, 1, here[0]).use { server ->
        val filling = List(64) { Socket() }
        try {
            for (s in filling) {
                try { s.connect(server.localSocketAddress, 100) } catch (_: java.io.IOException) { break }
            }
            block(server.localPort)
        } finally {
            filling.forEach { it.close() }
        }
    }

    @Test fun aServerThatIsThereIsFoundAlsoAtItsSecondPort() {
        ServerSocket(0, 5, here[0]).use {
            ServerReach.check(here, listOf(it.localPort), 2_000)
            ServerReach.check(here, listOf(closedPort(), it.localPort), 2_000)
        }
    }

    @Test fun aRefusalIsKnownAtOnceAndMayBeTriedAgain() {
        val e = assertThrows(ServerUnreachableException::class.java) {
            ServerReach.check(here, listOf(closedPort(), closedPort()), 2_000)
        }
        assertFalse(e.slow)
    }

    /** A media server says where it is itself, and may say a port there is none of. */
    @Test fun aPortThereIsNoneOfIsNobodyToAsk() {
        assertThrows(ServerUnreachableException::class.java) {
            ServerReach.check(listOf(InetAddress.getLoopbackAddress()), ServerReach.ports("http", 99999), 1_000)
        }
    }

    @Test fun silenceEndsAfterTheTimeGiven() = silent { port ->
        val start = System.nanoTime()
        val e = assertThrows(ServerUnreachableException::class.java) {
            ServerReach.check(here, listOf(port), timeoutMs = 2_200)
        }
        assertTrue(e.slow)
        assertTrue((System.nanoTime() - start) / 1_000_000 in 2_000..3_500)
    }

    @Test fun aFilmThatIsClosedMeanwhileSaysNothingAboutTheServer() = silent { port ->
        Thread.currentThread().interrupt()
        try {
            assertThrows(InterruptedIOException::class.java) { ServerReach.check(here, listOf(port), 2_000) }
        } finally {
            Thread.interrupted()
        }
        Unit
    }

    @Test fun thePortIsTheOneOfTheAddressOrOfItsKind() {
        assertEquals(listOf(8200), ServerReach.ports("http", 8200))
        assertEquals(listOf(80), ServerReach.ports("http", -1))
        assertEquals(listOf(443), ServerReach.ports("https", -1))
        assertEquals(listOf(445, 139), ServerReach.ports("SMB", -1))
    }

    @Test fun theSearchForANameHasTheSameLimit() {
        val start = System.nanoTime()
        val e = assertThrows(ServerUnreachableException::class.java) {
            ServerReach.check("nas", listOf(445), timeoutMs = 300) { Thread.sleep(5_000); here }
        }
        assertTrue(e.slow)
        assertTrue((System.nanoTime() - start) / 1_000_000 < 2_000)
        val unknown = assertThrows(ServerUnreachableException::class.java) {
            ServerReach.check("nas", listOf(445)) { throw java.net.UnknownHostException(it) }
        }
        assertFalse(unknown.slow)
        ServerSocket(0, 5, here[0]).use { server -> ServerReach.check("nas", listOf(server.localPort)) { here } }
    }
}
