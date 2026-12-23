package com.teleteh.xplayer2.data

import java.io.File
import java.io.OutputStream
import java.security.MessageDigest

/**
 * The pictures of the history on disk: for each film at most a poster, a frame and, until there is
 * one of these, the first frame that would do. They are named after the film's history key. They stay over a restart, and go when the film leaves the history.
 */
internal class PosterFiles(private val dir: File) {
    fun poster(key: String) = File(dir, "${hash(key)}.p.jpg")

    fun frame(key: String) = File(dir, "${hash(key)}.f.jpg")

    fun firstFrame(key: String) = File(dir, "${hash(key)}.e.jpg")

    fun kept(key: String): Kept = when {
        poster(key).isFile -> Kept.POSTER
        frame(key).isFile -> Kept.FRAME
        firstFrame(key).isFile -> Kept.FIRST_FRAME
        else -> Kept.NOTHING
    }

    /** A poster beats a frame, and a frame the first one, whichever came first. */
    fun find(key: String): File? = when (kept(key)) {
        Kept.POSTER -> poster(key)
        Kept.FRAME -> frame(key)
        Kept.FIRST_FRAME -> firstFrame(key)
        Kept.NOTHING -> null
    }

    /**
     * Writes [target] whole or not at all: [fill] writes a file beside it, which takes the name
     * only when [fill] says it succeeded.
     */
    fun write(target: File, fill: (OutputStream) -> Boolean): Boolean {
        dir.mkdirs()
        val temp = File(target.path + ".tmp")
        val written = runCatching { temp.outputStream().use(fill) }.getOrDefault(false)
        if (written && temp.renameTo(target)) return true
        temp.delete()
        return false
    }

    fun delete(key: String) {
        poster(key).delete()
        frame(key).delete()
        firstFrame(key).delete()
    }

    /** Drops the pictures of films that are not in [keys]. */
    fun keepOnly(keys: Collection<String>) {
        val live = keys.map(::hash).toSet()
        dir.listFiles()?.forEach {
            if (it.name.substringBefore('.') !in live) it.delete()
        }
    }

    private fun hash(key: String): String = MessageDigest.getInstance("SHA-1")
        .digest(key.toByteArray()).joinToString("") { "%02x".format(it) }
}
