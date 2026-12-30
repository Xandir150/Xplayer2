package com.teleteh.xplayer2.data.mediaserver

import com.teleteh.xplayer2.data.network.NetLimits
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Small JSON requests to a media server, each within a time and a size limit. */
internal object ServerHttp {
    private const val CONNECT_MS = 5_000
    private const val READ_MS = 15_000
    private const val DEADLINE_MS = 30_000L
    private const val MAX_BYTES = 16 * 1024 * 1024

    /**
     * The text of the answer. A redirect is not followed: it could lead the token to another host.
     * Errors never carry the address, which may hold a token.
     */
    suspend fun text(
        url: String,
        headers: Map<String, String> = emptyMap(),
        method: String = "GET",
        body: JSONObject? = null,
        deadlineMs: Long = DEADLINE_MS,
    ): String = withContext(Dispatchers.IO) {
        val conn = URL(url).openConnection() as HttpURLConnection
        NetLimits.withDeadline(conn, deadlineMs) { expired ->
            conn.connectTimeout = CONNECT_MS
            conn.readTimeout = READ_MS
            conn.instanceFollowRedirects = false
            conn.requestMethod = method
            conn.setRequestProperty("Accept", "application/json")
            headers.forEach { (name, value) -> conn.setRequestProperty(name, value) }
            if (body != null || method == "POST") {
                val bytes = body?.toString()?.toByteArray() ?: ByteArray(0)
                conn.doOutput = true
                if (body != null) conn.setRequestProperty("Content-Type", "application/json")
                conn.setFixedLengthStreamingMode(bytes.size)
                conn.outputStream.use { it.write(bytes) }
            }
            try {
                val code = conn.responseCode
                if (code !in 200..299) throw MediaServerException(code)
                conn.inputStream.use { NetLimits.readTextLimited(it, MAX_BYTES, expired) }
            } finally {
                conn.disconnect()
            }
        }
    }

    suspend fun json(
        url: String,
        headers: Map<String, String> = emptyMap(),
        method: String = "GET",
        body: JSONObject? = null,
        deadlineMs: Long = DEADLINE_MS,
    ): JSONObject = JSONObject(text(url, headers, method, body, deadlineMs))
}

/** The objects of the array [name], or none. */
internal fun JSONObject.objects(name: String): List<JSONObject> {
    val array = optJSONArray(name) ?: return emptyList()
    return (0 until array.length()).mapNotNull { array.optJSONObject(it) }
}

/** The text under [name], or null when it is missing, empty or JSON null. */
internal fun JSONObject.text(name: String): String? =
    if (isNull(name)) null else optString(name).takeIf { it.isNotEmpty() }

/** [value] as a part of a URL; the characters of [keep] stay as they are. Pure, so tests can use it. */
internal fun encodePart(value: String, keep: String = ""): String {
    var out = java.net.URLEncoder.encode(value, "UTF-8").replace("+", "%20")
    for (c in keep) out = out.replace(java.net.URLEncoder.encode(c.toString(), "UTF-8"), c.toString())
    return out
}
