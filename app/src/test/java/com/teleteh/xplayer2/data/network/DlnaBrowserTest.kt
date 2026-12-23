package com.teleteh.xplayer2.data.network

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/** DlnaBrowser against a real local HTTP server that speaks just enough ContentDirectory. */
class DlnaBrowserTest {
    private lateinit var server: HttpServer
    private val requests = CopyOnWriteArrayList<Pair<Int, Int>>() // (start, count) per request
    private var handler: (HttpExchange, Int, Int) -> Unit = { _, _, _ -> }

    private val url get() = "http://127.0.0.1:${server.address.port}/ctl"

    @Before fun start() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/ctl") { ex ->
            val body = ex.requestBody.readBytes().toString(Charsets.UTF_8)
            val start = Regex("<StartingIndex>(\\d+)<").find(body)!!.groupValues[1].toInt()
            val count = Regex("<RequestedCount>(\\d+)<").find(body)!!.groupValues[1].toInt()
            requests += start to count
            handler(ex, start, count)
            ex.close()
        }
        server.start()
    }

    @After fun stop() = server.stop(0)

    private fun reply(ex: HttpExchange, code: Int, body: String) {
        val b = body.toByteArray()
        ex.sendResponseHeaders(code, b.size.toLong())
        ex.responseBody.use { it.write(b) }
    }

    private fun page(from: Int, n: Int, total: Int): String {
        val didl = StringBuilder("<DIDL-Lite>")
        for (i in from until from + n) {
            didl.append("<item id=\"$i\" parentID=\"0\"><dc:title>T$i</dc:title>")
                .append("<res protocolInfo=\"http-get:*:video/mp4:*\">http://h/$i.mp4?a=1&amp;b=2</res></item>")
        }
        didl.append("</DIDL-Lite>")
        val escaped = didl.toString().replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        return "<s:Envelope><s:Body><u:BrowseResponse><Result>$escaped</Result>" +
            "<NumberReturned>$n</NumberReturned><TotalMatches>$total</TotalMatches>" +
            "</u:BrowseResponse></s:Body></s:Envelope>"
    }

    @Test fun takesTheServersPosterWhenItNamesOne() {
        handler = { ex, _, _ ->
            val didl = "<DIDL-Lite><item id=\"1\"><dc:title>A</dc:title>" +
                "<upnp:albumArtURI dlna:profileID=\"JPEG_TN\">http://h/a.jpg?s=1&amp;t=2</upnp:albumArtURI>" +
                "<res protocolInfo=\"http-get:*:video/mp4:*\">http://h/a.mp4</res></item>" +
                "<item id=\"2\"><dc:title>B</dc:title><upnp:albumArtURI>file:///etc/x</upnp:albumArtURI>" +
                "<res protocolInfo=\"http-get:*:video/mp4:*\">http://h/b.mp4</res></item></DIDL-Lite>"
            val escaped = didl.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
            reply(ex, 200, "<s:Envelope><s:Body><u:BrowseResponse><Result>$escaped</Result>" +
                "<NumberReturned>2</NumberReturned><TotalMatches>2</TotalMatches>" +
                "</u:BrowseResponse></s:Body></s:Envelope>")
        }
        val items = runBlocking { DlnaBrowser().browse(url, "0") }.items
        assertEquals(listOf("http://h/a.jpg?s=1&t=2", null), items.map { it.artUrl })
    }

    /** As MiniDLNA answers: length and size on the film, its picture as one more resource. */
    @Test fun readsLengthSizeAndAPictureOfferedAsAResource() {
        handler = { ex, _, _ ->
            val video = "protocolInfo=\"http-get:*:video/x-matroska:*\""
            val didl = "<DIDL-Lite><item id=\"1\"><dc:title>A</dc:title>" +
                "<res size=\"17666408448\" duration=\"1:58:33.257\" $video>http://h/a.mkv</res>" +
                "<res protocolInfo=\"http-get:*:text/srt:*\">http://h/a.srt</res>" +
                "<res protocolInfo=\"http-get:*:image/jpeg:DLNA.ORG_PN=JPEG_TN\">http://h/a.jpg</res></item>" +
                "<item id=\"2\"><dc:title>B</dc:title>" +
                "<res size=\"0\" duration=\"0:00:00.000\" $video>http://h/b.mkv</res></item>" +
                "<item id=\"3\"><dc:title>C</dc:title>" +
                "<res size=\"many\" duration=\"NaN:00\" $video>http://h/c.mkv</res></item></DIDL-Lite>"
            val escaped = didl.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
            reply(ex, 200, "<s:Envelope><s:Body><u:BrowseResponse><Result>$escaped</Result>" +
                "<NumberReturned>3</NumberReturned><TotalMatches>3</TotalMatches>" +
                "</u:BrowseResponse></s:Body></s:Envelope>")
        }
        val items = runBlocking { DlnaBrowser().browse(url, "0") }.items
        assertEquals(listOf(7_113_257L, null, null), items.map { it.durationMs })
        assertEquals(listOf(17_666_408_448L, null, null), items.map { it.size })
        assertEquals(listOf("http://h/a.jpg", null, null), items.map { it.artUrl })
        assertEquals("video/x-matroska", items.first().mime)
    }

    @Test fun followsPagingUntilTotalMatches() {
        handler = { ex, start, count ->
            val n = minOf(count, 450 - start)
            reply(ex, 200, page(start, n, 450))
        }
        val res = runBlocking { DlnaBrowser().browse(url, "0") }
        assertEquals(450, res.items.size)
        assertFalse(res.truncated)
        assertEquals(listOf(0 to 200, 200 to 200, 400 to 200), requests.toList())
        assertEquals("T0", res.items.first().title)
        assertEquals("T449", res.items.last().title)
    }

    @Test fun decodesDidlEntitiesInUrls() {
        handler = { ex, _, _ -> reply(ex, 200, page(0, 1, 1)) }
        val res = runBlocking { DlnaBrowser().browse(url, "0") }
        assertEquals("http://h/0.mp4?a=1&b=2", res.items.single().resUrl)
    }

    @Test fun stopsOnShortPageWhenServerReportsNoTotal() {
        handler = { ex, start, _ -> reply(ex, 200, page(start, 30, 0)) }
        val res = runBlocking { DlnaBrowser().browse(url, "0") }
        assertEquals(30, res.items.size)
        assertEquals(1, requests.size)
    }

    @Test fun anEmptyFolderIsNotAnError() {
        handler = { ex, _, _ -> reply(ex, 200, page(0, 0, 0)) }
        val res = runBlocking { DlnaBrowser().browse(url, "0") }
        assertTrue(res.items.isEmpty() && res.containers.isEmpty())
    }

    @Test fun soapFaultIsReportedNotHiddenAsEmpty() {
        handler = { ex, _, _ ->
            reply(ex, 500, "<s:Envelope><s:Body><s:Fault><detail><UPnPError>" +
                "<errorCode>701</errorCode><errorDescription>No such object</errorDescription>" +
                "</UPnPError></detail></s:Fault></s:Body></s:Envelope>")
        }
        try {
            runBlocking { DlnaBrowser().browse(url, "bad") }
            fail("expected DlnaBrowseException")
        } catch (e: DlnaBrowser.DlnaBrowseException) {
            assertTrue(e.message, e.message!!.contains("No such object") && e.message!!.contains("701"))
        }
    }

    @Test fun failureOnALaterPageFailsTheWholeBrowse() {
        handler = { ex, start, count ->
            if (start == 0) reply(ex, 200, page(0, count, 450)) else reply(ex, 500, "boom")
        }
        try {
            runBlocking { DlnaBrowser().browse(url, "0") }
            fail("a half-listed folder must not look complete")
        } catch (_: DlnaBrowser.DlnaBrowseException) {
        }
    }

    @Test fun unreachableServerThrows() {
        val dead = url
        server.stop(0)
        try {
            runBlocking { DlnaBrowser().browse(dead, "0") }
            fail("expected DlnaBrowseException")
        } catch (_: DlnaBrowser.DlnaBrowseException) {
        }
    }

    @Test fun endlessServerIsCutOffAndFlagged() {
        handler = { ex, start, count -> reply(ex, 200, page(start, count, 10_000_000)) }
        val res = runBlocking { DlnaBrowser().browse(url, "0") }
        assertTrue(res.truncated)
        assertTrue(res.items.size <= DlnaBrowser.MAX_ENTRIES)
        assertTrue(requests.size <= DlnaBrowser.MAX_PAGES)
    }

    @Test fun rejectsNonHttpControlUrl() {
        try {
            runBlocking { DlnaBrowser().browse("file:///etc/passwd", "0") }
            fail("expected DlnaBrowseException")
        } catch (_: DlnaBrowser.DlnaBrowseException) {
        }
    }

    /** Microsoft's server: every out argument carries a data type attribute. */
    @Test fun acceptsAttributesAndPrefixesOnTheAnswerTags() {
        val dt = "xmlns:dt=\"urn:schemas-microsoft-com:datatypes\" dt:dt="
        handler = { ex, start, count ->
            val n = minOf(count, 250 - start)
            reply(ex, 200, page(start, n, 250)
                .replace("<Result>", "<Result $dt\"string\">")
                .replace("<NumberReturned>", "<m:NumberReturned $dt\"ui4\">").replace("</NumberReturned>", "</m:NumberReturned>")
                .replace("<TotalMatches>", "<TotalMatches $dt\"ui4\">"))
        }
        val res = runBlocking { DlnaBrowser().browse(url, "0") }
        assertEquals(250, res.items.size)
        assertEquals(listOf(0 to 200, 200 to 200), requests.toList())
        assertEquals("video/mp4", res.items.first().mime)
    }

    @Test fun acceptsAPrefixOnResult() {
        handler = { ex, _, _ ->
            reply(ex, 200, page(0, 1, 1).replace("<Result>", "<u:Result>").replace("</Result>", "</u:Result>"))
        }
        assertEquals(1, runBlocking { DlnaBrowser().browse(url, "0") }.items.size)
    }

    @Test fun listsContainersAndEscapesRawFileNamesInUrls() {
        val didl = "<DIDL-Lite><container id=\"7\" parentID=\"0\" childCount=\"2\"><dc:title>Films &amp; more</dc:title></container>" +
            "<container parentID=\"0\" id=\"8&amp;x\"><dc:title/></container>" +
            "<item id=\"9\" refID=\"1\"><dc:title>M</dc:title><res>http://h/My Movie [1].mp4</res></item>" +
            "<item id=\"10\"><dc:title>N</dc:title><res>http://h/Movie#1.mkv</res></item></DIDL-Lite>"
        handler = { ex, _, _ ->
            val escaped = didl.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
            reply(ex, 200, "<Result>$escaped</Result><NumberReturned>3</NumberReturned><TotalMatches>3</TotalMatches>")
        }
        val res = runBlocking { DlnaBrowser().browse(url, "0") }
        assertEquals(
            listOf(DlnaBrowser.Container("7", "0", "Films & more"), DlnaBrowser.Container("8&x", "0", "8&x")),
            res.containers
        )
        assertEquals(listOf("http://h/My%20Movie%20%5B1%5D.mp4", "http://h/Movie%231.mkv"), res.items.map { it.resUrl })
    }

    private fun describe(body: String): String? {
        server.createContext("/desc.xml") { ex -> reply(ex, 200, body); ex.close() }
        return runBlocking {
            DlnaBrowser().resolveContentDirectoryControlUrl("http://127.0.0.1:${server.address.port}/desc.xml")
        }
    }

    @Test fun findsTheContentDirectoryAmongServices() {
        val control = describe("<root><URLBase>http://10.0.0.2:80/</URLBase><serviceList>" +
            "<service><serviceType>urn:x:ConnectionManager:1</serviceType><controlURL>/cm</controlURL></service>" +
            "<service><serviceType>urn:x:ContentDirectory:1</serviceType><controlurl> /cd </controlurl></service>" +
            "</serviceList></root>")
        assertEquals("http://10.0.0.2:80/cd", control)
    }

    /** Each of these took a lazy regex time quadratic in the size: minutes at 2 MB. */
    @Test(timeout = 20_000) fun hostileDescriptionsAreScannedInLinearTime() {
        assertNull(describe("<service>".repeat(200_000)))
        server.removeContext("/desc.xml")
        assertNull(describe("<service".repeat(200_000)))
        server.removeContext("/desc.xml")
        assertNull(describe("<service>" + "<serviceType>".repeat(140_000) + "</service>"))
    }

    /** A peer that sends one more header byte before every read timeout, for ever. */
    private fun withTrickler(block: (String) -> Unit) {
        ServerSocket(0).use { listener ->
            thread(isDaemon = true) {
                try {
                    while (true) {
                        val peer = listener.accept()
                        thread(isDaemon = true) {
                            try {
                                peer.getOutputStream().write("HTTP/1.1 200 OK\r\nX: ".toByteArray())
                                while (true) {
                                    peer.getOutputStream().write('x'.code)
                                    Thread.sleep(20)
                                }
                            } catch (_: Exception) {
                            }
                        }
                    }
                } catch (_: Exception) {
                }
            }
            block("http://127.0.0.1:${listener.localPort}/x")
        }
    }

    @Test(timeout = 20_000) fun aHeaderTrickleEndsAtTheDeadline() = withTrickler { slow ->
        val browser = DlnaBrowser(descriptionDeadlineMs = 300, pageDeadlineMs = 300)
        assertNull(runBlocking { browser.resolveContentDirectoryControlUrl(slow) })
        try {
            runBlocking { browser.browse(slow, "0") }
            fail("expected DlnaBrowseException")
        } catch (e: DlnaBrowser.DlnaBrowseException) {
            assertEquals("Response took too long", e.message)
        }
    }

    @Test(timeout = 20_000) fun cancellingEndsABlockedReadAndIsNotAnError() = withTrickler { slow ->
        for (call in listOf<suspend DlnaBrowser.() -> Unit>(
            { browse(slow, "0") }, { resolveContentDirectoryControlUrl(slow) }
        )) {
            try {
                runBlocking { withTimeout(300) { DlnaBrowser(600_000, 600_000).call() } }
                fail("expected cancellation")
            } catch (_: CancellationException) {
            }
        }
    }
}
