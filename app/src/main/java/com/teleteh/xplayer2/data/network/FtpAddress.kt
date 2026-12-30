package com.teleteh.xplayer2.data.network

import com.teleteh.xplayer2.data.TextCharset
import java.io.ByteArrayOutputStream

/**
 * An `ftp://` address taken apart. A server names its files in bytes of an encoding it need not
 * tell, and only the same bytes open them again: each is kept here as one char (ISO-8859-1), and
 * escaped in the address.
 *
 * [path] has no slash at the start or the end; [user] is there only when the address carried one.
 */
data class FtpAddress(
    val host: String,
    val port: Int,
    val path: List<String>,
    val user: String? = null,
    val password: String = "",
) {
    /** The address without a login, as the app keeps it and hands it on. */
    fun uri(folder: Boolean = false): String {
        val out = StringBuilder("ftp://").append(authority())
        for (name in path) out.append('/').append(escape(name))
        if (folder || path.isEmpty()) out.append('/')
        return out.toString()
    }

    private fun authority(): String {
        val name = if (':' in host) "[$host]" else host
        return if (port == PORT) name else "$name:$port"
    }

    /** What a login is saved under. Apart from the logins of SMB on the same machine. */
    val key: String get() = "ftp://${authority().lowercase()}"

    fun child(name: String) = copy(path = path + name)
    fun parent() = copy(path = path.dropLast(1))

    /** The path as the server is told it, from its login folder. */
    val serverPath: String get() = path.joinToString("/")

    companion object {
        const val PORT = 21

        /** The address typed or kept as [text], or null when it is none. */
        fun parse(text: String): FtpAddress? {
            if (!text.startsWith("ftp://", ignoreCase = true)) return null
            val rest = text.substring(6)
            val authority = rest.substringBefore('/')
            val login = if ('@' in authority) authority.substringBeforeLast('@') else null
            val server = authority.substringAfterLast('@')
            val host: String
            val port: String
            if (server.startsWith("[")) {
                host = server.substring(1).substringBefore(']')
                port = server.substringAfter(']', "").removePrefix(":")
            } else {
                host = server.substringBefore(':')
                port = server.substringAfter(':', "")
            }
            if (host.isEmpty() || host.any { it.isWhitespace() }) return null
            val number = if (port.isEmpty()) PORT else port.toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
            val path = rest.substringAfter('/', "").split('/').filter { it.isNotEmpty() }.map(::unescape)
            val user = login?.substringBefore(':')?.let { typed(unescape(it)) }
            val password = login?.substringAfter(':', "")?.let { typed(unescape(it)) }.orEmpty()
            // A line break would end the command to the server and start another.
            if ((path + listOfNotNull(user, password)).any { part -> part.any { it == '\r' || it == '\n' || it == '\u0000' } }) {
                return null
            }
            // ".." walks out of the folder that the address shows.
            if (path.any { it == "." || it == ".." }) return null
            return FtpAddress(host, number, path, user?.ifEmpty { null }, password)
        }

        /** A name of the server as people read it. */
        fun display(name: String, language: String): String =
            TextCharset.decode(name.toByteArray(Charsets.ISO_8859_1), language)

        /** Text that was typed, to the bytes a server of today takes it in. */
        private fun typed(bytes: String) = String(bytes.toByteArray(Charsets.ISO_8859_1), Charsets.UTF_8)

        /** Escapes back to bytes. Letters typed as they are, not escaped, go as their UTF-8. */
        private fun unescape(text: String): String {
            val out = ByteArrayOutputStream()
            var i = 0
            while (i < text.length) {
                val c = text[i]
                val code = if (c == '%' && i + 2 < text.length) {
                    val high = Character.digit(text[i + 1], 16)
                    val low = Character.digit(text[i + 2], 16)
                    if (high < 0 || low < 0) -1 else high * 16 + low
                } else -1
                if (code >= 0) {
                    out.write(code)
                    i += 3
                } else {
                    val end = i + Character.charCount(text.codePointAt(i))
                    out.write(text.substring(i, end).toByteArray(Charsets.UTF_8))
                    i = end
                }
            }
            return String(out.toByteArray(), Charsets.ISO_8859_1)
        }

        /** Escapes a name kept byte per char. */
        private fun escape(name: String): String {
            val out = StringBuilder()
            for (c in name) {
                if (c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c in "-._~()!'*,;&=+$@") out.append(c)
                else out.append('%').append(HEX[c.code shr 4 and 15]).append(HEX[c.code and 15])
            }
            return out.toString()
        }

        private const val HEX = "0123456789ABCDEF"
    }
}
