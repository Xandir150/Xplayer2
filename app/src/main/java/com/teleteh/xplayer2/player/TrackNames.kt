package com.teleteh.xplayer2.player

import androidx.annotation.OptIn
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi

/** Names for the audio and subtitle menus. */
@OptIn(UnstableApi::class)
internal object TrackNames {

    /**
     * What is known about one track: Media3's name (the language), what the file says itself and
     * the [soundFormat].
     */
    data class Track(val name: String, val label: String?, val forced: Boolean = false, val format: String? = null)

    /** "Dolby Digital 5.1", "AAC 2.0": the format by name with its channels; null if it has none. */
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
            MimeTypes.AUDIO_DTS_UHD_P2 -> "DTS:X"
            MimeTypes.AUDIO_AAC -> "AAC"
            MimeTypes.AUDIO_FLAC -> "FLAC"
            MimeTypes.AUDIO_ALAC -> "ALAC"
            MimeTypes.AUDIO_OPUS -> "Opus"
            MimeTypes.AUDIO_VORBIS -> "Vorbis"
            MimeTypes.AUDIO_MPEG -> "MP3"
            MimeTypes.AUDIO_MPEG_L2 -> "MP2"
            MimeTypes.AUDIO_RAW -> "PCM"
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
     * The channels of an AAC track whose setup lists them one by one (channel configuration 0),
     * as some encoders write 5.1. Media3 then reports none. Null for any other setup.
     */
    fun aacChannels(setup: ByteArray): Int? {
        var at = 0
        fun read(bits: Int): Int {
            var value = 0
            repeat(bits) {
                value = (value shl 1) or ((setup[at / 8].toInt() shr (7 - at % 8)) and 1)
                at++
            }
            return value
        }
        fun objectType(): Int = read(5).let { if (it == 31) 32 + read(6) else it }
        fun skipRate() {
            if (read(4) == 15) read(24)
        }
        return try {
            var type = objectType()
            skipRate()
            if (read(4) != 0) return null
            // SBR or parametric stereo, told in front of the core's own type.
            if (type == 5 || type == 29) {
                skipRate()
                type = objectType()
            }
            // Only the plain kinds, whose list follows here.
            if (type !in 1..4) return null
            read(1) // frame length
            if (read(1) == 1) read(14) // core coder delay
            read(1) // extension
            read(4 + 2 + 4) // tag, object type, sampling rate
            val front = read(4)
            val side = read(4)
            val back = read(4)
            val low = read(2)
            read(3 + 4) // data and coupling elements
            if (read(1) == 1) read(4) // mono mixdown
            if (read(1) == 1) read(4) // stereo mixdown
            if (read(1) == 1) read(3) // matrix mixdown
            var channels = low
            repeat(front + side + back) {
                channels += if (read(1) == 1) 2 else 1
                read(4)
            }
            repeat(low) { read(4) }
            channels.takeIf { it > 0 }
        } catch (_: IndexOutOfBoundsException) {
            null
        }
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
