package com.teleteh.xplayer2.util

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.InetSocketAddress

/** Links of Dropbox, pCloud, PeerTube and Nextcloud, with servers that answer as the real ones did. */
class LinkedSourcesTest {
    private lateinit var server: HttpServer
    private val asked = mutableListOf<String>()
    private val here get() = "http://127.0.0.1:${server.address.port}"

    @Before
    fun start() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.start()
    }

    @After
    fun stop() = server.stop(0)

    private fun answer(path: String, code: Int = 200, headers: Map<String, String> = emptyMap(), body: String = "") {
        server.createContext(path) { exchange: HttpExchange ->
            asked += exchange.requestURI.toString()
            headers.forEach { (name, value) -> exchange.responseHeaders.add(name, value) }
            val bytes = body.toByteArray()
            exchange.sendResponseHeaders(code, if (bytes.isEmpty()) -1 else bytes.size.toLong())
            if (bytes.isNotEmpty()) exchange.responseBody.write(bytes)
            exchange.close()
        }
    }

    // ----- Dropbox -----

    @Test
    fun `a shared file of Dropbox is asked for as the file`() {
        val link = "https://www.dropbox.com/scl/fi/ab12cd/Film%20SBS.mp4?rlkey=k3y&st=x1&dl=0"
        val stream = DropboxLink.stream(link)!!
        assertEquals("https://www.dropbox.com/scl/fi/ab12cd/Film%20SBS.mp4?rlkey=k3y&st=x1&dl=1", stream.url)
        assertEquals("Film SBS.mp4", stream.title)
        assertEquals("https://www.dropbox.com/s/ab12/a+b.mkv?dl=1", DropboxLink.direct("https://dropbox.com/s/ab12/a+b.mkv"))
        assertEquals("a+b.mkv", DropboxLink.fileName("https://dropbox.com/s/ab12/a+b.mkv"))
        assertEquals("https://www.dropbox.com/s/ab12/f.mp4?dl=1", DropboxLink.direct("https://www.dropbox.com/s/ab12/f.mp4?raw=1"))
    }

    @Test
    fun `every copy of a Dropbox link is one film in the history`() {
        val lasting = "https://www.dropbox.com/scl/fi/ab12cd/f.mp4?rlkey=k3y"
        assertEquals(lasting, DropboxLink.lasting("https://www.dropbox.com/scl/fi/ab12cd/f.mp4?rlkey=k3y&st=x1&dl=0"))
        assertEquals(lasting, DropboxLink.lasting("https://dropbox.com/scl/fi/ab12cd/f.mp4?st=y2&rlkey=k3y&dl=1"))
        assertEquals("$lasting&dl=1", DropboxLink.direct(lasting))
        assertEquals("https://www.dropbox.com/s/ab12/f.mp4", DropboxLink.lasting("https://www.dropbox.com/s/ab12/f.mp4?dl=0"))
        assertEquals("https://example.org/f.mp4?st=1", DropboxLink.lasting("https://example.org/f.mp4?st=1"))
    }

    @Test
    fun `folders and other pages of Dropbox are not files`() {
        for (link in listOf(
            "https://www.dropbox.com/scl/fo/ab12/h?rlkey=k&dl=0",
            "https://www.dropbox.com/sh/ab12/cd34?dl=0",
            "https://www.dropbox.com/home",
            "https://notdropbox.com/s/ab12/f.mp4",
            "https://dl.dropboxusercontent.com/s/ab12/f.mp4",
        )) assertNull(link, DropboxLink.direct(link))
    }

    // ----- Nextcloud -----

    @Test
    fun `a share of Nextcloud is known by its path`() {
        assertEquals("https://cloud.example.org/s/9LGNgMZqgaRqmTS/download",
            NextcloudLink.downloadUrl("https://cloud.example.org/s/9LGNgMZqgaRqmTS"))
        assertEquals("http://nas:8080/nextcloud/index.php/s/9LGNgMZqgaRqmTS/download",
            NextcloudLink.downloadUrl("http://nas:8080/nextcloud/index.php/s/9LGNgMZqgaRqmTS/?dir=/"))
        for (link in listOf(
            "https://cloud.example.org/s/short", "https://cloud.example.org/s/9LGNgMZqgaRqmTS/download",
            "https://cloud.example.org/videos/9LGNgMZqgaRqmTS.mp4", "smb://nas/s/9LGNgMZqgaRqmTS",
        )) assertFalse(link, NextcloudLink.matches(link))
    }

    @Test
    fun `a shared film of Nextcloud plays from its download address and keeps its name`() = runBlocking {
        answer("/s/9LGNgMZqgaRqmTS/download", 206, mapOf(
            "Content-Type" to "video/mp4",
            "Content-Disposition" to "attachment; filename*=UTF-8''Film%20SBS.mp4; filename=\"Film%20SBS.mp4\"",
        ), "x")
        val stream = NextcloudLink.resolve("$here/s/9LGNgMZqgaRqmTS")!!
        assertEquals("$here/s/9LGNgMZqgaRqmTS/download", stream.url)
        assertEquals("Film SBS.mp4", stream.title)
    }

    @Test
    fun `a link that leads to no film is played as it is`() = runBlocking {
        // A shared folder comes as a zip, and another site answers with a page.
        answer("/s/folderfolder1/download", 200, mapOf(
            "Content-Type" to "application/zip", "Content-Disposition" to "attachment; filename=\"Films.zip\"",
        ), "x")
        answer("/s/pagepagepage1/download", 200, mapOf("Content-Type" to "text/html; charset=UTF-8"), "<html>")
        answer("/s/gonegonegone1/download", 404)
        for (token in listOf("folderfolder1", "pagepagepage1", "gonegonegone1")) {
            assertEquals("$here/s/$token", NextcloudLink.resolve("$here/s/$token")!!.url)
        }
    }

    @Test
    fun `a link whose server does not answer is left to the player`() = runBlocking {
        val link = "$here/s/9LGNgMZqgaRqmTS"
        server.stop(0)
        assertEquals(link, NextcloudLink.resolve(link)!!.url)
    }

    @Test
    fun `only a change from http to https is followed by hand`() {
        fun on(url: String, code: Int, location: String?) = LinkHttp.secureAddress(url, code, location)
        assertEquals("https://a/b", on("http://a/b", 301, "https://a/b"))
        assertNull(on("http://a/b", 200, "https://a/b"))
        assertNull(on("https://a/b", 302, "https://c/d"))
        assertNull(on("http://a/b", 302, "file:///etc/hosts"))
        assertNull(on("http://a/b", 302, null))
    }

    // ----- PeerTube -----

    private val uuid = "9c9de5e8-0a1e-484a-b099-e80766180a6d"

    private fun video(server: String) = """
        {"uuid":"$uuid","name":"What is PeerTube?","previewPath":"/lazy-static/p.jpg","files":[],
         "streamingPlaylists":[{"playlistUrl":"$server/hls/master.m3u8","files":[
          {"resolution":{"id":720,"label":"720p"},"fileUrl":"$server/720.mp4","hasAudio":true,"hasVideo":true},
          {"resolution":{"id":1080,"label":"1080p"},"fileUrl":"$server/1080.mp4","hasAudio":true,"hasVideo":true},
          {"resolution":{"id":0,"label":"Audio"},"fileUrl":"$server/a.mp4","hasAudio":true,"hasVideo":false}
         ]}]}
    """

    @Test
    fun `a video of PeerTube has Auto and its qualities, the best first`() = runBlocking {
        answer("/api/v1/videos/$uuid", body = video("https://tube.example"))
        val stream = PeerTubeLink.resolve("$here/w/$uuid?start=5s")!!
        assertEquals(listOf("Auto", "1080p", "720p"), stream.variants.map { it.label })
        assertEquals("https://tube.example/hls/master.m3u8", stream.url)
        assertEquals("What is PeerTube?", stream.title)
        assertEquals("$here/lazy-static/p.jpg", stream.posterUrl)
    }

    @Test
    fun `picture and sound kept apart play through the playlist only`() {
        val apart = JSONObject(video("https://tube.example").replace("\"hasAudio\":true", "\"hasAudio\":false"))
        val stream = PeerTubeLink.stream("https://tube.example", apart)!!
        assertEquals(listOf("Auto"), stream.variants.map { it.label })
    }

    @Test
    fun `a silent video without a playlist still plays`() {
        val silent = JSONObject("""{"uuid":"$uuid","files":[
            {"resolution":{"id":480,"label":"480p"},"fileUrl":"https://tube.example/480.mp4","hasAudio":false,"hasVideo":true}]}""")
        assertEquals("https://tube.example/480.mp4", PeerTubeLink.stream("https://tube.example", silent)!!.url)
    }

    @Test
    fun `a video without a playlist plays its files, and addresses of other kinds are left out`() {
        val web = JSONObject("""{"uuid":"$uuid","files":[
            {"resolution":{"id":480,"label":"480p"},"fileUrl":"https://tube.example/480.mp4"},
            {"resolution":{"id":360,"label":"360p"},"fileUrl":"file:///sdcard/x.mp4"}],"streamingPlaylists":[]}""")
        val stream = PeerTubeLink.stream("https://tube.example", web)!!
        assertEquals("https://tube.example/480.mp4", stream.url)
        assertEquals(listOf("480p"), stream.variants.map { it.label })
        assertNull(PeerTubeLink.stream("https://tube.example", JSONObject("""{"uuid":"$uuid","files":[]}""")))
    }

    @Test
    fun `a link of the same shape that no PeerTube answers for is played as it is`() = runBlocking {
        answer("/api/v1/videos/$uuid", 404, body = "<html>")
        assertEquals("$here/w/$uuid", PeerTubeLink.resolve("$here/w/$uuid")!!.url)
        answer("/api/v1/videos/kkGMgK9ZtnKfYAgnEtQxbv", 403)
        val private = "$here/videos/watch/kkGMgK9ZtnKfYAgnEtQxbv"
        assertEquals(private, PeerTubeLink.resolve(private)!!.url)
    }

    @Test
    fun `other addresses with w in them are not videos`() {
        for (link in listOf("https://en.wikipedia.org/w/index.php", "https://example.org/w/short", "https://example.org/w/p/$uuid")) {
            assertFalse(link, PeerTubeLink.matches(link))
        }
        assertTrue(PeerTubeLink.matches("https://framatube.org/videos/embed/$uuid"))
    }

    // ----- pCloud -----

    @Test
    fun `the code of a pCloud link is found in all its forms`() {
        assertEquals("XZab12", PCloudLink.code("https://u.pcloud.link/publink/show?code=XZab12"))
        assertEquals("XZab12", PCloudLink.code("https://my.pcloud.com/#page=publink&code=XZab12"))
        assertNull(PCloudLink.code("https://u.pcloud.link/publink/show"))
        assertNull(PCloudLink.code("https://evil.example/publink/show?code=XZab12"))
        assertEquals("https://eapi.pcloud.com", PCloudLink.apiHosts("https://e.pcloud.link/publink/show?code=a").first())
        assertEquals("https://api.pcloud.com", PCloudLink.apiHosts("https://u.pcloud.link/publink/show?code=a").first())
    }

    @Test
    fun `a pCloud file is asked of the region that knows it`() = runBlocking {
        answer("/us/showpublink", body = """{"result":7001,"error":"Invalid link 'code'."}""")
        answer("/eu/showpublink", body = """{"result":0,"metadata":{"name":"Film SBS.mkv","isfolder":false}}""")
        answer("/eu/getpublinkdownload", body = """{"result":0,"hosts":["p-def3.pcloud.com"],"path":"/cBZ/Film SBS.mkv"}""")
        val stream = PCloudLink.resolve("https://u.pcloud.link/publink/show?code=XZab12", listOf("$here/us", "$here/eu"))!!
        assertEquals("https://p-def3.pcloud.com/cBZ/Film%20SBS.mkv", stream.url)
        assertEquals("Film SBS.mkv", stream.title)
    }

    @Test
    fun `a pCloud region that fails does not end the search`() = runBlocking {
        answer("/down/showpublink", 503)
        answer("/up/showpublink", body = """{"result":0,"metadata":{"name":"f.mp4","isfolder":false}}""")
        answer("/up/getpublinkdownload", body = """{"result":0,"hosts":["def3.pcloud.com"],"path":"/f.mp4"}""")
        val link = "https://u.pcloud.link/publink/show?code=XZab12"
        assertEquals("https://def3.pcloud.com/f.mp4", PCloudLink.resolve(link, listOf("$here/down", "$here/up"))!!.url)
    }

    @Test
    fun `a pCloud folder or a dead link gives nothing`() = runBlocking {
        answer("/folder/showpublink", body = """{"result":0,"metadata":{"isfolder":true}}""")
        answer("/dead/showpublink", body = """{"result":7001}""")
        val link = "https://u.pcloud.link/publink/show?code=XZab12"
        assertNull(PCloudLink.resolve(link, listOf("$here/folder")))
        assertNull(PCloudLink.resolve(link, listOf("$here/dead")))
    }

    @Test
    fun `only pCloud's own servers are taken for the file`() {
        fun address(host: String) = PCloudLink.fileAddress(JSONObject("""{"hosts":["$host"],"path":"/f.mp4"}"""))
        assertEquals("https://def3.pcloud.com/f.mp4", address("def3.pcloud.com"))
        assertNull(address("evil.example"))
        assertNull(address("evil.example/.pcloud.com"))
        assertNull(address("evil.example?.pcloud.com"))
    }
}
