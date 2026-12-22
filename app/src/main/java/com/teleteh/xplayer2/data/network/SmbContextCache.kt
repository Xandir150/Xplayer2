package com.teleteh.xplayer2.data.network

import jcifs.smb.NtStatus
import jcifs.smb.SmbAuthException
import jcifs.smb.SmbException
import jcifs.util.transport.TransportException
import java.io.EOFException
import java.io.InterruptedIOException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/** What a failed SMB call says about the connection it ran on. */
internal enum class SmbFailure {
    /** The server refused the login or the access. */
    LOGIN,

    /** The connection, or the server's side of it, is gone. */
    CONNECTION,

    /** Anything else, such as a missing file: the connection itself is fine. */
    OTHER
}

internal fun smbFailureOf(e: Throwable): SmbFailure {
    // jcifs wraps the real reason a few levels deep; the limit guards against a cause cycle.
    val chain = generateSequence(e) { it.cause }.take(10).toList()
    return when {
        // The player interrupts a load it no longer needs. jcifs reports that as a transport
        // error, but the connection is healthy and nobody waits for a second attempt.
        chain.any { it is InterruptedException || (it is InterruptedIOException && it !is SocketTimeoutException) } ->
            SmbFailure.OTHER
        chain.any { it is SmbAuthException } -> SmbFailure.LOGIN
        chain.any {
            it is TransportException || it is SocketException || it is SocketTimeoutException ||
                it is UnknownHostException || it is EOFException ||
                // The server dropped the share connection but kept the socket open.
                (it is SmbException && it.ntStatus == NtStatus.NT_STATUS_NETWORK_NAME_DELETED)
        } -> SmbFailure.CONNECTION
        else -> SmbFailure.OTHER
    }
}

/**
 * Keeps one jcifs context per server, because the context owns the connection pool: with a context
 * per call every seek had to connect and log in again.
 *
 * jcifs replaces a pooled connection it knows is dead, and repeats most requests that fail on one
 * it did not know about. It does not repeat the login and the share connect, so [use] covers those
 * with a single second attempt on a new context.
 *
 * A dropped context is not closed, since another thread may still be playing from it. jcifs closes
 * its connections by itself once they have been idle for 35 seconds.
 */
internal class SmbContextCache<C : Any>(
    private val failureOf: (Throwable) -> SmbFailure = ::smbFailureOf,
    private val create: (SmbCredentials) -> C
) {
    private class Entry<C>(val credentials: SmbCredentials, val context: C)

    private val entries = HashMap<String, Entry<C>>()

    /** Runs [block] on the context for [host]; it may run twice, so it must clean up when it throws. */
    fun <T> use(host: String, credentials: SmbCredentials, block: (C) -> T): T {
        val (entry, reused) = entryFor(host, credentials)
        try {
            return block(entry.context)
        } catch (e: Exception) {
            val failure = dropIfUnusable(host, entry, e)
            // On a context that was new already, a second attempt would only repeat the first.
            if (failure != SmbFailure.CONNECTION || !reused) throw e
        }
        val (fresh, _) = entryFor(host, credentials)
        try {
            return block(fresh.context)
        } catch (e: Exception) {
            dropIfUnusable(host, fresh, e)
            throw e
        }
    }

    private fun entryFor(host: String, credentials: SmbCredentials): Pair<Entry<C>, Boolean> = synchronized(entries) {
        val key = host.lowercase()
        val known = entries[key]
        if (known != null && known.credentials == credentials) return known to true
        val entry = Entry(credentials, create(credentials))
        entries[key] = entry
        entry to false
    }

    /** A refused login goes too, so a wrong password (or one changed on the server) is not kept. */
    private fun dropIfUnusable(host: String, entry: Entry<C>, e: Exception): SmbFailure {
        val failure = failureOf(e)
        if (failure != SmbFailure.OTHER) synchronized(entries) {
            // Another thread may have replaced it already, and its new context must stay.
            val key = host.lowercase()
            if (entries[key] === entry) entries.remove(key)
        }
        return failure
    }
}
