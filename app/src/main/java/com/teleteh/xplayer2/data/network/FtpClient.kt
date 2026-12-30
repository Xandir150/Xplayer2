package com.teleteh.xplayer2.data.network

import android.content.Context
import com.teleteh.xplayer2.data.NaturalOrder
import org.apache.commons.net.ftp.FTP
import org.apache.commons.net.ftp.FTPClient
import org.apache.commons.net.ftp.FTPClientConfig
import org.apache.commons.net.ftp.FTPFile
import org.apache.commons.net.ftp.FTPReply
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.time.Duration

/**
 * FTP servers: listing folders and reading files from any place in them. All calls block on the
 * network. One connection per call: a server holds one transfer on a connection, and the player
 * reads a film in several places. The login comes from [SmbStorage] by [FtpAddress.key].
 *
 * A refused login is [SmbLoginRequired], so the browser asks for it as it does for SMB.
 */
class FtpClient(context: Context) {
    private val storage = SmbStorage(context.applicationContext)
    private val language = context.resources.configuration.locales[0].toLanguageTag()

    /** The folders, then the files, of the folder at [uri]. */
    fun list(uri: String): List<SmbEntry> {
        val folder = address(uri)
        return connected(folder) { ftp ->
            enter(ftp, folder)
            entries(ftp).map { file ->
                val directory = file.isDirectory || file.isSymbolicLink && !SmbClient.isMedia(file.name)
                SmbEntry(
                    name = FtpAddress.display(file.name, language),
                    uri = folder.child(file.name).uri(folder = directory),
                    isDirectory = directory,
                    size = if (directory) 0 else file.size.coerceAtLeast(0),
                )
            }.sortedWith(compareByDescending<SmbEntry> { it.isDirectory }.thenBy(NaturalOrder) { it.name })
        }
    }

    /** The names, as the server has them, in the folder of the file at [uri]. */
    fun namesBeside(uri: String): List<String> {
        val folder = address(uri).parent()
        return connected(folder) { ftp ->
            enter(ftp, folder)
            entries(ftp).filter { !it.isDirectory }.map { it.name }
        }
    }

    /** A file being read. [length] is that of the whole file, -1 when the server does not say. */
    class Stream(val input: InputStream, val length: Long, private val ftp: FTPClient) {
        fun close() {
            try {
                input.close()
            } catch (_: IOException) {
            } finally {
                // Not completePendingCommand: it waits for the rest of the film.
                disconnect(ftp)
            }
        }
    }

    /** The file at [uri] from [position] on. The caller closes it. */
    fun open(uri: String, position: Long): Stream {
        val file = address(uri)
        val name = file.path.lastOrNull() ?: throw FileNotFoundException("No file in the address")
        val ftp = connect(file)
        try {
            enter(ftp, file.parent())
            val length = ftp.getSize(name)?.trim()?.toLongOrNull()
                ?: entries(ftp).firstOrNull { it.name == name }?.size
                ?: -1L
            if (length in 0 until position) throw IOException("Position beyond end of file")
            ftp.restartOffset = position
            var input = ftp.retrieveFileStream(name)
            if (input == null && position > 0 && ftp.replyCode in NO_RESTART) {
                // A server that cannot start in the middle: everything before is read and dropped.
                ftp.restartOffset = 0
                input = ftp.retrieveFileStream(name)?.also { skip(it, position) }
            }
            if (input == null) {
                if (ftp.replyCode == FTPReply.FILE_UNAVAILABLE) throw FileNotFoundException("The server has no such file")
                throw IOException("The server did not send the file: ${ftp.replyCode}")
            }
            return Stream(input, length, ftp)
        } catch (e: Throwable) {
            disconnect(ftp)
            throw e
        }
    }

    private fun skip(input: InputStream, count: Long) {
        val buffer = ByteArray(64 * 1024)
        var left = count
        while (left > 0) {
            val n = input.read(buffer, 0, minOf(buffer.size.toLong(), left).toInt())
            if (n < 0) throw IOException("Position beyond end of file")
            left -= n
        }
    }

    private fun address(uri: String): FtpAddress =
        FtpAddress.parse(uri) ?: throw IOException("Not an FTP address")

    private inline fun <T> connected(at: FtpAddress, block: (FTPClient) -> T): T {
        val ftp = connect(at)
        try {
            return block(ftp)
        } finally {
            disconnect(ftp)
        }
    }

    private fun connect(at: FtpAddress): FTPClient {
        val ftp = FTPClient()
        // Bytes as they are, see FtpAddress.
        ftp.controlEncoding = "ISO-8859-1"
        ftp.connectTimeout = CONNECT_MS
        ftp.defaultTimeout = REPLY_MS
        ftp.dataTimeout = Duration.ofMillis(REPLY_MS.toLong())
        try {
            ftp.connect(at.host, at.port)
            if (!FTPReply.isPositiveCompletion(ftp.replyCode)) throw IOException("The server refused: ${ftp.replyCode}")
            val login = storage.credentialsFor(at.key)
            val user = if (login.isGuest) "anonymous" else login.user
            val password = if (login.isGuest) "anonymous@" else login.password
            if (!ftp.login(user, password)) {
                if (ftp.replyCode == FTPReply.NOT_LOGGED_IN || ftp.replyCode == FTPReply.NEED_PASSWORD) {
                    throw SmbLoginRequired(at.key, IOException("Login refused"))
                }
                throw IOException("Cannot log in: ${ftp.replyCode}")
            }
            ftp.enterLocalPassiveMode()
            if (!ftp.setFileType(FTP.BINARY_FILE_TYPE)) throw IOException("No binary transfer: ${ftp.replyCode}")
            // Names in UTF-8 where the server can: asked, or it may answer in a Windows page.
            if (ftp.hasFeature("UTF8")) ftp.sendCommand("OPTS", "UTF8 ON")
            // The library spells it so.
            ftp.setReceieveDataSocketBufferSize(RECEIVE_BUFFER)
            return ftp
        } catch (e: Throwable) {
            disconnect(ftp)
            throw e
        }
    }

    private fun enter(ftp: FTPClient, folder: FtpAddress) {
        if (folder.path.isEmpty()) return
        if (!ftp.changeWorkingDirectory(folder.serverPath)) {
            throw FileNotFoundException("No such folder: ${ftp.replyCode}")
        }
    }

    /** What is in the folder [ftp] has entered. */
    private fun entries(ftp: FTPClient): List<FTPFile> {
        val files = if (ftp.hasFeature("MLST")) ftp.mlistDir() else listing(ftp)
        if (!FTPReply.isPositiveCompletion(ftp.replyCode)) throw IOException("Cannot list: ${ftp.replyCode}")
        return files.filterNotNull().filter { it.name != null && !it.name.startsWith(".") && '/' !in it.name }
    }

    private fun listing(ftp: FTPClient): Array<FTPFile> = try {
        ftp.listFiles()
    } catch (e: org.apache.commons.net.ftp.parser.ParserInitializationException) {
        // A system the library does not know: most such servers list the way Unix does.
        ftp.configure(FTPClientConfig(FTPClientConfig.SYST_UNIX))
        ftp.listFiles()
    }

    private companion object {
        const val CONNECT_MS = 8_000
        const val REPLY_MS = 15_000
        const val RECEIVE_BUFFER = 1 shl 20

        /** The replies that say the server does not know how to start in the middle of a file. */
        val NO_RESTART = setOf(500, 501, 502, 504)

        fun disconnect(ftp: FTPClient) {
            try {
                if (ftp.isConnected) ftp.disconnect()
            } catch (_: IOException) {
            }
        }
    }
}
