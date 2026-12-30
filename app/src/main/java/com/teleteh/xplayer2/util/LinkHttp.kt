package com.teleteh.xplayer2.util

import com.teleteh.xplayer2.data.network.NetLimits
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder

/** The requests of the link resolvers: bounded in size and time, and cancellable. */
internal object LinkHttp {
    private const val CONNECT_MS = 15_000
    private const val DEADLINE_MS = 20_000L

    /** [url] is the address that answered. [body] is empty unless it was asked for and the request succeeded. */
    class Answer(
        val url: String, val code: Int, val contentType: String, val disposition: String?, val body: String,
        val location: String?,
    )

    /** Throws [IOException] if there is no answer. */
    suspend fun get(url: String, headers: Map<String, String> = emptyMap(), withBody: Boolean = true): Answer {
        val first = ask(url, headers, withBody)
        val secure = secureAddress(url, first.code, first.location) ?: return first
        return ask(secure, headers, withBody)
    }

    /**
     * Where a server sends a plain request on to https. Other redirects are followed by
     * [HttpURLConnection] itself, this one is not.
     */
    fun secureAddress(url: String, code: Int, location: String?): String? = location?.takeIf {
        code in 301..308 && url.startsWith("http://", ignoreCase = true) && it.startsWith("https://", ignoreCase = true)
    }

    private suspend fun ask(url: String, headers: Map<String, String>, withBody: Boolean): Answer =
        withContext(Dispatchers.IO) {
            val conn = URL(url).openConnection() as HttpURLConnection
            try {
                conn.connectTimeout = CONNECT_MS
                conn.readTimeout = DEADLINE_MS.toInt()
                headers.forEach { (name, value) -> conn.setRequestProperty(name, value) }
                NetLimits.withDeadline(conn, DEADLINE_MS) { expired ->
                    val code = conn.responseCode
                    val body = if (withBody && code in 200..299) {
                        conn.inputStream.use { NetLimits.readTextLimited(it, expired = expired) }
                    } else ""
                    Answer(
                        url, code, conn.contentType.orEmpty(), conn.getHeaderField("Content-Disposition"), body,
                        conn.getHeaderField("Location"),
                    )
                }
            } catch (e: IOException) {
                // A cancelled request ends as a closed connection.
                ensureActive()
                throw e
            } finally {
                conn.disconnect()
            }
        }

    /** A part of a path as text. A plus is a plus there; what is wrongly encoded stays as it is. */
    fun decode(part: String): String = try {
        URLDecoder.decode(part.replace("+", "%2B"), "UTF-8")
    } catch (_: IllegalArgumentException) {
        part
    }

    /** [link] taken apart, if it is a web address. */
    fun webUrl(link: String): URL? = runCatching { URL(link.trim()) }.getOrNull()
        ?.takeIf { (it.protocol == "https" || it.protocol == "http") && it.host.isNotEmpty() }
}
