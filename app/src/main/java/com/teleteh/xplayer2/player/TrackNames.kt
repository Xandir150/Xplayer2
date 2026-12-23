package com.teleteh.xplayer2.player

import androidx.media3.common.MimeTypes

/** Names for the audio and subtitle menus. */
internal object TrackNames {

    /**
     * What is known about one track: Media3's name (the language), what the file says itself and
     * the [soundFormat].
     */
    data class Track(val name: String, val label: String?, val forced: Boolean = false, val format: String? = null)

    /** "Dolby Digital 5.1", for a sound format people know by name; null for any other. */
    fun soundFormat(mimeType: String?, channels: Int): String? {
        val name = when (mimeType) {
            MimeTypes.AUDIO_AC3 -> "Dolby Digital"
            MimeTypes.AUDIO_E_AC3 -> "Dolby Digital+"
            MimeTypes.AUDIO_E_AC3_JOC -> "Dolby Atmos"
            MimeTypes.AUDIO_AC4 -> "Dolby AC-4"
            MimeTypes.AUDIO_TRUEHD -> "Dolby TrueHD"
            MimeTypes.AUDIO_DTS -> "DTS"
            MimeTypes.AUDIO_DTS_HD -> "DTS-HD"
            MimeTypes.AUDIO_DTS_EXPRESS -> "DTS Express"
            else -> return null
        }
        return channelLayout(channels)?.let { "$name $it" } ?: name
    }

    /** "5.1" for a number of channels that means one layout; null where Media3's words say more. */
    fun channelLayout(channels: Int): String? = when (channels) {
        1 -> "1.0"
        2 -> "2.0"
        6 -> "5.1"
        7 -> "6.1"
        8 -> "7.1"
        else -> null
    }

    /**
     * One line for each track, no two alike. Media3 leaves the file's own label out as soon as the
     * language is known, so a film with a dub and a voice-over, or full and forced subtitles, gave
     * "Russian, Russian".
     */
    fun distinct(tracks: List<Track>, forcedWord: String): List<String> {
        val lines = tracks.map { track ->
            val label = track.label?.trim().orEmpty()
            val parts = mutableListOf<String>()
            if (track.name.isNotEmpty()) parts += track.name
            if (label.isNotEmpty() && !track.name.contains(label, ignoreCase = true)) parts += label.take(MAX_LABEL)
            if (track.format != null && !label.contains(track.format, ignoreCase = true)) parts += track.format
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
