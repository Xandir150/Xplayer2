package com.teleteh.xplayer2.player

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import com.teleteh.xplayer2.data.network.ServerReach
import com.teleteh.xplayer2.data.network.ServerUnreachableException
import com.teleteh.xplayer2.data.network.SmbClient
import java.net.InetAddress

/**
 * Finds out soon that a server at home is not there: the phone is in another network, or the server
 * is off. Only until the server has answered once, a playing film is read as always.
 */
@UnstableApi
class HomeServerDataSourceFactory(private val source: DataSource.Factory) : DataSource.Factory {
    @Volatile private var answered = false

    /** The film stopped, perhaps because the server is gone: the next start finds out first. */
    fun askAgain() {
        answered = false
    }

    override fun createDataSource(): DataSource = Checked(source.createDataSource())

    private inner class Checked(private val source: DataSource) : DataSource {
        override fun open(dataSpec: DataSpec): Long {
            val uri = dataSpec.uri
            if (answered || !NetworkBuffer.isHome(uri.scheme, uri.host)) return source.open(dataSpec)
            val smb = uri.scheme.equals("smb", ignoreCase = true)
            ServerReach.check(uri.host.orEmpty().trim('[', ']'), ServerReach.ports(uri.scheme, uri.port)) { host ->
                if (smb) SmbClient.addressesOf(host) else InetAddress.getAllByName(host).toList()
            }
            answered = true
            return source.open(dataSpec)
        }

        override fun addTransferListener(transferListener: TransferListener) = source.addTransferListener(transferListener)
        override fun read(buffer: ByteArray, offset: Int, length: Int) = source.read(buffer, offset, length)
        override fun getUri(): Uri? = source.uri
        override fun getResponseHeaders(): Map<String, List<String>> = source.responseHeaders
        override fun close() = source.close()
    }
}

/** A server that gave no answer for seconds is not asked again: the user hears about it instead. */
@UnstableApi
class HomeServerErrorPolicy : DefaultLoadErrorHandlingPolicy() {
    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long =
        if ((loadErrorInfo.exception as? ServerUnreachableException)?.slow == true) C.TIME_UNSET
        else super.getRetryDelayMsFor(loadErrorInfo)
}
