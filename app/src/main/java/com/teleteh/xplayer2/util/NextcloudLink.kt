package com.teleteh.xplayer2.util

import java.io.IOException

/**
 * A shared file of a Nextcloud or ownCloud server: `…/s/<token>` is its page, `…/s/<token>/download`
 * the file. The server can have any name, so a link of this shape is only asked about, and one that
 * does not answer with a film is played as it is. Folders are not handled.
 */
internal object NextcloudLink {
    private val SHARE = Regex("^(?:/[^/]+){0,4}/s/[A-Za-z0-9]{10,64}/?$")
    private val MEDIA_TYPES = setOf(
        "application/octet-stream", "application/x-matroska", "application/mp4", "application/ogg",
        "application/vnd.apple.mpegurl", "application/x-mpegurl",
    )

    fun matches(link: String): Boolean = downloadUrl(link) != null

    fun downloadUrl(link: String): String? {
        val url = LinkHttp.webUrl(link) ?: return null
        if (!SHARE.matches(url.path)) return null
        return "${url.protocol}://${url.authority}${url.path.trimEnd('/')}/download"
    }

    suspend fun resolve(link: String): VideoStreamExtractor.ExtractedStream? {
        val download = downloadUrl(link) ?: return null
        val asItIs = VideoStreamExtractor.ExtractedStream(link)
        // One byte is asked for, and only the headers are read.
        val answer = try {
            LinkHttp.get(download, mapOf("Range" to "bytes=0-0"), withBody = false)
        } catch (_: IOException) {
            return asItIs
        }
        val name = fileName(answer.disposition)
        return if (answer.code in 200..299 && isMedia(answer.contentType, name)) {
            VideoStreamExtractor.ExtractedStream(answer.url, title = name)
        } else {
            asItIs
        }
    }

    private fun isMedia(contentType: String, name: String?): Boolean {
        val type = contentType.substringBefore(';').trim().lowercase()
        return type.startsWith("video/") || type.startsWith("audio/") || type in MEDIA_TYPES ||
            name != null && MailCloudApi.looksVideo(name)
    }

    fun fileName(disposition: String?): String? {
        if (disposition == null) return null
        Regex("filename\\*\\s*=\\s*UTF-8''([^;]+)", RegexOption.IGNORE_CASE).find(disposition)
            ?.let { return LinkHttp.decode(it.groupValues[1].trim()) }
        return Regex("filename\\s*=\\s*\"([^\"]+)\"", RegexOption.IGNORE_CASE).find(disposition)?.groupValues?.get(1)
    }
}
