package com.teleteh.xplayer2.ui.network

import androidx.annotation.StringRes
import com.teleteh.xplayer2.R
import com.teleteh.xplayer2.data.network.FtpAddress
import com.teleteh.xplayer2.data.network.NetworkItem
import com.teleteh.xplayer2.data.network.ServerUnreachableException
import com.teleteh.xplayer2.ui.util.CardPosition

/** How a source or a folder answers to being opened. */
internal enum class RowState { IDLE, CONNECTING, UNREACHABLE, FAILED }

/** A line of the Network list. */
internal sealed class NetworkRow {
    data class Header(@StringRes val title: Int, val searching: Boolean = false) : NetworkRow()
    /** Why a section is empty. */
    data class Note(@StringRes val text: Int) : NetworkRow()
    data class Source(
        val item: NetworkItem,
        val place: CardPosition,
        val state: RowState = RowState.IDLE,
    ) : NetworkRow()
    data class AddFolder(val place: CardPosition) : NetworkRow()
}

/** The first screen: what the user saved, and what else there is (found nearby, links). */
internal data class NetworkSections(val mine: List<NetworkRow>, val others: List<NetworkRow>)

/**
 * Sorts the sources into their sections. [items] are the saved shares, the servers found on the
 * network and the saved links; [searching] is whether the search for servers still goes on, and
 * [allowed] whether the system lets us search at all.
 */
internal fun sourceSections(
    items: List<NetworkItem>,
    searching: Boolean,
    allowed: Boolean,
    state: (NetworkItem) -> RowState = { RowState.IDLE },
): NetworkSections {
    fun card(sources: List<NetworkItem>, extra: Int = 0) = sources.mapIndexed { i, item ->
        NetworkRow.Source(item, CardPosition.of(i, sources.size + extra), state(item))
    }

    // What the user has connected: the saved folders, then the media servers signed in to.
    val saved = items.filterIsInstance<NetworkItem.SmbShare>() +
        items.filter { it is NetworkItem.MediaServer && it.signedIn }
    val mine = buildList {
        add(NetworkRow.Header(R.string.network_my_folders))
        addAll(card(saved, extra = 1))
        add(NetworkRow.AddFolder(CardPosition.of(saved.size, saved.size + 1)))
    }

    // Media servers lead what was found: they have films with covers and remember where one stopped.
    val found = items.filter { it is NetworkItem.MediaServer && !it.signedIn } +
        items.filter { it is NetworkItem.SmbServer || it is NetworkItem.DlnaDevice }
    val links = items.filterIsInstance<NetworkItem.WebSource>()
    val others = buildList {
        add(NetworkRow.Header(R.string.network_found_nearby, searching = searching && allowed))
        addAll(card(found))
        if (found.isEmpty() && !searching && allowed) add(NetworkRow.Note(R.string.network_nothing_found))
        if (!allowed) add(NetworkRow.Note(R.string.network_not_allowed))
        if (links.isNotEmpty()) {
            add(NetworkRow.Header(R.string.network_links))
            addAll(card(links))
        }
    }
    return NetworkSections(mine, others)
}

/** A folder of a share or of a media server: one card, and a word if there is only the way back in it. */
internal fun folderRows(
    items: List<NetworkItem>,
    state: (NetworkItem) -> RowState = { RowState.IDLE },
): List<NetworkRow> = buildList {
    items.mapIndexedTo(this) { i, item -> NetworkRow.Source(item, CardPosition.of(i, items.size), state(item)) }
    if (items.all { it is NetworkItem.SmbUp || it is NetworkItem.DlnaUp }) add(NetworkRow.Note(R.string.folder_empty))
}

/** The name of the folder at [address], as the "up" row of a network drive shows it. */
internal fun folderName(address: String): String {
    FtpAddress.parse(address)?.let { ftp ->
        return ftp.path.lastOrNull()?.let { FtpAddress.display(it, java.util.Locale.getDefault().toLanguageTag()) }
            ?: ftp.host
    }
    val path = address.substringAfter("://").trimEnd('/')
    // With no folder in it, what is left is the server, which may carry a login before its name.
    return if ('/' in path) path.substringAfterLast('/') else path.substringAfterLast('@')
}

/** Whether nothing answered, as opposed to a server that answered and refused. */
internal fun isUnreachable(error: Throwable): Boolean =
    generateSequence(error) { e -> e.cause?.takeIf { it !== e } }.take(8).any {
        it is java.net.SocketException || it is java.net.UnknownHostException ||
            it is java.io.InterruptedIOException || it is jcifs.util.transport.TransportException ||
            it is ServerUnreachableException
    }
