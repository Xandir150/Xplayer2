package com.teleteh.xplayer2.data.network

import android.content.Context
import android.net.Uri
import jcifs.CIFSContext
import jcifs.config.PropertyConfiguration
import jcifs.context.BaseContext
import jcifs.smb.NtlmPasswordAuthenticator
import jcifs.smb.SmbAuthException
import jcifs.smb.SmbFile
import java.util.Properties

/** A folder or file inside a share. [uri] is a plain `smb://host/share/path` with no login in it. */
data class SmbEntry(val name: String, val uri: String, val isDirectory: Boolean, val size: Long)

/** The server refused the login: the caller should ask the user for one. */
class SmbLoginRequired(val host: String, cause: Throwable) : Exception(cause)

/**
 * Thin wrapper over jcifs-ng. All calls block on network I/O, so call them off the main thread.
 * The login comes from [SmbStorage] by host name, which is why URIs never carry a password.
 */
class SmbClient(context: Context) {
    private val storage = SmbStorage(context.applicationContext)

    fun list(uri: String): List<SmbEntry> {
        val host = SmbStorage.hostOf(uri) ?: throw IllegalArgumentException("No host in $uri")
        try {
            return withFile(uri.withTrailingSlash()) { dir ->
                dir.listFiles().orEmpty()
                    .filter { !it.name.startsWith(".") && !it.name.endsWith("$/") }
                    .map { f ->
                        val isDir = f.isDirectory
                        SmbEntry(
                            name = f.name.trimEnd('/'),
                            uri = plainUri(f),
                            isDirectory = isDir,
                            size = if (isDir) 0 else runCatching { f.length() }.getOrDefault(0)
                        )
                    }
                    .sortedWith(compareByDescending<SmbEntry> { it.isDirectory }.thenBy { it.name.lowercase() })
            }
        } catch (e: SmbAuthException) {
            throw SmbLoginRequired(host, e)
        }
    }

    /** The names in the folder that [uri], a file, lies in. */
    fun namesBeside(uri: String): List<String> =
        withFile(folderOf(uri)) { dir -> dir.list().orEmpty().map { it.trimEnd('/') } }

    /** The file called [name] in the folder of [uri]; null when it is larger than [maxBytes]. */
    fun readBeside(uri: String, name: String, maxBytes: Int): ByteArray? =
        withFile(folderOf(uri) + Uri.encode(name)) { file ->
            val length = file.length()
            if (length !in 1..maxBytes.toLong()) null else file.inputStream.use { input ->
                val bytes = ByteArray(length.toInt())
                java.io.DataInputStream(input).readFully(bytes)
                bytes
            }
        }

    private fun folderOf(uri: String) = uri.substringBeforeLast('/') + "/"

    /**
     * Runs [block] on the file at [uri] over the shared connection to its server. Creating the file
     * object sends nothing, so all network calls that open it belong inside [block]: a stale
     * connection only shows there. [block] runs a second time in that case, so when it throws it
     * must first close what it opened.
     */
    fun <T> withFile(uri: String, block: (SmbFile) -> T): T {
        val host = SmbStorage.hostOf(uri) ?: throw IllegalArgumentException("No host in $uri")
        return contexts.use(host, storage.credentialsFor(host)) { context -> block(SmbFile(uri, context)) }
    }

    private fun plainUri(f: SmbFile): String {
        val u = Uri.parse(f.url.toString())
        return u.buildUpon().encodedAuthority(u.encodedAuthority?.substringAfterLast('@')).build().toString()
    }

    private fun String.withTrailingSlash() = if (endsWith("/")) this else "$this/"

    companion object {
        /** Whether [name] looks like something the player can open. */
        fun isMedia(name: String): Boolean =
            name.substringAfterLast('.', "").lowercase() in MEDIA_EXTENSIONS

        private val MEDIA_EXTENSIONS = setOf(
            "mkv", "mp4", "m4v", "avi", "mov", "wmv", "flv", "webm", "ts", "m2ts", "mts", "mpg", "mpeg",
            "vob", "iso", "3gp", "ogv", "mp3", "flac", "m4a", "aac", "ogg", "opus", "wav"
        )

        // Shared by all clients: the browser and every player build their own SmbClient.
        private val contexts = SmbContextCache<CIFSContext>(create = ::newContext)

        private fun newContext(c: SmbCredentials): CIFSContext {
            val props = Properties().apply {
                setProperty("jcifs.smb.client.minVersion", "SMB1")
                setProperty("jcifs.smb.client.maxVersion", "SMB311")
                // Name lookup: DNS first, then NetBIOS, so both "nas.local" and "NAS" resolve.
                setProperty("jcifs.resolveOrder", "DNS,BCAST")
                // Very old devices have SMB on the NetBIOS port only.
                setProperty("jcifs.smb.client.port139.enabled", "true")
                setProperty("jcifs.smb.client.responseTimeout", "15000")
                setProperty("jcifs.smb.client.connTimeout", "8000")
                setProperty("jcifs.smb.client.rcv_buf_size", "1048576")
                setProperty("jcifs.smb.client.snd_buf_size", "1048576")
                // A guest session has no key to sign with, and the library then refuses to ask the
                // server for its list of shares. With a login the signature stays obligatory.
                if (c.isGuest) setProperty("jcifs.smb.client.ipcSigningEnforced", "false")
            }
            val base = BaseContext(PropertyConfiguration(props))
            // jcifs registers every context as a shutdown hook, which would keep a dropped context
            // in memory for the life of the process. Android kills the process without running hooks.
            Runtime.getRuntime().removeShutdownHook(base)
            return if (c.isGuest) base.withGuestCrendentials()
            else base.withCredentials(NtlmPasswordAuthenticator(c.domain, c.user, c.password))
        }
    }
}
