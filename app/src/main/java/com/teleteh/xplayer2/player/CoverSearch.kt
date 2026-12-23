package com.teleteh.xplayer2.player

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import com.teleteh.xplayer2.data.MatroskaCover
import com.teleteh.xplayer2.data.PictureBeside
import com.teleteh.xplayer2.data.PosterStore
import com.teleteh.xplayer2.data.network.SmbClient
import java.io.ByteArrayOutputStream
import java.io.IOException

/**
 * The cover that belongs to the film at [film], when its source names none: a picture beside it on a
 * network drive, or the one attached to a [matroska] file. Blocking, and over after some seconds.
 */
@OptIn(UnstableApi::class)
internal class CoverSearch(private val app: Context, private val film: Uri, private val matroska: Boolean) {
    private var until = 0L

    /** The picture's bytes, or null when there is none. Throws when that could not be found out. */
    fun find(): ByteArray? {
        until = System.nanoTime() + MAX_NS
        val beside = runCatching { beside() }
        beside.getOrNull()?.let { return it }
        return (if (matroska) MatroskaCover.find(::readFilm) else null) ?: beside.getOrThrow()
    }

    private fun beside(): ByteArray? {
        if (!film.scheme.equals("smb", ignoreCase = true)) return null
        val uri = film.toString()
        val name = PictureBeside.pick(uri.substringAfterLast('/'), SmbClient(app).namesBeside(uri), ::isVideo) ?: return null
        val most = MatroskaCover.MAX_COVER_BYTES
        return readFile(Uri.parse(SmbClient.beside(uri, name)), 0, most + 1).takeIf { it.size in 1..most }
    }

    private fun isVideo(name: String) =
        SmbClient.isMedia(name) && name.substringAfterLast('.').lowercase() !in SOUND

    private fun readFilm(from: Long, length: Int): ByteArray {
        if (film.scheme.equals("http", true) || film.scheme.equals("https", true)) {
            checkTime()
            return PosterStore.downloadPart(film.toString(), from, length) ?: throw IOException("No such part")
        }
        return readFile(film, from, length)
    }

    private fun readFile(file: Uri, from: Long, length: Int): ByteArray {
        checkTime()
        val source = SmbAwareDataSourceFactory(app, DefaultDataSource.Factory(app)).createDataSource()
        try {
            source.open(DataSpec.Builder().setUri(file).setPosition(from).build())
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(64 * 1024)
            while (out.size() < length) {
                val n = source.read(buffer, 0, minOf(buffer.size, length - out.size()))
                if (n == C.RESULT_END_OF_INPUT) break
                out.write(buffer, 0, n)
                checkTime()
            }
            return out.toByteArray()
        } finally {
            source.close()
        }
    }

    private fun checkTime() {
        if (System.nanoTime() - until > 0) throw IOException("Took too long")
    }

    private companion object {
        const val MAX_NS = 30_000_000_000L
        val SOUND = setOf("mp3", "flac", "m4a", "aac", "ogg", "opus", "wav")
    }
}
