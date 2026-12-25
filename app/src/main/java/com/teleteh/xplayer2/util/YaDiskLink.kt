package com.teleteh.xplayer2.util

import java.net.URLDecoder
import java.net.URLEncoder

/**
 * A public link of Yandex Disk, taken apart. Inside a shared folder everything has the address
 * `https://disk.yandex.ru/d/<key>/<path>`, as the site shows it, but the API wants the [share] and
 * the [path] apart. The path is null for a link to the share itself, which is kept as it was given.
 */
internal data class YaDiskLink(val share: String, val path: String?) {

    companion object {
        private val IN_FOLDER = Regex("^(https?://[^/?#]+/d/[^/?#]+)(/[^?#]*)?(?:[?#].*)?$", RegexOption.IGNORE_CASE)

        fun parse(url: String): YaDiskLink {
            val (share, encoded) = IN_FOLDER.find(url)?.destructured ?: return YaDiskLink(url, null)
            val path = encoded.trimEnd('/')
            return if (path.isEmpty()) YaDiskLink(url, null) else YaDiskLink(share, decode(path))
        }

        /**
         * The lasting address of the file at [path] in the shared folder that [link] leads to or
         * into. Null if [link] is not of the kind that has such addresses.
         */
        fun toFile(link: String, path: String): String? {
            val share = IN_FOLDER.find(link)?.groupValues?.get(1) ?: return null
            val names = path.split('/').filter { it.isNotEmpty() }
            if (names.isEmpty()) return null
            return names.joinToString("/", prefix = "$share/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") }
        }

        /**
         * [link] to a file as the history has it: a file in a shared folder gets the address that
         * [toFile] gives, however a browser wrote it.
         */
        fun lasting(link: String): String = parse(link).path?.let { toFile(link, it) } ?: link

        // A plus is a plus in a path. What is not encoded at all is taken as it is.
        private fun decode(path: String): String = try {
            URLDecoder.decode(path.replace("+", "%2B"), "UTF-8")
        } catch (_: IllegalArgumentException) {
            path
        }
    }
}
