package com.teleteh.xplayer2.util

import com.teleteh.xplayer2.data.network.NetLimits
import org.json.JSONObject
import java.io.IOException

/**
 * A shared file of pCloud, through its public API (docs.pcloud.com, "Public links"): no account is
 * needed. pCloud keeps a file in one of two regions, and each has its own API address. The address
 * that plays expires, so the link is resolved every time. Folders are not handled.
 */
internal object PCloudLink {
    private const val US = "https://api.pcloud.com"
    private const val EUROPE = "https://eapi.pcloud.com"
    private val HOSTS = setOf("u.pcloud.link", "e.pcloud.link", "my.pcloud.com", "pcloud.com", "www.pcloud.com", "e.pcloud.com")
    private val FILE_HOST = Regex("[A-Za-z0-9-]+(\\.[A-Za-z0-9-]+)*\\.pcloud\\.com")
    private val CODE = Regex("(?:^|[&#?])code=([A-Za-z0-9]+)")

    fun matches(link: String): Boolean = code(link) != null

    fun code(link: String): String? {
        val url = LinkHttp.webUrl(link)?.takeIf { it.host.lowercase() in HOSTS } ?: return null
        // my.pcloud.com also writes it behind the '#': …/#page=publink&code=…
        val rest = url.query.orEmpty() + "#" + url.ref.orEmpty()
        if (!url.path.contains("publink") && !rest.contains("publink")) return null
        return CODE.find(rest)?.groupValues?.get(1)
    }

    /** The more likely region first. */
    fun apiHosts(link: String): List<String> =
        if (LinkHttp.webUrl(link)?.host?.lowercase()?.startsWith("e.") == true) listOf(EUROPE, US) else listOf(US, EUROPE)

    suspend fun resolve(link: String, apis: List<String> = apiHosts(link)): VideoStreamExtractor.ExtractedStream? {
        val code = code(link) ?: return null
        for (api in apis) {
            // The other region does not know the code, and the file may be there when this one is down.
            val info = ask("$api/showpublink?code=$code") ?: continue
            if (info.optInt("result", -1) != 0) continue
            val file = info.optJSONObject("metadata")?.takeUnless { it.optBoolean("isfolder") } ?: return null
            val download = ask("$api/getpublinkdownload?code=$code")?.takeIf { it.optInt("result", -1) == 0 }
                ?: return null
            val url = fileAddress(download) ?: return null
            return VideoStreamExtractor.ExtractedStream(url, title = file.optString("name").ifBlank { null })
        }
        return null
    }

    fun fileAddress(download: JSONObject): String? {
        val host = download.optJSONArray("hosts")?.optString(0).orEmpty()
        val path = download.optString("path")
        if (!FILE_HOST.matches(host) || !path.startsWith("/")) return null
        return NetLimits.httpUrl("https://$host$path")
    }

    private suspend fun ask(url: String): JSONObject? = try {
        LinkHttp.get(url).takeIf { it.code in 200..299 }?.let { runCatching { JSONObject(it.body) }.getOrNull() }
    } catch (_: IOException) {
        null
    }
}
