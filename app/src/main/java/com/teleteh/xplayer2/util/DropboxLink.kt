package com.teleteh.xplayer2.util

import com.teleteh.xplayer2.data.network.NetLimits

/**
 * A shared file of Dropbox. The link opens a page; with `dl=1` it is the file itself, as Dropbox
 * documents it (help.dropbox.com/share/force-download). Folders are not handled.
 */
internal object DropboxLink {
    private val HOSTS = setOf("dropbox.com", "www.dropbox.com", "m.dropbox.com")
    private val FILE = Regex("^/(?:s|scl/fi)/[A-Za-z0-9_-]+/([^/]+)$")

    fun matches(link: String): Boolean = fileName(link) != null

    fun fileName(link: String): String? {
        val url = LinkHttp.webUrl(link)?.takeIf { it.host.lowercase() in HOSTS } ?: return null
        return FILE.matchEntire(url.path)?.let { LinkHttp.decode(it.groupValues[1]) }
    }

    /** The address of the file. */
    fun direct(link: String): String? = rewrite(link, added = "dl=1")

    /**
     * [link] as the history has it, the same for every copy of it: without what says how the page
     * opens (`dl`, `raw`) and the `st` that each copy has anew. Another link is returned as it is.
     */
    fun lasting(link: String): String = rewrite(link, added = null) ?: link

    // The rest of the query is the permission to read the file and stays.
    private fun rewrite(link: String, added: String?): String? {
        if (!matches(link)) return null
        val url = LinkHttp.webUrl(link) ?: return null
        val kept = url.query.orEmpty().split('&').filter { part ->
            part.isNotEmpty() && part.substringBefore('=').let { it != "dl" && it != "raw" && (added != null || it != "st") }
        }
        val query = (kept + listOfNotNull(added)).joinToString("&")
        return NetLimits.httpUrl("https://www.dropbox.com${url.path}" + if (query.isEmpty()) "" else "?$query")
    }

    fun stream(link: String): VideoStreamExtractor.ExtractedStream? =
        direct(link)?.let { VideoStreamExtractor.ExtractedStream(it, title = fileName(link)) }
}
