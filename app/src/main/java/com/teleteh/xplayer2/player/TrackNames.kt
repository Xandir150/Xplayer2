package com.teleteh.xplayer2.player

/** Names for the audio and subtitle menus. */
internal object TrackNames {

    /** What is known about one track: Media3's name (the language), and what the file says itself. */
    data class Track(val name: String, val label: String?, val forced: Boolean = false)

    /**
     * One line for each track, no two alike. Media3 leaves the file's own label out as soon as the
     * language is known, so a film with a dub and a voice-over, or full and forced subtitles, gave
     * "Russian, Russian".
     */
    fun distinct(tracks: List<Track>, forcedWord: String): List<String> {
        val lines = tracks.map { track ->
            val label = track.label?.trim().orEmpty()
            val parts = mutableListOf(track.name)
            if (label.isNotEmpty() && !track.name.contains(label, ignoreCase = true)) parts += label.take(MAX_LABEL)
            if (track.forced && !label.contains(forcedWord, ignoreCase = true) &&
                !label.contains("forced", ignoreCase = true)
            ) parts += forcedWord
            parts.joinToString(" · ")
        }
        val total = lines.groupingBy { it }.eachCount()
        val seen = HashMap<String, Int>()
        return lines.map { line ->
            if (total.getValue(line) == 1) line
            else {
                val number = (seen[line] ?: 0) + 1
                seen[line] = number
                "$line ($number)"
            }
        }
    }

    private const val MAX_LABEL = 60
}
