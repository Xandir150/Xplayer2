package com.teleteh.xplayer2.data.network

import com.teleteh.xplayer2.data.mediaserver.FoundServer

sealed class NetworkItem {
    data class SmbShare(
        val name: String,
        val uri: String
    ) : NetworkItem()

    /**
     * An SMB server found on the local network; opening it lists its shares. [hasLogin]: a login is
     * saved for it and for no saved share, so this row is where it can be forgotten. [network] is the
     * [Lan.key] of the network it was found on: elsewhere the same address is another machine.
     */
    data class SmbServer(
        val name: String,
        val host: String,
        val port: Int,
        val network: String = "",
        val hasLogin: Boolean = false
    ) : NetworkItem() {
        val uri: String get() = if (port == 445) "smb://$host/" else "smb://$host:$port/"
    }

    /**
     * A Jellyfin, Emby or Plex server: signed in to, or found on the network and waiting for that.
     * [userName] is who is signed in.
     */
    data class MediaServer(
        val server: FoundServer,
        val signedIn: Boolean,
        val userName: String = "",
    ) : NetworkItem()

    /** A folder or file inside an SMB share being browsed. */
    data class SmbEntryItem(
        val title: String,
        val uri: String,
        val isDirectory: Boolean,
        val size: Long
    ) : NetworkItem()

    /** Row that goes one level up while browsing an SMB share. */
    data class SmbUp(val folder: String) : NetworkItem()

    data class DlnaDevice(
        val friendlyName: String,
        val location: String,
        val usn: String?,
        val iconUrl: String?
    ) : NetworkItem()

    /** Row that goes one level up in a media server, and names the folder left, at the top the server. */
    data class DlnaUp(val folder: String) : NetworkItem()

    // PC Link used to have a static row here, pinned to the top of the Sources list. It has its
    // own tab now (`com.teleteh.xplayer2.ui.pclink.PcMirrorFragment`), which is both the way into
    // the pairing screen and the remote for a running session — so this list is media sources
    // again, and PC Link has one entrance instead of two.

    data class DlnaContainer(
        val title: String,
        val id: String,
        val parentId: String?,
        val deviceLocation: String,
        val controlUrl: String
    ) : NetworkItem()

    data class DlnaMedia(
        val title: String,
        val url: String,
        val mime: String?,
        val deviceLocation: String,
        val controlUrl: String,
        /** The server's own poster or thumbnail, when it names one. */
        val artUrl: String? = null,
        val size: Long? = null,
        val durationMs: Long? = null,
    ) : NetworkItem()

    /**
     * A remembered network container (a folder or a video list — never a single video). Persisted
     * by [WebSourceStore] and shown as a tappable row in the Sources tab so it's there next time.
     * [url] is the original link the user opened/shared; routing is by [type].
     */
    data class WebSource(
        val type: WebSourceType,
        val title: String,
        val url: String
    ) : NetworkItem()
}

/** The kinds of container we remember. Single videos are NOT remembered (Recent covers those). */
enum class WebSourceType { YADISK_FOLDER, MAILRU_FOLDER, VK_PLAYLIST, VK_GROUP }
