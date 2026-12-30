package com.teleteh.xplayer2.data.subtitles

import com.teleteh.xplayer2.data.NaturalOrder
import com.teleteh.xplayer2.data.TextCharset

/** The subtitle files that lie beside a film or that the user picks. */
object Subtitles {
    val EXTENSIONS = setOf("smi", "sami", "srt", "vtt", "ass", "ssa")

    /** Larger than any subtitle file: whatever it is, it is not read. */
    const val MAX_BYTES = 5 * 1024 * 1024

    private const val SUBRIP = "application/x-subrip"
    private const val WEBVTT = "text/vtt"
    private const val SSA = "text/x-ssa"

    /** One track, ready for the player: UTF-8 in a format it reads. */
    class Track(val bytes: ByteArray, val mime: String, val extension: String, val language: String?, val label: String)

    fun isSubtitle(name: String): Boolean = extension(name) in EXTENSIONS

    /**
     * The files among [names] that are subtitles of [film]: named like it, maybe with a word after a
     * dot ("film.ru.srt"). One that fits another film of the folder better is left to that film.
     */
    fun beside(film: String, names: List<String>, isFilm: (String) -> Boolean): List<String> {
        val own = stem(film).lowercase()
        if (own.isEmpty()) return emptyList()
        val longer = names.filter(isFilm).map { stem(it).lowercase() }.filter { it.length > own.length }
        return names.filter { name ->
            if (!isSubtitle(name)) return@filter false
            val stem = stem(name).lowercase()
            (stem == own || stem.startsWith("$own.")) &&
                longer.none { stem == it || stem.startsWith("$it.") }
        }.sortedWith(compareBy<String, String>(NaturalOrder) { stem(it) }.thenBy { it })
    }

    /** The word of a name that says the language: "film.ko.smi" -> "ko". */
    fun languageTag(film: String, name: String): String? {
        val stem = stem(name)
        val own = stem(film)
        if (!stem.lowercase().startsWith(own.lowercase() + ".")) return null
        val words = stem.substring(own.length + 1).split('.')
        return words.firstNotNullOfOrNull { word ->
            word.lowercase().takeIf { it.length in 2..3 && it.all(Char::isLetter) && it !in NOT_LANGUAGES }
        }
    }

    /**
     * The tracks of the file [name] with [bytes] in it. [phoneLanguage] helps to tell its encoding.
     * Empty when there is nothing to show in it.
     */
    fun read(name: String, bytes: ByteArray, phoneLanguage: String, language: String?, label: String?): List<Track> {
        val extension = extension(name)
        if (bytes.isEmpty() || bytes.size > MAX_BYTES || extension !in EXTENSIONS) return emptyList()
        val text = TextCharset.decode(bytes, language ?: phoneLanguage)
        if (extension == "smi" || extension == "sami") {
            val tracks = Sami.convert(text)
            return tracks.map { track ->
                Track(
                    track.srt.toByteArray(), SUBRIP, "srt", track.language ?: language,
                    listOfNotNull(label ?: "SMI", track.name?.takeIf { tracks.size > 1 }).joinToString(" · ")
                )
            }
        }
        val mime = when (extension) {
            "srt" -> SUBRIP
            "vtt" -> WEBVTT
            else -> SSA
        }
        // Text of another kind under this name would only make the player fail on it.
        val fits = when (mime) {
            SUBRIP -> "-->" in text
            WEBVTT -> text.trimStart('\uFEFF').startsWith("WEBVTT")
            else -> "Dialogue:" in text
        }
        if (!fits) return emptyList()
        return listOf(Track(text.toByteArray(), mime, extension, language, label ?: extension.uppercase()))
    }

    private fun extension(name: String) = name.substringAfterLast('.', "").lowercase()

    private fun stem(name: String) = name.substringBeforeLast('.')

    private val NOT_LANGUAGES = setOf("sdh", "cc", "hi")
}
