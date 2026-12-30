package com.teleteh.xplayer2.data.mediaserver

import android.content.Context
import android.net.Uri
import com.teleteh.xplayer2.data.network.Lan
import com.teleteh.xplayer2.data.network.ServerUnreachableException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import java.io.IOException
import java.net.URI

/** The server is not signed in to, or no longer takes the sign-in. */
class SignedOutException : IOException("Not signed in")

/** The signed-in servers, ready to be asked. */
class MediaServers(context: Context) {
    private val app = context.applicationContext
    private val store = MediaServerStore(app)

    fun api(account: MediaServerAccount): MediaServerApi =
        if (account.kind == ServerKind.PLEX) PlexApi(account, store.client()) else EmbyApi(account, store.client())

    /**
     * The server [id], found again if it moved. The token goes out only after the address has said
     * that it is that server: in another network the same address is another machine.
     */
    suspend fun connect(id: String): MediaServerApi {
        val account = store.find(id) ?: throw SignedOutException()
        if (ask(account.kind, account.address)?.id == id) return api(account)
        val moved = lookFor(id)?.let { follow(account.address, it.address) }
            ?.takeIf { ask(account.kind, it)?.id == id }
            ?: throw ServerUnreachableException(false, null)
        // Signed out while the search went on.
        val still = store.find(id) ?: throw SignedOutException()
        return api(still.at(moved).also(store::save))
    }

    /** What it takes to play [link], and remembers it for the reports about it. */
    suspend fun resolve(link: Uri): MediaPlayback {
        val server = MediaLink.serverId(link) ?: throw IOException("Not a film of a media server")
        val item = MediaLink.itemId(link) ?: throw IOException("Not a film of a media server")
        val api = connect(server)
        val playback = try {
            api.playback(item)
        } catch (e: MediaServerException) {
            if (e.unauthorized) throw SignedOutException()
            throw e
        }
        PlaybackReports.opened(link.toString(), api, playback)
        return playback
    }

    private suspend fun ask(kind: ServerKind, address: String): FoundServer? =
        if (kind == ServerKind.PLEX) MediaServerDiscovery.askPlex(address) else MediaServerDiscovery.askEmby(address)

    private suspend fun lookFor(id: String): FoundServer? = coroutineScope {
        val found = CompletableDeferred<FoundServer?>()
        val search = launch {
            MediaServerDiscovery.discover(Lan.all(app)) { if (it.id == id) found.complete(it) }
            found.complete(null)
        }
        found.await().also { search.cancel() }
    }

    internal companion object {
        /**
         * Only a plain address at home follows the server, and only to a neighbour of it: a router
         * hands out another number of the same network. Whoever answers there can claim to be the
         * server, so the token goes no further than that.
         */
        fun movable(from: String, to: String): Boolean {
            val old = homeHost(from) ?: return false
            val new = homeHost(to) ?: return false
            return old.substringBeforeLast('.') == new.substringBeforeLast('.')
        }

        /** Where the server now seen at [found] is asked with what was saved for [from]; null: nowhere. */
        fun follow(from: String, found: String): String? {
            if (movable(from, found)) return found
            // Plex's name for a home address holds the address, and only the server has its certificate.
            val direct = PLEX_DIRECT.matchEntire(from) ?: return null
            val home = homeHost(found) ?: return null
            val port = URI(found).port
            return "https://${home.replace('.', '-')}.${direct.groupValues[1]}.plex.direct:$port"
        }

        private val PLEX_DIRECT = Regex("""https://\d+-\d+-\d+-\d+\.([0-9a-f]+)\.plex\.direct:\d+""")

        private fun homeHost(address: String): String? {
            val uri = runCatching { URI(address) }.getOrNull() ?: return null
            return uri.host?.takeIf { uri.scheme.equals("http", ignoreCase = true) && isPrivate(it) }
        }
    }
}
