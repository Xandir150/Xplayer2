package com.teleteh.xplayer2.util

import com.teleteh.xplayer2.data.network.NetLimits
import org.json.JSONObject
import java.io.IOException

/**
 * A video of a PeerTube server, through its documented API (docs.joinpeertube.org, "REST API").
 * Every server has its own name, so a link is known by its shape: one that no PeerTube answers for
 * is played as it is. A private video is such a link too.
 */
internal object PeerTubeLink {
    // A video has a UUID, and a short form of it in 22 characters.
    private val VIDEO = Regex(
        "^/(?:w|videos/watch|videos/embed)/" +
            "([0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}|[1-9A-HJ-NP-Za-km-z]{22})/?$"
    )

    fun matches(link: String): Boolean = apiUrl(link) != null

    fun apiUrl(link: String): String? {
        val url = LinkHttp.webUrl(link) ?: return null
        val id = VIDEO.matchEntire(url.path)?.groupValues?.get(1) ?: return null
        return "${url.protocol}://${url.authority}/api/v1/videos/$id"
    }

    suspend fun resolve(link: String): VideoStreamExtractor.ExtractedStream? {
        val api = apiUrl(link) ?: return null
        val asItIs = VideoStreamExtractor.ExtractedStream(link)
        val answer = try {
            LinkHttp.get(api, mapOf("Accept" to "application/json"))
        } catch (_: IOException) {
            return asItIs
        }
        val video = runCatching { JSONObject(answer.body) }.getOrNull()?.takeIf { it.has("uuid") }
            ?: return asItIs
        return stream(answer.url.substringBefore("/api/"), video)
    }

    /** [server] is the scheme and host, [video] the answer about one video. */
    fun stream(server: String, video: JSONObject): VideoStreamExtractor.ExtractedStream? {
        val playlist = video.optJSONArray("streamingPlaylists")?.optJSONObject(0)
        val playlistUrl = NetLimits.httpUrl(playlist?.optString("playlistUrl"))
        val files = playlist?.optJSONArray("files")?.takeIf { it.length() > 0 } ?: video.optJSONArray("files")
        val all = (0 until (files?.length() ?: 0)).mapNotNull { files?.optJSONObject(it) }
        // Some servers keep picture and sound apart: the playlist joins them, a single file does not.
        // Without a playlist, a video that has no sound, or no picture, is its files all the same.
        val whole = all.filter { it.optBoolean("hasVideo", true) && it.optBoolean("hasAudio", true) }
        val fixed = whole.ifEmpty { if (playlistUrl == null) all else emptyList() }
            .mapNotNull { file ->
                val resolution = file.optJSONObject("resolution") ?: return@mapNotNull null
                val url = NetLimits.httpUrl(file.optString("fileUrl")) ?: return@mapNotNull null
                val size = resolution.optInt("id")
                // 0 is the sound alone: taken only when there is nothing with a picture.
                if (size <= 0 && whole.isNotEmpty()) null else size to VideoStreamExtractor.StreamVariant(
                    resolution.optString("label").ifBlank { "${size}p" }, url,
                )
            }
            .sortedByDescending { it.first }
            .map { it.second }
            .distinctBy { it.label }
        val variants = AutoQuality.withAuto(fixed, playlistUrl)
        val first = variants.firstOrNull() ?: return null
        return VideoStreamExtractor.ExtractedStream(
            first.url,
            title = video.optString("name").ifBlank { null },
            quality = first.label,
            variants = variants,
            posterUrl = video.optString("previewPath").takeIf { it.startsWith("/") }?.let { server + it },
        )
    }
}
