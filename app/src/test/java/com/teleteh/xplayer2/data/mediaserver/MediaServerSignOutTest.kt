package com.teleteh.xplayer2.data.mediaserver

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList

class MediaServerSignOutTest {

    /** Each request as "METHOD path", and apart from that everything that was sent in headers. */
    private val asked = CopyOnWriteArrayList<String>()
    private val sent = CopyOnWriteArrayList<String>()

    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { exchange ->
            asked += "${exchange.requestMethod} ${exchange.requestURI.path}"
            sent += exchange.requestHeaders.values.flatten()
            val body = """{"Id":"abc","ServerName":"Home","Version":"4.9.3.0"}""".toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        start()
    }

    private val client = ClientIdentity("device", "Phone", "1.0")

    private fun account(id: String = "abc", port: Int = server.address.port) = MediaServerAccount(
        ServerKind.EMBY, id, "Home", "http://127.0.0.1:$port", "user", "name", "secret-token",
    )

    @After
    fun stop() = server.stop(0)

    @Test
    fun `signing out ends the session on the server`() = runBlocking {
        MediaServers.logOut(account(), client) { false }

        assertEquals(listOf("GET /System/Info/Public", "POST /Sessions/Logout"), asked)
        assertTrue(sent.any { "secret-token" in it })
    }

    @Test
    fun `the token is not sent to another server at the same address`() = runBlocking {
        MediaServers.logOut(account(id = "other"), client) { false }

        assertEquals(listOf("GET /System/Info/Public"), asked)
        assertFalse(sent.any { "secret-token" in it })
    }

    @Test
    fun `a token the phone signed in with again is left alone`() = runBlocking {
        MediaServers.logOut(account(), client) { true }

        assertEquals(listOf("GET /System/Info/Public"), asked)
    }

    @Test
    fun `a server that is not there is no error`() = runBlocking {
        val port = server.address.port
        server.stop(0)

        MediaServers.logOut(account(port = port), client) { false }

        assertTrue(asked.isEmpty())
    }
}
