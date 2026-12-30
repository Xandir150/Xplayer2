package com.teleteh.xplayer2.data.mediaserver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaServerDiscoveryTest {

    @Test
    fun `a jellyfin answer is tried where it came from before the address it states`() {
        // A server in a container states an address nobody else can reach.
        val answer = MediaServerDiscovery.parse(
            """{"Address":"http://172.17.0.2:8096","Id":"abc","Name":"Home"}""", "192.168.1.20", 7359,
        )!!
        assertEquals("abc", answer.id)
        assertEquals("Home", answer.name)
        assertEquals(listOf("http://192.168.1.20:8096", "http://172.17.0.2:8096"), answer.addresses)
    }

    @Test
    fun `a plex answer gives its port and name`() {
        val answer = MediaServerDiscovery.parse(
            "HTTP/1.0 200 OK\r\nContent-Type: plex/media-server\r\nName: Den\r\nPort: 32400\r\n" +
                "Resource-Identifier: 1f2e\r\n\r\n",
            "192.168.1.30", 32414,
        )!!
        assertTrue(answer.plex)
        assertEquals("1f2e", answer.id)
        assertEquals("Den", answer.name)
        assertEquals(listOf("http://192.168.1.30:32400"), answer.addresses)
    }

    @Test
    fun `other traffic is no server`() {
        assertNull(MediaServerDiscovery.parse("who is JellyfinServer?", "192.168.1.2", 7359))
        assertNull(MediaServerDiscovery.parse("""{"Id":"abc"}""", "192.168.1.2", 7359))
        assertNull(MediaServerDiscovery.parse("""{"Id":"a","Address":"file:///etc"}""", "192.168.1.2", 7359))
        assertNull(MediaServerDiscovery.parse("HTTP/1.1 200 OK\r\nContent-Type: other\r\n", "192.168.1.2", 32414))
    }

    @Test
    fun `a typed address of a server is asked at the usual ports`() {
        assertEquals(
            listOf("http://192.168.1.5:8096", "http://192.168.1.5:32400"),
            MediaServerDiscovery.typedAddresses(" 192.168.1.5 "),
        )
        assertEquals(listOf("http://nas:9000"), MediaServerDiscovery.typedAddresses("nas:9000"))
        assertEquals("https://media.example.org", MediaServerDiscovery.typedAddresses("media.example.org").first())
        assertEquals("http://nas.local:8096", MediaServerDiscovery.typedAddresses("nas.local").first())
        assertEquals(listOf("https://x.org/jellyfin"), MediaServerDiscovery.typedAddresses("https://x.org/jellyfin/web/"))
        assertEquals("http://nas/emby", MediaServerDiscovery.typedAddresses("http://nas/emby").last())
        assertEquals(listOf("https://media.example.org"), MediaServerDiscovery.typedAddresses("https://media.example.org/"))
        assertEquals(
            listOf("http://192.168.1.5:8096"),
            MediaServerDiscovery.typedAddresses("http://192.168.1.5:8096/web/index.html"),
        )
    }

    @Test
    fun `the address of a film is not taken for a server`() {
        for (typed in listOf(
            "http://192.168.1.5/films/a.mkv", "https://youtu.be/abc", "http://x.org/?v=1",
            "smb://192.168.1.5", "http://user:pass@192.168.1.5", "not an address",
        )) assertEquals(typed, emptyList<String>(), MediaServerDiscovery.typedAddresses(typed))
    }

    @Test
    fun `plex's own name for a home address moves with the server`() {
        assertEquals(
            "https://192-168-7-9.0a1b.plex.direct:32400",
            MediaServers.follow("https://192-168-1-5.0a1b.plex.direct:32400", "http://192.168.7.9:32400"),
        )
        assertNull(MediaServers.follow("https://media.example.org", "http://192.168.1.9:32400"))
    }

    @Test
    fun `a saved sign-in follows a server only inside the home network`() {
        assertTrue(MediaServers.movable("http://192.168.1.5:8096", "http://192.168.1.9:8096"))
        // Another network's machine is not the server that moved.
        assertEquals(false, MediaServers.movable("http://10.0.0.2:8096", "http://172.20.1.1:8096"))
        assertEquals(false, MediaServers.movable("http://192.168.1.5:8096", "http://192.168.2.5:8096"))
        assertEquals(false, MediaServers.movable("https://media.example.org", "http://192.168.1.9:8096"))
        assertEquals(false, MediaServers.movable("http://192.168.1.5:8096", "http://8.8.8.8:8096"))
        assertEquals(false, MediaServers.movable("http://192.168.1.5:8096", "http://192.168.1.example.org:8096"))
    }
}
