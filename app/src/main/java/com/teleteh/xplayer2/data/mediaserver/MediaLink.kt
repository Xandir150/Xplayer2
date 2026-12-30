package com.teleteh.xplayer2.data.mediaserver

import android.net.Uri

/**
 * `xpmedia://<server>/<item>`: a film on a signed-in server. It is what the history keeps and what
 * the player is given; the server's address and token are looked up when it is played.
 */
object MediaLink {
    const val SCHEME = "xpmedia"

    fun of(serverId: String, itemId: String): Uri =
        Uri.Builder().scheme(SCHEME).authority(serverId).appendPath(itemId).build()

    fun isOurs(uri: Uri?): Boolean = uri?.scheme.equals(SCHEME, ignoreCase = true)

    fun serverId(uri: Uri): String? = uri.authority?.takeIf { isOurs(uri) && it.isNotEmpty() }

    fun itemId(uri: Uri): String? = uri.pathSegments.singleOrNull()?.takeIf { isOurs(uri) && it.isNotEmpty() }
}
