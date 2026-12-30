package com.teleteh.xplayer2.ui.mediaserver

import com.teleteh.xplayer2.R
import com.teleteh.xplayer2.data.mediaserver.ServerKind
import com.teleteh.xplayer2.ui.util.CardRow

/**
 * The mark of a server in a list. Jellyfin and Emby allow their icons for this (see
 * data/mediaserver/NOTICE.md). Plex asks for written permission, so its servers get a plain sign and
 * their name.
 */
internal fun CardRow.serverIcon(kind: ServerKind) = when (kind) {
    ServerKind.JELLYFIN -> icon(R.drawable.ic_server_jellyfin)
    ServerKind.EMBY -> icon(R.drawable.ic_server_emby)
    ServerKind.PLEX -> icon(R.drawable.ic_media_server_24, R.drawable.bg_tile_network, R.color.source_network)
}
