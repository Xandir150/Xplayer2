package com.teleteh.xplayer2.player

import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import com.teleteh.xplayer2.data.network.FtpClient
import com.teleteh.xplayer2.data.network.SmbClient
import jcifs.SmbRandomAccess
import jcifs.smb.SmbFile
import java.io.IOException

/** Reads a file from an SMB share with random access, so seeking does not re-read the file. */
@UnstableApi
class SmbDataSource(private val client: SmbClient) : BaseDataSource(/* isNetwork = */ true) {
    private var uri: Uri? = null
    private var file: OpenFile? = null
    private val readAhead = SmbReadAhead()
    private var opened = false

    private class OpenFile(val handle: SmbFile, val data: SmbRandomAccess, val length: Long) {
        fun close() {
            try { data.close() } finally { handle.close() }
        }
    }

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        transferInitializing(dataSpec)
        val remaining: Long
        try {
            val smb = client.withFile(dataSpec.uri.toString(), ::openFile)
            try {
                if (dataSpec.position > smb.length) throw IOException("Position beyond end of file")
                smb.data.seek(dataSpec.position)
            } catch (e: Throwable) {
                // `file` is not assigned yet, so close() would never see this handle.
                try { smb.close() } catch (_: Throwable) { }
                throw e
            }
            file = smb
            remaining = if (dataSpec.length != C.LENGTH_UNSET.toLong()) dataSpec.length
            else smb.length - dataSpec.position
            readAhead.open(smb.data::read, remaining)
        } catch (e: IOException) {
            throw e
        } catch (e: Exception) {
            throw IOException(e)
        }
        opened = true
        transferStarted(dataSpec)
        return remaining
    }

    private fun openFile(handle: SmbFile): OpenFile {
        try {
            val length = handle.length()
            return OpenFile(handle, handle.openRandomAccess("r"), length)
        } catch (e: Throwable) {
            try { handle.close() } catch (_: Throwable) { }
            throw e
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        val n = readAhead.read(buffer, offset, length)
        if (n < 0) return C.RESULT_END_OF_INPUT
        // Only what the player received counts, not what was fetched ahead for it.
        bytesTransferred(n)
        return n
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        uri = null
        readAhead.close()
        try {
            file?.close()
        } finally {
            file = null
            if (opened) {
                opened = false
                transferEnded()
            }
        }
    }
}

/** Sends `smb://` URIs to [SmbDataSource], `ftp://` ones to [FtpDataSource], everything else to [fallback]. */
@UnstableApi
class SmbAwareDataSourceFactory(
    context: Context,
    private val fallback: DataSource.Factory
) : DataSource.Factory {
    private val client = SmbClient(context)
    private val ftpClient = FtpClient(context)

    override fun createDataSource(): DataSource =
        Switching(SmbDataSource(client), FtpDataSource(ftpClient), fallback.createDataSource())

    private class Switching(
        private val smb: DataSource,
        private val ftp: DataSource,
        private val other: DataSource,
    ) : DataSource {
        private var active: DataSource? = null
        private val listeners = ArrayList<TransferListener>()

        override fun addTransferListener(l: TransferListener) {
            listeners += l
            smb.addTransferListener(l)
            ftp.addTransferListener(l)
            other.addTransferListener(l)
        }

        override fun open(dataSpec: DataSpec): Long {
            val d = when (dataSpec.uri.scheme?.lowercase()) {
                "smb" -> smb
                "ftp" -> ftp
                else -> other
            }
            active = d
            return d.open(dataSpec)
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int) = active!!.read(buffer, offset, length)
        override fun getUri(): Uri? = active?.uri
        override fun getResponseHeaders(): Map<String, List<String>> = active?.responseHeaders ?: emptyMap()
        override fun close() {
            try { active?.close() } finally { active = null }
        }
    }
}
