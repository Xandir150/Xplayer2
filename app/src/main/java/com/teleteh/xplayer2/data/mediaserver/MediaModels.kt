package com.teleteh.xplayer2.data.mediaserver

import java.io.IOException

/** The media servers the app speaks to. [title] is the product's own name, never translated. */
enum class ServerKind(val title: String) { JELLYFIN("Jellyfin"), EMBY("Emby"), PLEX("Plex") }

/** A server as it was found or typed, before anyone signed in to it. [address] has no final slash. */
data class FoundServer(
    val kind: ServerKind,
    val id: String,
    val name: String,
    val address: String,
    /** The [com.teleteh.xplayer2.data.network.Lan.key] it was found on; empty for a typed one. */
    val network: String = "",
)

/**
 * A server the user has signed in to. The password is not kept, only what the server gave for it.
 * Not a data class: its text must not show the token.
 */
class MediaServerAccount(
    val kind: ServerKind,
    val id: String,
    val name: String,
    val address: String,
    val userId: String,
    val userName: String,
    val token: String,
) {
    fun at(address: String, name: String = this.name) =
        MediaServerAccount(kind, id, name, address, userId, userName, token)

    override fun equals(other: Any?) = other is MediaServerAccount && kind == other.kind && id == other.id &&
        name == other.name && address == other.address && userId == other.userId && token == other.token

    override fun hashCode() = id.hashCode() * 31 + address.hashCode()

    override fun toString() = "MediaServerAccount(${kind.title}, $id)"
}

enum class EntryType {
    LIBRARY, FOLDER, SERIES, SEASON, MOVIE, EPISODE, VIDEO;

    val playable: Boolean get() = this == MOVIE || this == EPISODE || this == VIDEO
}

/** A library, a folder or a film on a server. */
data class MediaEntry(
    val id: String,
    val type: EntryType,
    val title: String,
    /** The year, or the series and number of an episode. */
    val subtitle: String? = null,
    val imageUrl: String? = null,
    val durationMs: Long = 0,
    val resumeMs: Long = 0,
    val played: Boolean = false,
    /** What a library holds, as the server calls it: it decides how its films are listed. */
    val collection: String? = null,
)

/** A subtitle file that lies beside the film on the server. [name] ends with its format. */
data class MediaSubtitle(val url: String, val name: String, val language: String)

/** What it takes to play a film of a server, and to tell the server about it afterwards. */
data class MediaPlayback(
    val url: String,
    /** They carry the token: never logged. */
    val headers: Map<String, String>,
    val title: String,
    val posterUrl: String?,
    val resumeMs: Long,
    /** When the server last saw the film played, or null if it does not say. */
    val playedAtMs: Long?,
    val durationMs: Long,
    val itemId: String,
    val mediaSourceId: String,
    val playSessionId: String,
    val subtitles: List<MediaSubtitle> = emptyList(),
    /** The server holds the film as seen to its end. */
    val played: Boolean = false,
) {
    override fun toString() = "MediaPlayback($itemId)"
}

enum class PlayState { STARTED, PLAYING, PAUSED, STOPPED }

/** The server answered and said no. [unauthorized]: the sign-in is no longer good. */
class MediaServerException(val code: Int) : IOException("The server answered $code") {
    val unauthorized: Boolean get() = code == 401
}

/** One signed-in server. Every call reads the network. */
interface MediaServerApi {
    val account: MediaServerAccount

    /** Films begun and not finished, latest first. */
    suspend fun continueWatching(): List<MediaEntry>

    /** The next episodes of the series that are being watched. */
    suspend fun nextUp(): List<MediaEntry>

    suspend fun libraries(): List<MediaEntry>

    suspend fun children(parent: MediaEntry): List<MediaEntry>

    suspend fun playback(itemId: String): MediaPlayback

    suspend fun report(playback: MediaPlayback, state: PlayState, positionMs: Long)
}

/** Far more than a home library holds; a server cannot make the list grow without end. */
internal const val MAX_ENTRIES = 20_000
internal const val PAGE_SIZE = 500
