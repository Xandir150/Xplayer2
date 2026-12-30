package com.teleteh.xplayer2.data.mediaserver

import org.json.JSONObject
import java.time.Instant

/** Jellyfin and Emby: Jellyfin began as a copy of Emby, and most of the API is still the same. */
class EmbyApi(
    override val account: MediaServerAccount,
    private val client: ClientIdentity,
) : MediaServerApi {

    private val jellyfin = account.kind == ServerKind.JELLYFIN
    private val user = encodePart(account.userId)
    private val headers = authHeaders(account.kind, client, account.token)

    private fun url(path: String, vararg query: Pair<String, String>): String {
        val out = StringBuilder(account.address).append(path)
        query.forEachIndexed { i, (name, value) ->
            out.append(if (i == 0) '?' else '&').append(name).append('=').append(encodePart(value, ","))
        }
        return out.toString()
    }

    private suspend fun get(path: String, vararg query: Pair<String, String>) =
        ServerHttp.json(url(path, *query), headers)

    override suspend fun continueWatching(): List<MediaEntry> {
        val query = arrayOf("Limit" to "20", "MediaTypes" to "Video", "Fields" to FIELDS)
        val answer = newerFirst(
            { get("/UserItems/Resume", "userId" to account.userId, *query) },
            { get("/Users/$user/Items/Resume", *query) },
        )
        return entries(answer)
    }

    override suspend fun nextUp(): List<MediaEntry> =
        entries(get("/Shows/NextUp", "UserId" to account.userId, "Limit" to "20", "Fields" to FIELDS))

    override suspend fun libraries(): List<MediaEntry> {
        val answer = newerFirst({ get("/UserViews", "userId" to account.userId) }, { get("/Users/$user/Views") })
        return entries(answer).filter { it.collection !in NOT_VIDEO }
    }

    override suspend fun children(parent: MediaEntry): List<MediaEntry> {
        val query = mutableListOf("ParentId" to parent.id, "Fields" to FIELDS, "ExcludeLocationTypes" to "Virtual")
        var sort = "IsFolder,SortName"
        when {
            // A library of films is one list, however its folders are laid out on the disk.
            parent.type == EntryType.LIBRARY && parent.collection == "movies" -> {
                query += "Recursive" to "true"
                query += "IncludeItemTypes" to "Movie"
                sort = "SortName"
            }
            parent.type == EntryType.LIBRARY && parent.collection == "tvshows" -> {
                query += "Recursive" to "true"
                query += "IncludeItemTypes" to "Series"
                sort = "SortName"
            }
            parent.type == EntryType.SERIES || parent.type == EntryType.SEASON -> {
                sort = "ParentIndexNumber,IndexNumber,SortName"
            }
        }
        query += "SortBy" to sort
        val path = if (jellyfin) "/Items" else "/Users/$user/Items"
        if (jellyfin) query += "userId" to account.userId
        val all = ArrayList<MediaEntry>()
        var start = 0
        while (start < MAX_ENTRIES) {
            val answer = get(path, *query.toTypedArray(), "StartIndex" to "$start", "Limit" to "$PAGE_SIZE")
            val page = answer.objects("Items")
            all += page.mapNotNull { entry(it) }
            start += page.size
            if (page.size < PAGE_SIZE) break
        }
        return all
    }

    private suspend fun item(itemId: String): JSONObject {
        val id = encodePart(itemId)
        return newerFirst({ get("/Items/$id", "userId" to account.userId) }, { get("/Users/$user/Items/$id") })
    }

    /** Jellyfin before 10.9 has only the older addresses, which are the ones Emby has. */
    private suspend fun newerFirst(newer: suspend () -> JSONObject, older: suspend () -> JSONObject): JSONObject {
        if (!jellyfin) return older()
        return try {
            newer()
        } catch (e: MediaServerException) {
            if (e.code !in NO_SUCH_ADDRESS) throw e
            older()
        }
    }

    override suspend fun playback(itemId: String): MediaPlayback {
        val item = item(itemId)
        val info = get("/Items/${encodePart(itemId)}/PlaybackInfo", "UserId" to account.userId)
        return parsePlayback(item, info)
    }

    internal fun parsePlayback(item: JSONObject, info: JSONObject): MediaPlayback {
        val itemId = item.getString("Id")
        // Several versions of one film: a 3D one, which this player is for; else the server's first.
        val sources = info.objects("MediaSources")
        val source = sources.firstOrNull { isShownLayout(it.text("Video3DFormat")) || is3dFile(it.text("Path")) }
            ?: sources.firstOrNull() ?: throw MediaServerException(404)
        val sourceId = source.text("Id") ?: itemId
        val name = item.text("Name").orEmpty()
        val title = if (item.text("Type") == "Episode") {
            episodeTitle(item.text("SeriesName"), item.number("ParentIndexNumber"), item.number("IndexNumber"), name)
        } else name
        val data = item.optJSONObject("UserData")
        val subtitles = source.objects("MediaStreams")
            .filter { it.text("Type") == "Subtitle" && it.optBoolean("IsExternal") }
            .mapNotNull { stream ->
                val extension = subtitleExtension(stream.text("Codec")) ?: return@mapNotNull null
                val index = stream.number("Index") ?: return@mapNotNull null
                val language = stream.text("Language").orEmpty()
                MediaSubtitle(
                    url = url(
                        "/Videos/${encodePart(itemId)}/${encodePart(sourceId)}/Subtitles/$index/Stream.$extension",
                        (if (jellyfin) "ApiKey" else "api_key") to account.token,
                    ),
                    name = "${language.ifEmpty { "sub$index" }}.$extension",
                    language = language,
                )
            }
        return MediaPlayback(
            url = url("/Videos/${encodePart(itemId)}/stream", "static" to "true", "mediaSourceId" to sourceId),
            headers = headers,
            title = playerTitle(title, source.text("Path"), source.text("Video3DFormat") ?: item.text("Video3DFormat")),
            posterUrl = poster(item),
            // A film seen to its end is to be seen again from its start.
            resumeMs = ticksToMs(data?.optLong("PlaybackPositionTicks") ?: 0),
            playedAtMs = data?.text("LastPlayedDate")?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() },
            played = data?.optBoolean("Played") == true,
            durationMs = ticksToMs(item.optLong("RunTimeTicks")),
            itemId = itemId,
            mediaSourceId = sourceId,
            playSessionId = info.text("PlaySessionId").orEmpty(),
            subtitles = subtitles,
        )
    }

    override suspend fun report(playback: MediaPlayback, state: PlayState, positionMs: Long) {
        val path = when (state) {
            PlayState.STARTED -> "/Sessions/Playing"
            PlayState.PLAYING, PlayState.PAUSED -> "/Sessions/Playing/Progress"
            PlayState.STOPPED -> "/Sessions/Playing/Stopped"
        }
        val body = JSONObject()
            .put("ItemId", playback.itemId)
            .put("MediaSourceId", playback.mediaSourceId)
            .put("PlaySessionId", playback.playSessionId)
            .put("PositionTicks", positionMs.coerceAtLeast(0) * TICKS_PER_MS)
            .put("IsPaused", state == PlayState.PAUSED)
            .put("CanSeek", true)
            .put("PlayMethod", "DirectPlay")
        ServerHttp.text(url(path), headers, "POST", body, REPORT_MS)
    }

    /** Makes the server forget the token: Jellyfin and Emby both take it here. */
    suspend fun logOut() {
        ServerHttp.text(url("/Sessions/Logout"), headers, "POST", deadlineMs = REPORT_MS)
    }

    private fun entries(answer: JSONObject) = answer.objects("Items").mapNotNull { entry(it) }

    internal fun entry(item: JSONObject): MediaEntry? {
        val id = item.text("Id") ?: return null
        val name = item.text("Name") ?: return null
        val folder = item.optBoolean("IsFolder")
        val type = when (item.text("Type")) {
            "Movie", "Trailer" -> EntryType.MOVIE
            "Episode" -> EntryType.EPISODE
            "Video", "MusicVideo" -> EntryType.VIDEO
            "Series" -> EntryType.SERIES
            "Season" -> EntryType.SEASON
            "CollectionFolder", "UserView" -> EntryType.LIBRARY
            "Audio", "Photo", "Book", "AudioBook", "MusicAlbum", "MusicArtist", "PhotoAlbum", "Playlist" -> return null
            else -> if (folder) EntryType.FOLDER else return null
        }
        val year = item.number("ProductionYear")?.takeIf { it > 0 }?.toString()
        val data = item.optJSONObject("UserData")
        return MediaEntry(
            id = id,
            type = type,
            title = name,
            subtitle = if (type == EntryType.EPISODE) {
                episodeTitle(item.text("SeriesName"), item.number("ParentIndexNumber"), item.number("IndexNumber"), "")
                    .ifEmpty { null }
            } else year,
            imageUrl = image(item, id),
            durationMs = ticksToMs(item.optLong("RunTimeTicks")),
            resumeMs = ticksToMs(data?.optLong("PlaybackPositionTicks") ?: 0),
            played = data?.optBoolean("Played") == true,
            collection = item.text("CollectionType"),
        )
    }

    /** The picture of the thing itself, else of the series it belongs to. */
    private fun image(item: JSONObject, id: String): String? {
        item.optJSONObject("ImageTags")?.text("Primary")?.let { return imageUrl(id, it) }
        return seriesPoster(item)
    }

    private fun seriesPoster(item: JSONObject): String? {
        val series = item.text("SeriesId") ?: return null
        val tag = item.text("SeriesPrimaryImageTag") ?: return null
        return imageUrl(series, tag)
    }

    /** For the history: an upright poster, which an episode has from its series. */
    private fun poster(item: JSONObject): String? =
        if (item.text("Type") == "Episode") seriesPoster(item) ?: image(item, item.getString("Id"))
        else image(item, item.getString("Id"))

    private fun imageUrl(id: String, tag: String) =
        url("/Items/${encodePart(id)}/Images/Primary", "maxWidth" to "480", "tag" to tag)

    companion object {
        private const val TICKS_PER_MS = 10_000L
        private const val REPORT_MS = 8_000L
        private const val FIELDS = "ProductionYear,PrimaryImageAspectRatio"
        val NO_SUCH_ADDRESS = setOf(400, 404, 405)
        private val NOT_VIDEO = setOf("music", "books", "photos", "livetv", "playlists")

        private fun ticksToMs(ticks: Long) = ticks.coerceAtLeast(0) / TICKS_PER_MS

        private fun JSONObject.number(name: String): Int? = if (isNull(name)) null else optInt(name)

        fun authHeaders(kind: ServerKind, client: ClientIdentity, token: String?): Map<String, String> {
            val who = "Client=\"${ClientIdentity.PRODUCT}\", Device=\"${ClientIdentity.header(client.device)}\", " +
                "DeviceId=\"${client.deviceId}\", Version=\"${ClientIdentity.header(client.version)}\""
            return if (kind == ServerKind.JELLYFIN) {
                mapOf("Authorization" to "MediaBrowser $who" + token?.let { ", Token=\"$it\"" }.orEmpty())
            } else {
                buildMap {
                    put("X-Emby-Authorization", "Emby $who")
                    token?.let { put("X-Emby-Token", it) }
                }
            }
        }

        /** Signs in with a name and a password, which is sent once and not kept. */
        suspend fun signIn(server: FoundServer, user: String, password: String, client: ClientIdentity): MediaServerAccount {
            val answer = ServerHttp.json(
                "${server.address}/Users/AuthenticateByName",
                authHeaders(server.kind, client, null),
                "POST",
                JSONObject().put("Username", user).put("Pw", password),
            )
            val account = answer.getJSONObject("User")
            return MediaServerAccount(
                kind = server.kind,
                id = server.id,
                name = server.name,
                address = server.address,
                userId = account.getString("Id"),
                userName = account.text("Name") ?: user,
                token = answer.getString("AccessToken"),
            )
        }
    }
}
