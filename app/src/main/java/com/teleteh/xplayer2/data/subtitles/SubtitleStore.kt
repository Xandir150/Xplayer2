package com.teleteh.xplayer2.data.subtitles

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/**
 * The converted subtitles of films, a folder for each under [root]: the player reads them as files.
 * Those the user picked are kept, so that a film opened again has them without asking for the file.
 */
class SubtitleStore(private val root: File) {
    /** [path] of a UTF-8 file, and what the player needs to know of it. */
    data class Stored(val path: String, val mime: String, val language: String?, val label: String)

    /** Replaces what is kept for [film] with [tracks]. */
    fun save(film: String, tracks: List<Subtitles.Track>): List<Stored> {
        val folder = folder(film)
        folder.deleteRecursively()
        if (tracks.isEmpty()) return emptyList()
        if (!folder.mkdirs()) throw IOException("No folder for subtitles")
        val stored = tracks.mapIndexed { i, track ->
            val file = File(folder, "$i.${track.extension}")
            file.writeBytes(track.bytes)
            Stored(file.path, track.mime, track.language, track.label)
        }
        val index = JSONArray()
        for (s in stored) {
            index.put(
                JSONObject().put("file", File(s.path).name).put("mime", s.mime)
                    .put("lang", s.language ?: "").put("label", s.label)
            )
        }
        File(folder, INDEX).writeText(index.toString())
        prune(folder)
        return stored
    }

    fun load(film: String): List<Stored> {
        val folder = folder(film)
        val index = File(folder, INDEX)
        if (!index.isFile) return emptyList()
        return try {
            val list = JSONArray(index.readText())
            (0 until list.length()).mapNotNull { i ->
                val entry = list.getJSONObject(i)
                val file = File(folder, File(entry.getString("file")).name)
                if (!file.isFile) null
                else Stored(
                    file.path, entry.getString("mime"),
                    entry.optString("lang").ifEmpty { null }, entry.optString("label")
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun folder(film: String): File {
        val digest = MessageDigest.getInstance("SHA-1").digest(film.toByteArray())
        return File(root, digest.joinToString("") { "%02x".format(it) })
    }

    /** As many films as the history keeps, and some more: the oldest go. */
    private fun prune(newest: File) {
        newest.setLastModified(System.currentTimeMillis())
        val folders = root.listFiles { f -> f.isDirectory } ?: return
        if (folders.size <= KEPT) return
        folders.sortedByDescending { it.lastModified() }.drop(KEPT)
            .filter { it != newest }.forEach { it.deleteRecursively() }
    }

    private companion object {
        const val INDEX = "tracks.json"
        const val KEPT = 100
    }
}
