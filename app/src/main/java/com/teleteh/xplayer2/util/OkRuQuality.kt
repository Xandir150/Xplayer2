package com.teleteh.xplayer2.util

/** ok.ru's names of its qualities, the best first: "ultra" is 4K, "quad" is the one below it. */
object OkRuQuality {
    private val names = listOf(
        "ultra" to "2160p",
        "quad" to "1440p",
        "full" to "1080p",
        "hd" to "720p",
        "sd" to "480p",
        "low" to "360p",
        "lowest" to "240p",
        "mobile" to "144p",
    )

    fun label(name: String): String = names.firstOrNull { it.first == name }?.second ?: name

    fun rank(name: String): Int = names.indexOfFirst { it.first == name }.takeIf { it >= 0 } ?: names.size
}
