package com.teleteh.xplayer2.player

import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import com.teleteh.xplayer2.data.network.ServerFolder
import com.teleteh.xplayer2.data.subtitles.SubtitleStore
import com.teleteh.xplayer2.data.subtitles.Subtitles
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException

/** The subtitle files of a film: those beside it on a file server, and those the user picked. */
@UnstableApi
internal class ExternalSubtitles(private val app: Context) {
    private val picked = SubtitleStore(File(app.filesDir, "subtitles"))
    private val found = SubtitleStore(File(app.cacheDir, "subtitles"))
    private val language = app.resources.configuration.locales[0].toLanguageTag()

    /**
     * The place in [tracks] (their languages, in the order of the files) to turn on for a film the
     * user has picked nothing for: one in the language of the phone, else the first.
     */
    fun preferred(tracks: List<String?>): Int {
        val locales = app.resources.configuration.locales
        // Files and servers name a language in several ways: "ger", "deu" and "de" are one.
        fun bare(code: String) = Util.normalizeLanguageCode(code).substringBefore('-')
        for (i in 0 until locales.size()) {
            val own = bare(locales[i].language)
            val at = tracks.indexOfFirst { it != null && bare(it) == own }
            if (at >= 0) return at
        }
        return 0
    }

    /** Reads those of [folder]: not for the main thread. One that cannot be read is left out. */
    fun beside(film: String, folder: ServerFolder, wanted: () -> Boolean): List<SubtitleStore.Stored> {
        val names = Subtitles.beside(folder.film, folder.names, ::isVideoName).take(MOST_FILES)
        val tracks = names.flatMap { name ->
            if (!wanted()) return emptyList()
            val tag = Subtitles.languageTag(folder.film, name)
            runCatching {
                val extension = name.substringAfterLast('.').uppercase()
                Subtitles.read(
                    name, bytes(Uri.parse(folder.address(name))), language, tag,
                    listOfNotNull(extension, tag).joinToString(" ")
                )
            }.getOrDefault(emptyList())
        }
        // A search nobody waits for must not rewrite the files of a film opened again.
        if (!wanted()) return emptyList()
        return runCatching { found.save(film, tracks) }.getOrDefault(emptyList())
    }

    /** A subtitle file at a link, as a media server names it. [name]'s extension says the format. */
    class Link(val url: String, val name: String, val language: String?)

    /** Downloads [links]: not for the main thread. */
    fun linked(film: String, links: List<Link>, wanted: () -> Boolean): List<SubtitleStore.Stored> {
        val tracks = links.take(MOST_FILES).flatMap { link ->
            if (!wanted()) return emptyList()
            runCatching {
                val extension = link.name.substringAfterLast('.').uppercase()
                Subtitles.read(
                    link.name, bytes(Uri.parse(link.url)), language, link.language,
                    listOfNotNull(extension, link.language).joinToString(" ")
                )
            }.getOrDefault(emptyList())
        }
        // A search nobody waits for must not rewrite the files of a film opened again.
        if (!wanted()) return emptyList()
        return runCatching { found.save(film, tracks) }.getOrDefault(emptyList())
    }

    /**
     * Takes the file the user picked, at [file] and called [name]: not for the main thread. Empty
     * when there are no subtitles in it, and then what was picked before stays.
     */
    fun take(film: String, file: Uri, name: String): List<SubtitleStore.Stored> {
        val tracks = runCatching { Subtitles.read(name, bytes(file), language, null, name) }.getOrDefault(emptyList())
        if (tracks.isEmpty()) return emptyList()
        return runCatching { picked.save(film, tracks) }.getOrDefault(emptyList())
    }

    fun pickedFor(film: String): List<SubtitleStore.Stored> = picked.load(film)

    private fun bytes(file: Uri): ByteArray {
        val source = SmbAwareDataSourceFactory(app, DefaultDataSource.Factory(app)).createDataSource()
        try {
            source.open(DataSpec.Builder().setUri(file).build())
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = source.read(buffer, 0, buffer.size)
                if (n < 0) return out.toByteArray()
                out.write(buffer, 0, n)
                if (out.size() > Subtitles.MAX_BYTES) throw IOException("Too large for subtitles")
            }
        } finally {
            source.close()
        }
    }

    companion object {
        /** In the id of every track of these, so that they are known among the film's own. */
        const val ID = "external:"

        private const val MOST_FILES = 8

        private val SOUND = setOf("mp3", "flac", "m4a", "aac", "ogg", "opus", "wav")

        fun isVideoName(name: String): Boolean =
            com.teleteh.xplayer2.data.network.SmbClient.isMedia(name) &&
                name.substringAfterLast('.').lowercase() !in SOUND

        fun configurations(files: List<SubtitleStore.Stored>): List<MediaItem.SubtitleConfiguration> =
            files.mapIndexed { i, file ->
                MediaItem.SubtitleConfiguration.Builder(Uri.fromFile(File(file.path)))
                    .setMimeType(file.mime)
                    .setLanguage(file.language)
                    .setLabel(file.label)
                    .setId("$ID$i")
                    .build()
            }
    }
}
