package com.teleteh.xplayer2.data

import java.net.URLDecoder

/**
 * What is known about the film that has just opened at [uri]. [offeredTitle] is the name its server
 * gave it now, null when it was opened from the history and nobody named it anew.
 */
internal data class OpenedFilm(val uri: String, val offeredTitle: String?, val durationMs: Long)

/**
 * What follows for the history: [saved] belongs to the opened film, null when nothing does. The
 * pictures go the same way as their entries, from the first key to the second, in this order.
 */
internal data class SettledFilm(
    val entries: List<RecentEntry>,
    val saved: RecentEntry?,
    val pictureMoves: List<Pair<String, String>>,
    /** The address had another film before. */
    val replaced: Boolean,
)

/**
 * A DLNA server numbers its films anew when it reads its library again, so an address may stand for
 * another film than the last time. The history is kept by address: this finds out whether an entry
 * is still about the film that plays there, and finds the entry of a film that has moved.
 */
internal object SavedFilms {
    /** Marks an entry whose address went to another film. It waits, unseen, for its own film. */
    private const val MOVED = "moved:"
    /** The same film can differ by this much between two versions of the app. */
    private const val SAME_LENGTH_MS = 2_000L
    private val FILM_FILE = Regex("\\.(mkv|mp4|m4v|mov|avi|webm|ts|m2ts|mts|mpg|mpeg|wmv|flv|3gp|ogv|vob)$", RegexOption.IGNORE_CASE)
    /** A service like the others, but earlier versions kept it as a network film. */
    private val YOUTUBE = Regex("^https?://([^/]+\\.)?(youtube\\.com|youtu\\.be)/", RegexOption.IGNORE_CASE)

    fun isMoved(entry: RecentEntry) = entry.uri.startsWith(MOVED)

    /** Null when the history is right as it is. */
    fun settle(entries: List<RecentEntry>, film: OpenedFilm): SettledFilm? {
        if (film.durationMs <= 0 || !isWeb(film.uri)) return null
        val own = entries.firstOrNull { it.uri == film.uri }
        if (own != null && !isAnother(own, film)) return null
        val found = entries.filter { it !== own && isFilm(it, film) }.maxByOrNull { it.lastPlayedAt }
        if (own == null && found == null) return null

        val parked = own?.let { it.copy(uri = "$MOVED${it.lastPlayedAt}:${it.uri}") }
        val saved = found?.copy(uri = film.uri)
        return SettledFilm(
            entries = entries.mapNotNull {
                when {
                    it === own -> parked
                    it === found -> saved
                    else -> it
                }
            },
            saved = saved,
            pictureMoves = listOfNotNull(
                parked?.let { own.uri to it.uri },
                found?.let { it.uri to film.uri },
            ),
            replaced = own != null,
        )
    }

    /** Only when it is clear: an entry without a length, or under the same name, stays. */
    private fun isAnother(saved: RecentEntry, film: OpenedFilm): Boolean {
        // An address with the film's name in it goes to no other film. The file may only have grown.
        val file = film.uri.substringBefore('?').substringAfterLast('/')
        if (FILM_FILE.containsMatchIn(file) && !needsTagTitle("http", runCatching { URLDecoder.decode(file, "UTF-8") }.getOrDefault(file))) return false
        if (saved.durationMs <= 0 || saved.durationMs == film.durationMs) return false
        val offered = film.offeredTitle?.takeIf { it.isNotBlank() }
        if (offered == saved.title) return false
        return offered != null || kotlin.math.abs(saved.durationMs - film.durationMs) > SAME_LENGTH_MS
    }

    // PeerTube and Nextcloud are known by the shape of a link only, which a plain file can have too.
    private val PLAIN_ADDRESSES = setOf(SourceType.NETWORK, SourceType.PEERTUBE, SourceType.NEXTCLOUD)

    private fun isFilm(saved: RecentEntry, film: OpenedFilm): Boolean {
        val address = saved.uri.removePrefix(MOVED).let { if (isMoved(saved)) it.substringAfter(':') else it }
        return isWeb(address) && !YOUTUBE.containsMatchIn(address) && saved.sourceType.let { it == null || it in PLAIN_ADDRESSES } &&
            saved.durationMs == film.durationMs && saved.title == film.offeredTitle &&
            !needsDisplayName(saved.title, address.substringAfterLast('/'))
    }

    private fun isWeb(uri: String) =
        uri.startsWith("http://", ignoreCase = true) || uri.startsWith("https://", ignoreCase = true)
}
