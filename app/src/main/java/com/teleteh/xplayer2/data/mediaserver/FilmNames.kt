package com.teleteh.xplayer2.data.mediaserver

import com.teleteh.xplayer2.player.SourceLayoutRule
import com.teleteh.xplayer2.player.StereoMode

/**
 * The name the player is given. A server shows a tidy title, while the file's name often says how a
 * 3D film is laid out ("Half-SBS"): that must not get lost, the player reads it.
 */
internal fun playerTitle(title: String, filePath: String?, video3d: String?): String {
    if (namesLayout(title)) return title
    val file = fileStem(filePath)
    if (namesLayout(file)) return file
    return "$title ${LAYOUTS[video3d] ?: return title}"
}

/** A server's name of a layout the player shows, and the player's. A Blu-ray 3D (MVC) is not one. */
private val LAYOUTS = mapOf(
    "HalfSideBySide" to "3D HSBS",
    "FullSideBySide" to "3D FSBS",
    "HalfTopAndBottom" to "3D HOU",
    "FullTopAndBottom" to "3D FOU",
)

internal fun isShownLayout(video3d: String?): Boolean = video3d in LAYOUTS

private fun fileStem(path: String?): String =
    path.orEmpty().substringAfterLast('/').substringAfterLast('\\').substringBeforeLast('.')

/** Whether [name] says how a 3D picture is laid out. */
private fun namesLayout(name: String): Boolean =
    name.isNotEmpty() && (StereoMode.fromName(name) != null || SourceLayoutRule.namesFullPair(name))

/** Whether the file at [path] is named as a 3D one. */
internal fun is3dFile(path: String?): Boolean = namesLayout(fileStem(path))

/** "Series S01E02 Name": what the history says of an episode. */
internal fun episodeTitle(series: String?, season: Int?, episode: Int?, name: String): String {
    val number = when {
        season != null && episode != null -> "S%02dE%02d".format(java.util.Locale.ROOT, season, episode)
        episode != null -> "E%02d".format(java.util.Locale.ROOT, episode)
        else -> null
    }
    val head = listOfNotNull(series, number).joinToString(" ")
    // A server that knows no better names an episode after its file, which says the same.
    if (name.equals(head, ignoreCase = true)) return head
    return listOf(head, name).filter { it.isNotEmpty() }.joinToString(" ")
}

/** The extension the player knows a subtitle's format by, or null for pictures and the unknown. */
internal fun subtitleExtension(codec: String?): String? = when (codec?.lowercase()) {
    "srt", "subrip" -> "srt"
    "vtt", "webvtt" -> "vtt"
    "ass" -> "ass"
    "ssa" -> "ssa"
    "smi", "sami" -> "smi"
    else -> null
}
