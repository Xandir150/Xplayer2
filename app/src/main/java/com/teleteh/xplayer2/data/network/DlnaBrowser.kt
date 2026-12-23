package com.teleteh.xplayer2.data.network

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.regex.Pattern

class DlnaBrowser(
    /** For one whole answer, however slowly it trickles in. */
    private val descriptionDeadlineMs: Long = 20_000L,
    private val pageDeadlineMs: Long = 30_000L
) {
    companion object {
        const val PAGE_SIZE = 200
        /** Hard stops, so a server that never ends its paging cannot loop or exhaust memory. */
        const val MAX_PAGES = 50
        const val MAX_ENTRIES = 10_000
    }

    suspend fun resolveContentDirectoryControlUrl(deviceDescriptionUrl: String): String? =
        withContext(Dispatchers.IO) {
            val location = NetLimits.httpUrl(deviceDescriptionUrl) ?: return@withContext null
            try {
                val xml = fetchText(location) ?: return@withContext null
                // Extract optional base URL (URLBase/baseURL)
                val base = tagText(xml, "URLBase", ignoreCase = true) ?: tagText(xml, "baseURL", ignoreCase = true)
                // Iterate all <service> blocks and find ContentDirectory
                for (service in elements(xml, "service", ignoreCase = true)) {
                    val type = tagText(service.text, "serviceType", ignoreCase = true)
                    val serviceId = tagText(service.text, "serviceId", ignoreCase = true)
                    val isContentDir =
                        (type?.contains("ContentDirectory", ignoreCase = true) == true) ||
                                (serviceId?.contains("ContentDirectory", ignoreCase = true) == true)
                    if (isContentDir) {
                        val controlRel = tagText(service.text, "controlURL", ignoreCase = true) ?: continue
                        return@withContext NetLimits.httpUrl(resolveControl(location, base, controlRel))
                    }
                }
                null
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        }

    /**
     * Lists the children of [objectId], following the server's paging until it has them all.
     *
     * A server returns at most the page we ask for, and `TotalMatches` says how many exist, so a
     * single request silently drops everything past the first page of a big folder. Failures are
     * thrown as [DlnaBrowseException] rather than turned into an empty list: an unreachable server,
     * a SOAP fault and a truly empty folder must not look the same to the person looking at the
     * screen. [BrowseResult.truncated] is set when the safety cap was hit.
     */
    @Throws(DlnaBrowseException::class)
    suspend fun browse(controlUrl: String, objectId: String): BrowseResult =
        withContext(Dispatchers.IO) {
            val control = NetLimits.httpUrl(controlUrl) ?: throw DlnaBrowseException("Bad control URL")
            val containers = mutableListOf<Container>()
            val items = mutableListOf<Item>()
            var start = 0
            var pages = 0
            var truncated = false
            while (true) {
                val page = browsePage(control, objectId, start, PAGE_SIZE)
                containers += page.result.containers
                items += page.result.items
                start += page.numberReturned
                pages++
                val done = page.numberReturned == 0 ||
                    (page.totalMatches in 1..start) ||
                    // Some servers report TotalMatches=0 ("unknown"): stop on a short page.
                    (page.totalMatches <= 0 && page.numberReturned < PAGE_SIZE)
                if (done) break
                if (pages >= MAX_PAGES || containers.size + items.size >= MAX_ENTRIES) {
                    truncated = true
                    break
                }
            }
            BrowseResult(containers, items, truncated)
        }

    private class Page(val result: BrowseResult, val numberReturned: Int, val totalMatches: Int)

    private suspend fun browsePage(controlUrl: String, objectId: String, start: Int, count: Int): Page {
        val soapAction = "\"urn:schemas-upnp-org:service:ContentDirectory:1#Browse\""
        val envelope = """
            <?xml version="1.0" encoding="utf-8"?>
            <s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
              <s:Body>
                <u:Browse xmlns:u="urn:schemas-upnp-org:service:ContentDirectory:1">
                  <ObjectID>${escapeXml(objectId)}</ObjectID>
                  <BrowseFlag>BrowseDirectChildren</BrowseFlag>
                  <Filter>*</Filter>
                  <StartingIndex>$start</StartingIndex>
                  <RequestedCount>$count</RequestedCount>
                  <SortCriteria></SortCriteria>
                </u:Browse>
              </s:Body>
            </s:Envelope>
        """.trimIndent()
        try {
            val conn = URL(controlUrl).openConnection() as HttpURLConnection
            return NetLimits.withDeadline(conn, pageDeadlineMs) { expired ->
                try {
                    conn.requestMethod = "POST"
                    conn.connectTimeout = 8000
                    conn.readTimeout = 15000
                    conn.doOutput = true
                    conn.setRequestProperty("Content-Type", "text/xml; charset=utf-8")
                    conn.setRequestProperty("SOAPAction", soapAction)
                    conn.outputStream.use { os ->
                        OutputStreamWriter(os, Charsets.UTF_8).use { it.write(envelope) }
                    }
                    val code = conn.responseCode
                    if (code !in 200..299) {
                        // A SOAP fault arrives as HTTP 500 with the reason in the body.
                        val body = conn.errorStream?.use {
                            runCatching { NetLimits.readTextLimited(it, expired = expired) }.getOrNull()
                        }
                        throw DlnaBrowseException(faultText(body) ?: "HTTP $code")
                    }
                    val body = conn.inputStream.use { NetLimits.readTextLimited(it, expired = expired) }
                    // Microsoft's server puts a data type attribute on every one of these tags.
                    val result = elements(body, "Result").firstOrNull()
                        ?: throw DlnaBrowseException(faultText(body) ?: "No result in server answer")
                    Page(
                        parseDidl(result.text),
                        tagText(body, "NumberReturned")?.toIntOrNull()?.coerceAtLeast(0) ?: 0,
                        tagText(body, "TotalMatches")?.toIntOrNull()?.coerceAtLeast(0) ?: 0
                    )
                } finally {
                    try { conn.disconnect() } catch (_: Exception) { }
                }
            }
        } catch (e: DlnaBrowseException) {
            throw e
        } catch (e: java.io.IOException) {
            // Cancelling closes the connection, which is not a failure of the server.
            currentCoroutineContext().ensureActive()
            throw DlnaBrowseException(e.message ?: e.javaClass.simpleName, e)
        }
    }

    /** The UPnP `errorDescription`/`errorCode` of a SOAP fault, or null if [body] has none. */
    private fun faultText(body: String?): String? {
        if (body == null) return null
        val desc = tagText(body, "errorDescription")
        val code = tagText(body, "errorCode")
        return when {
            !desc.isNullOrEmpty() && !code.isNullOrEmpty() -> "$desc ($code)"
            !desc.isNullOrEmpty() -> desc
            !code.isNullOrEmpty() -> "UPnP error $code"
            else -> null
        }
    }

    data class BrowseResult(
        val containers: List<Container>,
        val items: List<Item>,
        /** True when the folder was cut off at the safety cap, not because it ended. */
        val truncated: Boolean = false
    )

    class DlnaBrowseException(message: String, cause: Throwable? = null) : java.io.IOException(message, cause)

    data class Container(val id: String, val parentId: String?, val title: String)
    data class Item(
        val title: String,
        val resUrl: String,
        val mime: String?,
        val artUrl: String? = null,
        val size: Long? = null,
        val durationMs: Long? = null,
    )

    /** [escaped] is the content of `Result`: DIDL as escaped text. */
    private fun parseDidl(escaped: String): BrowseResult {
        val didl = escaped
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&amp;", "&")
        val containers = mutableListOf<Container>()
        val items = mutableListOf<Item>()
        // Containers
        for (container in elements(didl, "container")) {
            val id = extractAttr(container.attrs, "id")?.takeIf { it.isNotEmpty() }?.let { xmlUnescape(it) } ?: continue
            val parent = extractAttr(container.attrs, "parentID")?.let { xmlUnescape(it) } ?: continue
            containers.add(Container(id, parent, titleOf(container.text) ?: id))
        }
        // Items
        for (item in elements(didl, "item")) {
            val title = titleOf(item.text) ?: "Item"
            val resources = elements(item.text, "res").toList()
            val res = resources.firstOrNull() ?: continue
            // A media URL has no use for a fragment, so a `#` can only be part of the file name.
            val url = NetLimits.httpUrl(xmlUnescape(res.text).replace("#", "%23")) ?: continue
            val mime = mimeOf(res)
            // MiniDLNA may offer the picture only as one more resource of the film.
            val picture = tagText(item.text, "albumArtURI")
                ?: resources.drop(1).firstOrNull { mimeOf(it)?.startsWith("image/") == true }?.text
            val art = picture?.let { NetLimits.httpUrl(xmlUnescape(it.trim()).replace("#", "%23")) }
            val size = extractAttr(res.attrs, "size")?.toLongOrNull()?.takeIf { it > 0 }
            val duration = extractAttr(res.attrs, "duration")?.let(::durationMs)
            items.add(Item(title, url, mime, art, size, duration))
        }
        return BrowseResult(containers, items)
    }

    /** protocolInfo is like `http-get:*:video/mp4:*`. */
    private fun mimeOf(res: Element): String? =
        extractAttr(res.attrs, "protocolInfo")?.split(":")?.getOrNull(2)

    /** A DIDL duration, `H:MM:SS.F`; null when it says nothing. */
    private fun durationMs(value: String): Long? {
        val parts = value.trim().substringBefore('/').split(':')
        if (parts.size !in 2..3) return null
        var seconds = 0.0
        for (part in parts) {
            val n = part.toDoubleOrNull()?.takeIf { it >= 0 && it < 1e7 } ?: return null
            seconds = seconds * 60 + n
        }
        return (seconds * 1000).toLong().takeIf { it > 0 }
    }

    private fun titleOf(block: String): String? =
        (tagText(block, "dc:title") ?: tagText(block, "title"))?.let { xmlUnescape(it) }

    /**
     * The DIDL is XML inside the SOAP envelope's own XML text, so it is escaped twice. The first
     * pass (in [parseDidl]) restores the DIDL markup; what is left in a value, such as the
     * `&amp;` between URL parameters, is the DIDL's own escaping and has to be undone here.
     */
    private fun xmlUnescape(v: String): String {
        if (!v.contains('&')) return v
        val numeric = Regex("&#(x[0-9a-fA-F]+|[0-9]+);")
        return numeric.replace(v) {
            val n = it.groupValues[1]
            val cp = (if (n.startsWith("x")) n.drop(1).toIntOrNull(16) else n.toIntOrNull()) ?: return@replace it.value
            if (Character.isValidCodePoint(cp)) String(Character.toChars(cp)) else it.value
        }
            .replace("&lt;", "<").replace("&gt;", ">")
            .replace("&quot;", "\"").replace("&apos;", "'")
            .replace("&amp;", "&")
    }

    private class Element(val attrs: String, val text: String)

    /**
     * The [name] elements of [src] in order, with or without a namespace prefix. It only ever moves
     * forward and gives up at the first element that never closes: a lazy regex retries from every
     * opening tag, which on a hostile 2 MB answer takes minutes.
     */
    private fun elements(src: String, name: String, ignoreCase: Boolean = false): Sequence<Element> = sequence {
        var from = 0
        while (true) {
            val attrs = findTag(src, "<", name, from, ignoreCase)?.last ?: break
            val gt = src.indexOf('>', attrs)
            if (gt < 0) break
            if (src[gt - 1] == '/') {
                yield(Element(src.substring(attrs, maxOf(attrs, gt - 1)), ""))
                from = gt + 1
                continue
            }
            val close = findTag(src, "</", name, gt + 1, ignoreCase) ?: break
            yield(Element(src.substring(attrs, gt), src.substring(gt + 1, close.first)))
            from = close.last
        }
    }

    /** The next tag [name] that begins with [lead]: where it starts and where its name ends. */
    private fun findTag(src: String, lead: String, name: String, from: Int, ignoreCase: Boolean): IntRange? {
        fun nameEnd(at: Int): Int? {
            val end = at + name.length
            val matches = src.regionMatches(at, name, 0, name.length, ignoreCase) && end < src.length &&
                (src[end] == '>' || src[end] == '/' || src[end].isWhitespace())
            return if (matches) end else null
        }
        var lt = src.indexOf(lead, from)
        while (lt >= 0) {
            val at = lt + lead.length
            var colon = at
            while (colon < src.length && (src[colon].isLetterOrDigit() || src[colon] in "_-.")) colon++
            val end = nameEnd(at)
                ?: if (colon > at && colon < src.length && src[colon] == ':') nameEnd(colon + 1) else null
            if (end != null) return lt..end
            lt = src.indexOf(lead, at)
        }
        return null
    }

    /** The trimmed text of the first [tag] in [block], or null when it is missing or blank. */
    private fun tagText(block: String, tag: String, ignoreCase: Boolean = false): String? =
        elements(block, tag, ignoreCase).firstOrNull()?.text?.trim()?.takeIf { it.isNotEmpty() }

    private fun extractAttr(tagOpen: String, attr: String): String? {
        val p = Pattern.compile("(?<!\\S)$attr=\"([^\"]*)\"")
        val m = p.matcher(tagOpen)
        return if (m.find()) m.group(1) else null
    }

    private fun findBlock(src: String, open: String, close: String): String? {
        val i = src.indexOf(open)
        if (i < 0) return null
        val j = src.indexOf(close, i)
        if (j < 0) return null
        return src.substring(i, j + close.length)
    }

    private fun findAll(src: String, open: String, close: String): List<String> {
        val out = mutableListOf<String>()
        var idx = 0
        while (true) {
            val i = src.indexOf(open, idx)
            if (i < 0) break
            val j = src.indexOf(close, i)
            if (j < 0) break
            out.add(src.substring(i, j + close.length))
            idx = j + close.length
        }
        return out
    }

    private fun resolveRelative(base: String, rel: String): String {
        val baseUrl = URL(base)
        return URL(baseUrl, rel).toString()
    }

    private fun resolveControl(descUrl: String, baseUrlOpt: String?, control: String): String {
        return try {
            val ctrl = control.trim()
            // Absolute URL
            if (ctrl.startsWith("http://") || ctrl.startsWith("https://")) return ctrl
            // Use baseURL if provided by device
            if (!baseUrlOpt.isNullOrBlank()) {
                return URL(URL(baseUrlOpt), ctrl).toString()
            }
            // Fallback to device description URL as base
            URL(URL(descUrl), ctrl).toString()
        } catch (_: Exception) {
            control
        }
    }

    private suspend fun fetchText(urlStr: String): String? = try {
        val conn = URL(urlStr).openConnection() as HttpURLConnection
        NetLimits.withDeadline(conn, descriptionDeadlineMs) { expired ->
            try {
                conn.requestMethod = "GET"
                conn.connectTimeout = 8000
                conn.readTimeout = 10000
                conn.setRequestProperty("Accept", "application/xml, text/xml, */*;q=0.8")
                conn.setRequestProperty("User-Agent", "XPlayer2/1.0 (Android)")
                conn.inputStream.use { NetLimits.readTextLimited(it, expired = expired) }
            } finally {
                try { conn.disconnect() } catch (_: Exception) { }
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private fun escapeXml(s: String): String = s
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
}
