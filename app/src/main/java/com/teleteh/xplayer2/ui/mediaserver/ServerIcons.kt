package com.teleteh.xplayer2.ui.mediaserver

import com.teleteh.xplayer2.R
import com.teleteh.xplayer2.data.mediaserver.ServerKind
import com.teleteh.xplayer2.ui.util.CardRow

/**
 * The mark of a server in a list, in its own colors and with no tile behind it. The terms of each
 * are in data/mediaserver/NOTICE.md.
 */
internal fun CardRow.serverIcon(kind: ServerKind) = when (kind) {
    ServerKind.JELLYFIN -> icon(R.drawable.ic_server_jellyfin)
    ServerKind.EMBY -> icon(R.drawable.ic_server_emby)
    ServerKind.PLEX -> icon(R.drawable.ic_server_plex)
}
