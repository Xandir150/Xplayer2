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

/**
 * The cover that belongs to the film at [film], when its source names none: a picture beside it on a
 * network drive, or the one attached to a [matroska] file. Blocking, and over after some seconds.
 */
@OptIn(UnstableApi::class)
internal class CoverSearch(private val app: Context, private val film: Uri, private val matroska: Boolean) {
    private val until = System.nanoTime() + MAX_NS

    fun find(): ByteArray? = runCatching { beside() }.getOrNull()
        ?: if (matroska) MatroskaCover.find(::read) else null

    private fun beside(): ByteArray? {
        if (!film.scheme.equals("smb", ignoreCase = true)) return null
        val client = SmbClient(app)
        val uri = film.toString()
        val name = PictureBeside.pick(film.lastPathSegment ?: return null, client.namesBeside(uri), ::isVideo) ?: return null
        return client.readBeside(uri, name, MatroskaCover.MAX_COVER_BYTES)
    }

    private fun isVideo(name: String) =
        SmbClient.isMedia(name) && name.substringAfterLast('.').lowercase() !in SOUND

    private fun read(from: Long, length: Int): ByteArray? {
        if (System.nanoTime() - until > 0) return null
        if (film.scheme.equals("http", true) || film.scheme.equals("https", true)) {
            return PosterStore.downloadPart(film.toString(), from, length)
        }
        val source = SmbAwareDataSourceFactory(app, DefaultDataSource.Factory(app)).createDataSource()
        return try {
            source.open(DataSpec.Builder().setUri(film).setPosition(from).build())
            val bytes = ByteArray(length)
            var size = 0
            while (size < length) {
                val n = source.read(bytes, size, length - size)
                if (n == C.RESULT_END_OF_INPUT) break
                size += n
            }
            bytes.copyOf(size)
        } finally {
            source.close()
        }
    }

    private companion object {
        const val MAX_NS = 30_000_000_000L
        val SOUND = setOf("mp3", "flac", "m4a", "aac", "ogg", "opus", "wav")
    }
}
