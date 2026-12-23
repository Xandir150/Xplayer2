package com.teleteh.xplayer2.util

import org.json.JSONArray

/** The `videos` of Yandex Disk's `get-video-streams`: one fixed quality each, and the master of all. */
object YaDiskStreams {
    /** The master first, as "Auto", then the fixed qualities from the highest. */
    fun parse(videos: JSONArray): List<YaDiskApi.VideoQuality> {
        var auto: YaDiskApi.VideoQuality? = null
        val fixed = ArrayList<YaDiskApi.VideoQuality>()
        for (i in 0 until videos.length()) {
            val video = videos.optJSONObject(i) ?: continue
            val dimension = video.optString("dimension")
            val url = video.optString("url")
            if (url.isBlank() || dimension.isBlank()) continue
            if (dimension == "adaptive") {
                auto = YaDiskApi.VideoQuality(AutoQuality.LABEL, url, 0)
            } else {
                val height = video.optJSONObject("size")?.optInt("height", 0) ?: 0
                fixed.add(YaDiskApi.VideoQuality(dimension, url, height))
            }
        }
        return listOfNotNull(auto) + fixed.sortedByDescending { it.height }
    }
}
