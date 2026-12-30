package com.teleteh.xplayer2.data.mediaserver

import org.json.JSONObject

/** A Plex Media Server, by its HTTP API. */
class PlexApi(
    override val account: MediaServerAccount,
    private val client: ClientIdentity,
) : MediaServerApi {

    private val headers = PlexAccount.headers(client, account.token)

    private suspend fun get(path: String): JSONObject =
        ServerHttp.json(account.address + path, headers).getJSONObject("MediaContainer")

    /** Both rows of the first screen come from one list of the server. */
    private suspend fun onDeck(): List<JSONObject> = get("/library/onDeck").objects("Metadata")

    override suspend fun continueWatching(): List<MediaEntry> =
        onDeck().filter { it.optLong("viewOffset") > 0 }.mapNotNull { entry(it) }

    override suspend fun nextUp(): List<MediaEntry> =
        onDeck().filter { it.optLong("viewOffset") <= 0 }.mapNotNull { entry(it) }

    override suspend fun libraries(): List<MediaEntry> =
        get("/library/sections").objects("Directory").mapNotNull { section ->
            val id = section.text("key") ?: return@mapNotNull null
            val type = section.text("type")
            if (type != "movie" && type != "show") return@mapNotNull null
            MediaEntry(id, EntryType.LIBRARY, section.text("title") ?: return@mapNotNull null, collection = type)
        }

    override suspend fun children(parent: MediaEntry): List<MediaEntry> {
        val path = if (parent.type == EntryType.LIBRARY) "/library/sections/${encodePart(parent.id)}/all"
        else "/library/metadata/${encodePart(parent.id)}/children"
        val all = ArrayList<MediaEntry>()
        var start = 0
        while (start < MAX_ENTRIES) {
            val page = get("$path?X-Plex-Container-Start=$start&X-Plex-Container-Size=$PAGE_SIZE").objects("Metadata")
            all += page.mapNotNull { entry(it) }
            start += page.size
            if (page.size < PAGE_SIZE) break
        }
        return all
    }

    internal fun entry(item: JSONObject): MediaEntry? {
        val id = item.text("ratingKey") ?: return null
        val title = item.text("title") ?: return null
        val type = when (item.text("type")) {
            "movie" -> EntryType.MOVIE
            "episode" -> EntryType.EPISODE
            "clip" -> EntryType.VIDEO
            "show" -> EntryType.SERIES
            "season" -> EntryType.SEASON
            else -> return null
        }
        // An episode's own picture is a frame of it; in a row of films it wants its series' poster.
        val picture = if (type == EntryType.EPISODE) item.text("thumb") ?: item.text("grandparentThumb")
        else item.text("thumb")
        return MediaEntry(
            id = id,
            type = type,
            title = title,
            subtitle = if (type == EntryType.EPISODE) {
                episodeTitle(item.text("grandparentTitle"), item.number("parentIndex"), item.number("index"), "")
                    .ifEmpty { null }
            } else item.number("year")?.takeIf { it > 0 }?.toString(),
            imageUrl = picture?.let { image(it) },
            durationMs = item.optLong("duration").coerceAtLeast(0),
            resumeMs = item.optLong("viewOffset").coerceAtLeast(0),
            played = if (type == EntryType.SERIES || type == EntryType.SEASON) {
                item.optInt("leafCount") > 0 && item.optInt("viewedLeafCount") >= item.optInt("leafCount")
            } else item.optInt("viewCount") > 0,
        )
    }

    private fun image(path: String): String =
        "${account.address}/photo/:/transcode?url=${encodePart(path)}&width=480&height=720&minSize=1&upscale=0" +
            "&X-Plex-Token=${encodePart(account.token)}"

    override suspend fun playback(itemId: String): MediaPlayback {
        val item = get("/library/metadata/${encodePart(itemId)}").objects("Metadata").firstOrNull()
            ?: throw MediaServerException(404)
        return parsePlayback(item)
    }

    internal fun parsePlayback(item: JSONObject): MediaPlayback {
        val id = item.getString("ratingKey")
        // Several versions of one film: a 3D one, which this player is for; else the server's first.
        val versions = item.objects("Media")
        val media = versions.firstOrNull { version -> version.objects("Part").any { is3dFile(it.text("file")) } }
            ?: versions.firstOrNull() ?: throw MediaServerException(404)
        val part = media.objects("Part").firstOrNull() ?: throw MediaServerException(404)
        val key = part.text("key") ?: throw MediaServerException(404)
        val name = item.text("title").orEmpty()
        val title = if (item.text("type") == "episode") {
            episodeTitle(item.text("grandparentTitle"), item.number("parentIndex"), item.number("index"), name)
        } else name
        val subtitles = part.objects("Stream")
            // Those with an address of their own lie beside the film; the others are inside it.
            .filter { it.optInt("streamType") == SUBTITLE_STREAM && it.text("key") != null }
            .mapNotNull { stream ->
                val extension = subtitleExtension(stream.text("codec") ?: stream.text("format")) ?: return@mapNotNull null
                val language = stream.text("languageTag") ?: stream.text("languageCode").orEmpty()
                MediaSubtitle(
                    url = "${account.address}${stream.getString("key")}?X-Plex-Token=${encodePart(account.token)}",
                    name = "${language.ifEmpty { "sub" + stream.optString("id") }}.$extension",
                    language = language,
                )
            }
        val poster = if (item.text("type") == "episode") item.text("grandparentThumb") ?: item.text("thumb")
        else item.text("thumb")
        return MediaPlayback(
            url = account.address + key,
            headers = headers - "Accept",
            title = playerTitle(title, part.text("file"), null),
            posterUrl = poster?.let { image(it) },
            resumeMs = item.optLong("viewOffset").coerceAtLeast(0),
            playedAtMs = item.optLong("lastViewedAt").takeIf { it > 0 }?.let { it * 1000 },
            played = item.optInt("viewCount") > 0,
            durationMs = item.optLong("duration").coerceAtLeast(0),
            itemId = id,
            mediaSourceId = part.text("id").orEmpty(),
            playSessionId = "",
            subtitles = subtitles,
        )
    }

    override suspend fun report(playback: MediaPlayback, state: PlayState, positionMs: Long) {
        val word = when (state) {
            PlayState.STARTED, PlayState.PLAYING -> "playing"
            PlayState.PAUSED -> "paused"
            PlayState.STOPPED -> "stopped"
        }
        val id = encodePart(playback.itemId)
        ServerHttp.text(
            "${account.address}/:/timeline?ratingKey=$id&key=%2Flibrary%2Fmetadata%2F$id&state=$word" +
                "&time=${positionMs.coerceAtLeast(0)}&duration=${playback.durationMs}" +
                "&identifier=com.plexapp.plugins.library",
            headers,
            deadlineMs = REPORT_MS,
        )
    }

    private companion object {
        const val SUBTITLE_STREAM = 3
        const val REPORT_MS = 8_000L

        fun JSONObject.number(name: String): Int? = if (isNull(name)) null else optInt(name)
    }
}
