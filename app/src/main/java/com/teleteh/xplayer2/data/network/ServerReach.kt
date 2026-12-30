package com.teleteh.xplayer2.data.network

import android.net.Uri
import java.io.IOException
import java.io.InterruptedIOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.channels.SelectionKey
import java.nio.channels.Selector
import java.nio.channels.SocketChannel
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * Nobody answers at the address of a server. [slow] tells that finding this out took a while, so
 * that it is not worth another try.
 */
class ServerUnreachableException(val slow: Boolean, cause: Throwable?) :
    IOException("The server does not answer", cause)

/**
 * Asks whether a server is there at all, before a film is read from it. In a network without it the
 * attempts to connect are not refused, they get no answer, and each of the player's attempts then
 * waits for many seconds.
 */
internal object ServerReach {
    const val TIMEOUT_MS = 5_000L

    /** What is left for the connection when finding the address took nearly all the time. */
    private const val MIN_CONNECT_MS = 1_500L
    private const val SLOW_MS = 2_000L

    /** Asks the server of [uri], an address of a network drive or of a media server. */
    fun check(uri: Uri) {
        val smb = uri.scheme.equals("smb", ignoreCase = true)
        check(uri.host.orEmpty().trim('[', ']'), ports(uri.scheme, uri.port)) { host ->
            if (smb) SmbClient.addressesOf(host) else InetAddress.getAllByName(host).toList()
        }
    }

    /**
     * Finds [host] with [lookup] and asks it, both within about [timeoutMs]. The lookup has a
     * thread of its own, since it has no time limit and cannot be interrupted.
     */
    fun check(host: String, ports: List<Int>, timeoutMs: Long = TIMEOUT_MS, lookup: (String) -> List<InetAddress>) {
        val start = System.nanoTime()
        fun elapsedMs() = (System.nanoTime() - start) / 1_000_000
        val search = FutureTask { lookup(host) }
        Thread(search, "server-lookup").apply { isDaemon = true }.start()
        val addresses = try {
            search.get(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (e: TimeoutException) {
            throw ServerUnreachableException(true, e)
        } catch (e: ExecutionException) {
            throw ServerUnreachableException(isSlow(elapsedMs()), e.cause)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            throw InterruptedIOException()
        }
        try {
            check(addresses, ports, (timeoutMs - elapsedMs()).coerceAtLeast(MIN_CONNECT_MS))
        } catch (e: ServerUnreachableException) {
            throw ServerUnreachableException(isSlow(elapsedMs()), e.cause)
        }
    }

    /**
     * Returns when one of [ports] takes a connection at one of [addresses], all asked at once.
     * Throws [ServerUnreachableException] when all have refused or [timeoutMs] is over.
     */
    fun check(addresses: List<InetAddress>, ports: List<Int>, timeoutMs: Long) {
        val start = System.nanoTime()
        fun elapsedMs() = (System.nanoTime() - start) / 1_000_000
        val channels = ArrayList<SocketChannel>()
        var reason: IOException? = null
        try {
            Selector.open().use { selector ->
                var waiting = 0
                for (address in addresses) for (port in ports) {
                    try {
                        val channel = SocketChannel.open().also { channels += it }
                        channel.configureBlocking(false)
                        if (channel.connect(InetSocketAddress(address, port))) return
                        channel.register(selector, SelectionKey.OP_CONNECT)
                        waiting++
                    } catch (e: IOException) {
                        reason = e
                    }
                }
                while (waiting > 0) {
                    val left = timeoutMs - elapsedMs()
                    if (left <= 0) break
                    selector.select(left)
                    // The player no longer needs the film: this says nothing about the server.
                    if (Thread.currentThread().isInterrupted) throw InterruptedIOException()
                    val ready = selector.selectedKeys().iterator()
                    while (ready.hasNext()) {
                        val key = ready.next()
                        ready.remove()
                        try {
                            if ((key.channel() as SocketChannel).finishConnect()) return
                        } catch (e: IOException) {
                            reason = e
                            key.cancel()
                            waiting--
                        }
                    }
                }
            }
        } finally {
            channels.forEach { runCatching { it.close() } }
        }
        throw ServerUnreachableException(isSlow(elapsedMs()), reason)
    }

    private fun isSlow(elapsedMs: Long) = elapsedMs >= SLOW_MS

    /** Where a film at [scheme] is served. An old network drive has only the second port of SMB. */
    fun ports(scheme: String?, port: Int): List<Int> = when {
        port > 65535 -> emptyList()
        port > 0 -> listOf(port)
        scheme.equals("smb", ignoreCase = true) -> listOf(445, 139)
        scheme.equals("https", ignoreCase = true) -> listOf(443)
        scheme.equals("ftp", ignoreCase = true) -> listOf(FtpAddress.PORT)
        else -> listOf(80)
    }
}
