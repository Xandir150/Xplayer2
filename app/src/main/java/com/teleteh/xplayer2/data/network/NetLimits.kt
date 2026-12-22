package com.teleteh.xplayer2.data.network

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Guards for data that comes from a LAN peer nobody has authenticated (SSDP replies, UPnP device
 * descriptions, SOAP answers). A real device answers with a few KB; a hostile one can stream
 * forever, or point a URL at a scheme this app should never open from the network, such as
 * `file://` or `content://`.
 */
internal object NetLimits {
    /** Far above any real device description or one page of a Browse answer. */
    const val MAX_XML_BYTES = 2 * 1024 * 1024
    private const val DISCONNECT_RETRY_MS = 500L

    /** What may stand unescaped after the host; `#` is absent, see [httpUrl]. */
    private const val URL_PUNCTUATION = "-._~!$&'()*+,;=:@/?"
    private val HTTP_ORIGIN = Regex("^https?://[^/?#]+", RegexOption.IGNORE_CASE)

    /**
     * Reads the whole stream as UTF-8 text, or throws [IOException] once it passes [maxBytes] or
     * [expired] turns true. A per-read timeout never fires on a trickle, so a caller that must
     * finish in time passes [expired]. It is asked between reads, so a read that blocks still needs its
     * own timeout.
     */
    fun readTextLimited(
        input: InputStream,
        maxBytes: Int = MAX_XML_BYTES,
        expired: () -> Boolean = { false }
    ): String {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            if (expired()) throw IOException("Response took too long")
            if (out.size() + n > maxBytes) throw IOException("Response larger than $maxBytes bytes")
            out.write(buf, 0, n)
        }
        return out.toString(Charsets.UTF_8.name())
    }

    /**
     * Runs the blocking [block] on [conn] with [deadlineMs] for all of it. Call it on an IO thread.
     *
     * The read timeout restarts with every byte, so a peer that trickles its headers could hold the
     * caller for ever, with no way to look at the clock from inside the blocked call. A watchdog
     * closes the connection instead, at the deadline or when the caller is cancelled. It repeats until
     * the block is over, because a disconnect that comes before the socket exists does nothing.
     */
    suspend fun <T> withDeadline(
        conn: HttpURLConnection,
        deadlineMs: Long,
        block: (expired: () -> Boolean) -> T
    ): T = coroutineScope {
        val deadline = System.nanoTime() + deadlineMs * 1_000_000L
        val expired = { System.nanoTime() - deadline >= 0 }
        val done = AtomicBoolean(false)
        // Undispatched, so that it is already inside `try` if the scope is cancelled right away.
        val watchdog = launch(Dispatchers.IO, CoroutineStart.UNDISPATCHED) {
            try {
                delay(deadlineMs)
            } finally {
                withContext(NonCancellable) {
                    while (!done.get()) {
                        try { conn.disconnect() } catch (_: Exception) { }
                        delay(DISCONNECT_RETRY_MS)
                    }
                }
            }
        }
        try {
            block(expired)
        } catch (e: IOException) {
            // Otherwise the user would read "Socket closed", which is only how we stopped it.
            throw if (expired()) IOException("Response took too long", e) else e
        } finally {
            done.set(true)
            watchdog.cancel()
        }
    }

    /**
     * [url] in a form that can be opened, or null unless it is an absolute http or https URL with a
     * host. Many media servers put file names into URLs as they are, so what is illegal after the host
     * (spaces, brackets, a bare `%`) is escaped; a `#` there belongs to the name too. A valid URL
     * comes back unchanged.
     */
    fun httpUrl(url: String?): String? {
        val s = url?.trim().orEmpty()
        if (isValidHttp(s)) return s
        val origin = HTTP_ORIGIN.find(s)?.value ?: return null
        return (origin + escapeIllegal(s.substring(origin.length))).takeIf { isValidHttp(it) }
    }

    private fun isValidHttp(url: String): Boolean = try {
        val u = URI(url)
        (u.scheme.equals("http", true) || u.scheme.equals("https", true)) && !u.host.isNullOrEmpty()
    } catch (_: Exception) {
        false
    }

    private fun escapeIllegal(s: String): String {
        fun hex(i: Int) = i < s.length && Character.digit(s[i], 16) >= 0 && s[i].code < 128
        val out = StringBuilder(s.length + 16)
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            val c = s[i]
            val legal = c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c in URL_PUNCTUATION ||
                (c == '%' && hex(i + 1) && hex(i + 2))
            if (legal) {
                out.append(c)
            } else {
                String(Character.toChars(cp)).toByteArray().forEach { out.append("%%%02X".format(it.toInt() and 0xFF)) }
            }
            i += Character.charCount(cp)
        }
        return out.toString()
    }
}
