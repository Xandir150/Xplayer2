package com.teleteh.xplayer2.data.mediaserver

import com.teleteh.xplayer2.data.network.Lan
import com.teleteh.xplayer2.data.network.NetLimits
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.URI

/**
 * Finds media servers on the local networks by the calls their own apps make: Jellyfin and Emby
 * answer a broadcast on UDP 7359, Plex answers on UDP 32414. Anyone on the network can answer, so
 * what an answer says is asked again over HTTP, and no token ever goes out on its word alone.
 */
object MediaServerDiscovery {
    private const val EMBY_PORT = 7359
    private const val PLEX_PORT = 32414
    private const val WINDOW_MS = 3_000L
    private const val RECEIVE_MS = 500
    private const val MAX_ANSWERS = 32
    private const val PROBE_MS = 4_000L
    private val QUERIES = listOf("who is JellyfinServer?", "who is EmbyServer?")

    /** An answer to a search: where it says the server is, best guess first. */
    internal data class Answer(val plex: Boolean, val id: String, val name: String, val addresses: List<String>)

    /** Calls [onServer] for every server that answers and is what it says, once each. */
    suspend fun discover(lans: List<Lan>, onServer: suspend (FoundServer) -> Unit) = coroutineScope {
        val seen = HashSet<String>()
        val probes = Semaphore(4)
        for (lan in lans) launch(Dispatchers.IO) {
            val socket = try {
                lan.udpSocket()
            } catch (_: Exception) {
                return@launch
            }
            socket.use {
                search(it, lan) { answer ->
                    val new = synchronized(seen) { seen.size < MAX_ANSWERS && seen.add(answer.id) }
                    if (new) launch {
                        val server = probes.withPermit { confirm(answer) } ?: return@launch
                        withContext(Dispatchers.Main) { onServer(server.copy(network = lan.key)) }
                    }
                }
            }
        }
    }

    private suspend fun search(socket: DatagramSocket, lan: Lan, onAnswer: (Answer) -> Unit) {
        fun send(text: String, host: InetAddress?, port: Int) {
            if (host == null) return
            val bytes = text.toByteArray()
            try {
                socket.send(DatagramPacket(bytes, bytes.size, host, port))
            } catch (_: Exception) {
                // A network may refuse broadcasts or multicasts; the other way may still work.
            }
        }
        val everyone = InetAddress.getByName("255.255.255.255")
        fun ask() {
            for (query in QUERIES) {
                send(query, lan.broadcast, EMBY_PORT)
                send(query, everyone, EMBY_PORT)
            }
            send("M-SEARCH * HTTP/1.0\r\n\r\n", InetAddress.getByName("239.0.0.250"), PLEX_PORT)
            send("M-SEARCH * HTTP/1.0\r\n\r\n", lan.broadcast, PLEX_PORT)
        }
        socket.soTimeout = RECEIVE_MS
        ask()
        val start = System.nanoTime()
        var again = true
        val buffer = ByteArray(4096)
        while ((System.nanoTime() - start) / 1_000_000 < WINDOW_MS) {
            kotlin.coroutines.coroutineContext.ensureActive()
            // One lost datagram would otherwise hide a server.
            if (again && (System.nanoTime() - start) / 1_000_000 > WINDOW_MS / 3) {
                again = false
                ask()
            }
            val packet = DatagramPacket(buffer, buffer.size)
            try {
                socket.receive(packet)
            } catch (_: SocketTimeoutException) {
                continue
            } catch (_: Exception) {
                return
            }
            val from = packet.address?.hostAddress ?: continue
            val text = String(packet.data, packet.offset, packet.length, Charsets.UTF_8)
            parse(text, from, packet.port)?.let(onAnswer)
        }
    }

    internal fun parse(text: String, from: String, port: Int): Answer? {
        if (port == PLEX_PORT) return parsePlex(text, from)
        val json = try {
            JSONObject(text)
        } catch (_: Exception) {
            return null
        }
        val id = json.text("Id") ?: return null
        val stated = NetLimits.httpUrl(json.text("Address"))?.trimEnd('/') ?: return null
        val statedPort = runCatching { URI(stated).port }.getOrDefault(-1).takeIf { it > 0 } ?: 8096
        // A server in a container names an address of its own that nobody else can reach: where the
        // answer came from is tried first.
        val addresses = listOf("http://$from:$statedPort", stated).distinct()
        return Answer(plex = false, id = id, name = json.text("Name") ?: from, addresses = addresses)
    }

    private fun parsePlex(text: String, from: String): Answer? {
        val lines = text.lines()
        if (lines.firstOrNull()?.contains("200") != true) return null
        val headers = lines.drop(1).mapNotNull { line ->
            val at = line.indexOf(':')
            if (at <= 0) null else line.substring(0, at).trim().lowercase() to line.substring(at + 1).trim()
        }.toMap()
        if (headers["content-type"]?.contains("plex/media-server") != true) return null
        val id = headers["resource-identifier"] ?: return null
        val serverPort = headers["port"]?.toIntOrNull()?.takeIf { it in 1..65535 } ?: 32400
        return Answer(plex = true, id = id, name = headers["name"] ?: from, addresses = listOf("http://$from:$serverPort"))
    }

    private suspend fun confirm(answer: Answer): FoundServer? {
        for (address in answer.addresses) {
            val server = if (answer.plex) askPlex(address) else askEmby(address)
            if (server != null && server.id == answer.id) {
                return if (answer.plex) server.copy(name = answer.name) else server
            }
        }
        // A Plex server set to secure connections only says nothing here; its own answer stands.
        return if (answer.plex) FoundServer(ServerKind.PLEX, answer.id, answer.name, answer.addresses.first()) else null
    }

    /** The Jellyfin or Emby server at [address], or null. Asked without any sign-in. */
    suspend fun askEmby(address: String): FoundServer? = quietly {
        val info = ServerHttp.json("$address/System/Info/Public", deadlineMs = PROBE_MS)
        val id = info.text("Id") ?: return@quietly null
        val kind = if (info.text("ProductName")?.contains("Jellyfin", ignoreCase = true) == true) ServerKind.JELLYFIN
        else ServerKind.EMBY
        if (kind == ServerKind.EMBY && info.text("Version") == null) return@quietly null
        FoundServer(kind, id, info.text("ServerName") ?: kind.title, address)
    }

    /** The Plex server at [address], or null. Asked without any sign-in. */
    suspend fun askPlex(address: String): FoundServer? = quietly {
        val info = ServerHttp.json("$address/identity", deadlineMs = PROBE_MS).getJSONObject("MediaContainer")
        val id = info.text("machineIdentifier") ?: return@quietly null
        FoundServer(ServerKind.PLEX, id, info.text("friendlyName") ?: ServerKind.PLEX.title, address)
    }

    /**
     * A server whose address was typed into the link field, or null when there is none there: an
     * address with a path or a query is a film's, not a server's.
     */
    suspend fun askTyped(typed: String): FoundServer? {
        val addresses = typedAddresses(typed)
        for (address in addresses) {
            askEmby(address)?.let { return it }
            askPlex(address)?.let { return it }
        }
        return null
    }

    internal fun typedAddresses(typed: String): List<String> {
        val text = typed.trim()
        val hasScheme = "://" in text
        val uri = runCatching { URI(if (hasScheme) text else "http://$text") }.getOrNull() ?: return emptyList()
        val scheme = uri.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") return emptyList()
        val host = uri.host ?: return emptyList()
        if (uri.query != null || uri.userInfo != null) return emptyList()
        // "/web/index.html" is what a browser shows while one looks at a server; "/jellyfin" and
        // "/emby" are where a proxy commonly puts one. Any other path is a film's.
        val base = uri.rawPath.orEmpty().trimEnd('/').replace(WEB_PAGE, "")
        if (base.isNotEmpty() && base.substringAfterLast('/').lowercase() !in BASE_NAMES) return emptyList()
        if (uri.port > 0) return listOf("$scheme://$host:${uri.port}$base")
        if (hasScheme && scheme == "https") return listOf("https://$host$base")
        // A name on the internet is asked safely first: what follows the answer is the password.
        val public = !hasScheme && '.' in host && !isPrivate(host) &&
            listOf(".local", ".lan", ".home", ".internal").none { host.endsWith(it, ignoreCase = true) }
        val secure = if (public) listOf("https://$host$base") else emptyList()
        val plain = if (hasScheme || base.isNotEmpty()) listOf("http://$host$base") else emptyList()
        return secure + "http://$host:8096$base" + "http://$host:32400" + plain
    }

    private suspend fun quietly(ask: suspend () -> FoundServer?): FoundServer? = try {
        ask()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }
}

private val PRIVATE_V4 = Regex("""(10\.\d{1,3}|192\.168|172\.(1[6-9]|2\d|3[01])|169\.254)\.\d{1,3}\.\d{1,3}""")

/** Whether [host] is a number of a home network. */
internal fun isPrivate(host: String): Boolean = PRIVATE_V4.matches(host)

private val WEB_PAGE = Regex("""/web(/index\.html)?$""")
private val BASE_NAMES = setOf("jellyfin", "emby")
