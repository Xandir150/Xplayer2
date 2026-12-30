package com.teleteh.xplayer2.player

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSpec
import com.teleteh.xplayer2.data.network.FtpClient
import java.io.IOException

/** Reads a file from an FTP server, from the place the player asks for. */
@UnstableApi
class FtpDataSource(private val client: FtpClient) : BaseDataSource(/* isNetwork = */ true) {
    private var uri: Uri? = null
    private var stream: FtpClient.Stream? = null
    private var remaining = 0L
    private var opened = false

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        transferInitializing(dataSpec)
        val length: Long
        try {
            val from = client.open(dataSpec.uri.toString(), dataSpec.position)
            stream = from
            length = when {
                dataSpec.length != C.LENGTH_UNSET.toLong() -> dataSpec.length
                from.length >= 0 -> from.length - dataSpec.position
                else -> C.LENGTH_UNSET.toLong()
            }
        } catch (e: IOException) {
            throw e
        } catch (e: Exception) {
            throw IOException(e)
        }
        remaining = length
        opened = true
        transferStarted(dataSpec)
        return length
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining == 0L) return C.RESULT_END_OF_INPUT
        val input = stream?.input ?: throw IOException("Closed")
        val most = if (remaining < 0) length else minOf(length.toLong(), remaining).toInt()
        val n = input.read(buffer, offset, most)
        if (n < 0) {
            // A server may drop a transfer that stood still, as through a long pause. Said as an
            // error, so that the player asks again from here: taken as the end, the film would stop.
            if (remaining > 0) throw IOException("The server closed the transfer early")
            return C.RESULT_END_OF_INPUT
        }
        if (remaining > 0) remaining -= n
        bytesTransferred(n)
        return n
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        uri = null
        try {
            stream?.close()
        } finally {
            stream = null
            if (opened) {
                opened = false
                transferEnded()
            }
        }
    }
}
