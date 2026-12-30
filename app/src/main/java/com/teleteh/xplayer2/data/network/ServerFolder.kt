package com.teleteh.xplayer2.data.network

import android.content.Context
import android.net.Uri

/**
 * The folder a film of a file server lies in. [names] are as the server has them, [film] is the
 * film's own among them.
 */
class ServerFolder(
    val film: String,
    val names: List<String>,
    private val address: (name: String) -> String,
    private val title: (name: String) -> String,
) {
    fun address(name: String): String = address.invoke(name)

    /** A name as people read it. */
    fun title(name: String): String = title.invoke(name)

    companion object {
        fun has(film: Uri): Boolean = film.scheme.equals("smb", true) || film.scheme.equals("ftp", true)

        /** Asks the server: not for the main thread. Null for a film that is not on a file server. */
        fun of(context: Context, film: Uri): ServerFolder? {
            if (!has(film)) return null
            val uri = film.toString()
            if (film.scheme.equals("ftp", true)) {
                val at = FtpAddress.parse(uri) ?: return null
                val own = at.path.lastOrNull() ?: return null
                val language = context.resources.configuration.locales[0].toLanguageTag()
                return ServerFolder(
                    own, FtpClient(context).namesBeside(uri),
                    address = { at.parent().child(it).uri() },
                    title = { FtpAddress.display(it, language) },
                )
            }
            return ServerFolder(
                uri.substringAfterLast('/'), SmbClient(context).namesBeside(uri),
                address = { SmbClient.beside(uri, it) },
                title = { it },
            )
        }
    }
}
