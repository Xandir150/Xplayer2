package com.teleteh.xplayer2.data.network

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URL
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Finds the SMB servers of the local network in every way they can be found: Bonjour, NetBIOS (old NAS
 * and Windows) and WS-Discovery (new Windows). For a server that announces itself in none of them, the
 * addresses around our own are tried one by one, once in a while.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SmbDiscovery {

    private val sweptAt = HashMap<String, Long>()

    /** Makes the next search try all addresses again, however recently that was done. */
    fun forgetSweeps() = synchronized(sweptAt) { sweptAt.clear() }

    /**
     * Reports each server through [onServer], and again when a better name for it turns up. Returns when
     * the search is over; cancelling it ends the search within [SLICE_MS] or so.
     */
    suspend fun discover(networks: List<Lan>, onServer: suspend (NetworkItem.SmbServer) -> Unit) = withContext(Dispatchers.IO) {
        val found = Found(onServer)
        // A network that is left and joined again starts from nothing.
        synchronized(sweptAt) { sweptAt.keys.retainAll(networks.map { it.key }.toSet()) }
        coroutineScope {
            for (lan in networks) {
                launch { mdns(lan, found) }
                launch { netBios(lan, found, ask = emptyList()) }
                launch { wsDiscovery(lan, found) }
            }
        }
        for (lan in networks) {
            val last = synchronized(sweptAt) { sweptAt[lan.key] }
            if (last != null && System.nanoTime() - last < SWEEP_EVERY_NS) continue
            if (!lan.isRouted()) continue
            val hosts = lan.neighbours()
            val answered = AtomicBoolean()
            coroutineScope {
                launch { netBios(lan, found, ask = hosts) }
                launch { sweep(lan, hosts, found, answered) }
            }
            // Only now: a search that was cancelled half-way has to be repeated, and so has one that got
            // no answer at all, which is how it looks without the permission for the local network.
            if (answered.get()) synchronized(sweptAt) { sweptAt[lan.key] = System.nanoTime() }
        }
    }

    private class Found(private val onServer: suspend (NetworkItem.SmbServer) -> Unit) {
        private val lock = Mutex()
        private val servers = HashMap<String, NetworkItem.SmbServer>()
        private val refused = HashSet<Pair<String, Int>>()

        /** Lists only what can be opened: unless [knocked], the port is tried first. */
        suspend fun add(lan: Lan, address: InetAddress, name: String?, port: Int = SMB_PORT, knocked: Boolean = false) {
            val host = address.hostAddress ?: return
            // Only local machines are ever contacted, whatever an answer says.
            if (!address.isSiteLocalAddress && !address.isLinkLocalAddress) return
            val known = lock.withLock {
                if (host !in servers) {
                    if (servers.size >= MAX_HOSTS) return
                    if (!knocked && (host to port in refused || refused.size >= MAX_HOSTS)) return
                }
                host in servers
            }
            if (!known && !knocked && !knock(address, port, CONNECT_MS)) {
                lock.withLock { refused.add(host to port) }
                return
            }
            val news = lock.withLock {
                val old = servers[host]
                val better = name?.take(MAX_NAME)?.takeIf { old == null || old.name == host }
                val server = NetworkItem.SmbServer(better ?: old?.name ?: host, host, old?.port ?: port, lan.key)
                if (server == old) return
                servers[host] = server
                server
            }
            onServer(news)
        }
    }

    private suspend fun mdns(lan: Lan, found: Found) = search(lan, { s, _ ->
        s.sendTo(Mdns.query(), InetAddress.getByName(Mdns.GROUP), Mdns.PORT)
    }) { packet, _ ->
        for (service in Mdns.parse(packet.data, packet.length)) {
            val host = service.address ?: packet.address
            launch(knocks) { found.add(lan, host, service.name.ifEmpty { null }, service.port) }
        }
    }

    private suspend fun netBios(lan: Lan, found: Found, ask: List<InetAddress>) {
        val asked = HashSet<InetAddress>()
        search(lan, { s, again ->
            if (ask.isEmpty()) lan.broadcast?.let { s.sendTo(NetBios.anyoneQuery(), it, NetBios.PORT) }
            else if (!again) for (host in ask) {
                s.sendTo(NetBios.statusQuery(), host, NetBios.PORT)
                delay(3)   // spread out: each new address costs the router an ARP query
            }
        }) { packet, s ->
            val answer = NetBios.parse(packet.data, packet.length) ?: return@search
            if (answer.isStatus) {
                // No file server name: the machine is there but shares nothing.
                val host = packet.address
                if (answer.name != null) launch(knocks) { found.add(lan, host, answer.name) }
            } else if (asked.size < MAX_HOSTS && asked.add(packet.address)) {
                s.sendTo(NetBios.statusQuery(), packet.address, NetBios.PORT)
            }
        }
    }

    private suspend fun wsDiscovery(lan: Lan, found: Found) {
        val asked = HashSet<InetAddress>()
        search(lan, { s, _ ->
            s.sendTo(WsDiscovery.probe(UUID.randomUUID().toString()), InetAddress.getByName(WsDiscovery.GROUP), WsDiscovery.PORT)
        }) { packet, _ ->
            val match = WsDiscovery.parseMatch(String(packet.data, 0, packet.length, Charsets.UTF_8)) ?: return@search
            if (asked.size < MAX_HOSTS && asked.add(packet.address)) {
                val host = packet.address
                launch(fetches) { found.add(lan, host, computerName(host, match)) }
            }
        }
    }

    private suspend fun computerName(host: InetAddress, match: WsDiscovery.Match): String? {
        val url = match.addresses.firstOrNull { url ->
            // Only from the machine that answered: the list could name any address.
            try {
                val u = URI(url)
                u.scheme.equals("http", true) && u.host == host.hostAddress
            } catch (_: Exception) {
                false
            }
        } ?: return null
        return try {
            val conn = URL(url).openConnection() as HttpURLConnection
            NetLimits.withDeadline(conn, DESCRIPTION_MS) { expired ->
                conn.requestMethod = "POST"
                conn.instanceFollowRedirects = false
                conn.connectTimeout = 2000
                conn.readTimeout = 2000
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/soap+xml")
                conn.outputStream.use { it.write(WsDiscovery.get(match.endpoint, UUID.randomUUID().toString())) }
                WsDiscovery.parseComputerName(conn.inputStream.use { NetLimits.readTextLimited(it, MAX_DESCRIPTION, expired) })
            }
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            null
        }
    }

    private suspend fun sweep(lan: Lan, hosts: List<InetAddress>, found: Found, answered: AtomicBoolean) = coroutineScope {
        for (host in hosts) launch(knocks) {
            if (knock(host, SMB_PORT, SWEEP_CONNECT_MS, answered) && !isPrinter(host)) found.add(lan, host, null, knocked = true)
        }
    }

    /**
     * Sends with [ask], once more half-way (UDP has no retry), and hands every answer to [onPacket],
     * which has to leave anything slow to a coroutine of its own: meanwhile no other answer is read.
     */
    private suspend fun search(
        lan: Lan,
        ask: suspend CoroutineScope.(DatagramSocket, again: Boolean) -> Unit,
        onPacket: CoroutineScope.(DatagramPacket, DatagramSocket) -> Unit
    ) = coroutineScope {
        val socket = try {
            lan.udpSocket()
        } catch (_: Exception) {
            return@coroutineScope
        }
        socket.use {
            socket.soTimeout = SLICE_MS
            val sender = launch { ask(socket, false); delay(RESEND_MS); ask(socket, true) }
            val end = System.nanoTime() + WINDOW_MS * 1_000_000
            val buffer = ByteArray(9000)
            while (isActive && System.nanoTime() < end) {
                val packet = DatagramPacket(buffer, buffer.size)
                try {
                    socket.receive(packet)
                } catch (_: SocketTimeoutException) {
                    continue
                } catch (_: java.io.IOException) {
                    delay(100)   // the network went away, or an answer of "unreachable"
                    continue
                }
                onPacket(packet, socket)
            }
            sender.cancel()
        }
    }

    private fun DatagramSocket.sendTo(data: ByteArray, to: InetAddress, port: Int) {
        try {
            send(DatagramPacket(data, data.size, to, port))
        } catch (_: Exception) {
            // Nobody will answer then.
        }
    }

    private companion object {
        const val SMB_PORT = 445

        /** Very old devices have SMB on the NetBIOS port only; the SMB library then goes there itself. */
        fun knock(host: InetAddress, port: Int, timeoutMs: Int, answered: AtomicBoolean? = null): Boolean =
            answers(host, port, timeoutMs, answered) ||
                (port == SMB_PORT && answers(host, 139, timeoutMs, answered))

        /** Network printers have SMB as well, with nothing to play on it. */
        fun isPrinter(host: InetAddress) =
            answers(host, 9100, SWEEP_CONNECT_MS) && answers(host, 631, SWEEP_CONNECT_MS)

        /** [answered] is set by a refusal too: somebody was there to refuse. */
        private fun answers(host: InetAddress, port: Int, timeoutMs: Int, answered: AtomicBoolean? = null) = try {
            Socket().use { it.connect(InetSocketAddress(host, port), timeoutMs) }
            answered?.set(true)
            true
        } catch (e: java.net.ConnectException) {
            if (e.message.orEmpty().contains("refused", ignoreCase = true)) answered?.set(true)
            false
        } catch (_: Exception) {
            false
        }

        const val WINDOW_MS = 4000L
        const val RESEND_MS = 1200L
        const val SLICE_MS = 300
        const val CONNECT_MS = 1500
        const val SWEEP_CONNECT_MS = 500
        const val SWEEP_EVERY_NS = 5 * 60 * 1_000_000_000L
        const val DESCRIPTION_MS = 4000L
        const val MAX_DESCRIPTION = 64 * 1024
        const val MAX_HOSTS = 64
        const val MAX_NAME = 64
        val knocks = Dispatchers.IO.limitedParallelism(48)
        val fetches = Dispatchers.IO.limitedParallelism(4)
    }
}
