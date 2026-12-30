package com.teleteh.xplayer2.ui.network

import android.net.Uri
import android.text.TextUtils
import android.text.format.DateUtils
import android.text.format.Formatter
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import coil3.dispose
import coil3.load
import coil3.request.crossfade
import com.google.android.material.button.MaterialButton
import com.teleteh.xplayer2.R
import com.teleteh.xplayer2.data.network.FtpAddress
import com.teleteh.xplayer2.data.network.NetworkItem
import com.teleteh.xplayer2.data.network.WebSourceType
import com.teleteh.xplayer2.ui.mediaserver.serverIcon
import com.teleteh.xplayer2.ui.util.CardPosition
import com.teleteh.xplayer2.ui.util.CardRow

internal class NetworkAdapter(
    private val onClick: (NetworkItem) -> Unit,
    /** The long press of a row that can be removed: its menu. */
    private val onMenu: (NetworkItem) -> Unit,
    /** The button of such a row: removes at once, with a way back. */
    private val onRemove: (NetworkItem) -> Unit,
    private val onAddFolder: () -> Unit,
) : ListAdapter<NetworkRow, RecyclerView.ViewHolder>(DIFF) {

    companion object {
        /** A share, a remembered web source, or a found server with a saved login to forget. */
        fun isDeletable(item: NetworkItem): Boolean = when (item) {
            is NetworkItem.SmbShare, is NetworkItem.WebSource -> true
            is NetworkItem.SmbServer -> item.hasLogin
            is NetworkItem.MediaServer -> item.signedIn
            else -> false
        }

        private const val LARGE_FONT = 1.15f

        private val AUDIO_EXT = setOf("mp3", "flac", "m4a", "aac", "ogg", "opus", "wav")

        private val DIFF = object : DiffUtil.ItemCallback<NetworkRow>() {
            override fun areItemsTheSame(oldItem: NetworkRow, newItem: NetworkRow): Boolean = when {
                oldItem is NetworkRow.Header && newItem is NetworkRow.Header -> oldItem.title == newItem.title
                oldItem is NetworkRow.Note && newItem is NetworkRow.Note -> true
                oldItem is NetworkRow.AddFolder && newItem is NetworkRow.AddFolder -> true
                oldItem is NetworkRow.Source && newItem is NetworkRow.Source -> same(oldItem.item, newItem.item)
                else -> false
            }

            override fun areContentsTheSame(oldItem: NetworkRow, newItem: NetworkRow): Boolean =
                oldItem == newItem
        }

        /** The same source or entry, whatever has been learnt about it since. */
        private fun same(oldItem: NetworkItem, newItem: NetworkItem): Boolean = when {
            oldItem is NetworkItem.SmbShare && newItem is NetworkItem.SmbShare -> oldItem.name == newItem.name
            oldItem is NetworkItem.SmbServer && newItem is NetworkItem.SmbServer ->
                oldItem.host == newItem.host && oldItem.network == newItem.network
            oldItem is NetworkItem.MediaServer && newItem is NetworkItem.MediaServer ->
                oldItem.server.id == newItem.server.id && oldItem.signedIn == newItem.signedIn
            oldItem is NetworkItem.DlnaDevice && newItem is NetworkItem.DlnaDevice ->
                oldItem.usn == newItem.usn && oldItem.location == newItem.location
            oldItem is NetworkItem.DlnaContainer && newItem is NetworkItem.DlnaContainer ->
                oldItem.id == newItem.id && oldItem.controlUrl == newItem.controlUrl
            oldItem is NetworkItem.DlnaMedia && newItem is NetworkItem.DlnaMedia -> oldItem.url == newItem.url
            oldItem is NetworkItem.DlnaUp && newItem is NetworkItem.DlnaUp -> true
            oldItem is NetworkItem.SmbUp && newItem is NetworkItem.SmbUp -> true
            oldItem is NetworkItem.SmbEntryItem && newItem is NetworkItem.SmbEntryItem -> oldItem.uri == newItem.uri
            oldItem is NetworkItem.WebSource && newItem is NetworkItem.WebSource -> oldItem.url == newItem.url
            else -> false
        }
    }

    /** The place of [item]'s row, or -1. */
    fun positionOf(item: NetworkItem): Int =
        currentList.indexOfFirst { it is NetworkRow.Source && it.item == item }

    fun itemAt(position: Int): NetworkItem? = (currentList.getOrNull(position) as? NetworkRow.Source)?.item

    override fun getItemViewType(position: Int): Int = when (getItem(position)) {
        is NetworkRow.Header -> R.layout.item_section_header
        is NetworkRow.Note -> R.layout.item_section_note
        is NetworkRow.Source, is NetworkRow.AddFolder -> R.layout.item_card_row
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val view = LayoutInflater.from(parent.context).inflate(viewType, parent, false)
        return when (viewType) {
            R.layout.item_card_row -> SourceHolder(view)
            else -> TextHolder(view)
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val row = getItem(position)) {
            is NetworkRow.Header -> {
                holder.itemView.findViewById<TextView>(R.id.tvHeader).setText(row.title)
                val searching = if (row.searching) View.VISIBLE else View.GONE
                holder.itemView.findViewById<View>(R.id.spinner).visibility = searching
                holder.itemView.findViewById<View>(R.id.tvSearching).visibility = searching
            }
            is NetworkRow.Note -> (holder.itemView as TextView).setText(row.text)
            is NetworkRow.Source -> (holder as SourceHolder).bind(row)
            is NetworkRow.AddFolder -> (holder as SourceHolder).bindAdd(row.place)
        }
    }

    private class TextHolder(view: View) : RecyclerView.ViewHolder(view)

    private inner class SourceHolder(view: View) : RecyclerView.ViewHolder(view) {
        private val row = CardRow(view)
        private var current: NetworkItem? = null
        /** A long press has asked; the finger lifted after it is not a tap. */
        private var asked = false

        init {
            view.setOnClickListener { current?.let(onClick) ?: onAddFolder() }
            view.setOnLongClickListener {
                val item = current?.takeIf(::isDeletable)
                asked = item != null
                item?.let(onMenu)
                asked
            }
            row.takeFocusOnTap(onDown = { asked = false }) {
                val was = asked
                asked = false
                was
            }
            row.remove.setOnClickListener { current?.takeIf(::isDeletable)?.let(onRemove) }
            // Trying again is what a click on the row does.
            row.retry.setOnClickListener { current?.let(onClick) }
            val retry = row.retry as MaterialButton
            retry.contentDescription = view.context.getString(R.string.network_retry)
            // At a large font the word leaves no room for what is wrong: the arrow says it then.
            if (view.resources.configuration.fontScale > LARGE_FONT) {
                retry.text = null
                retry.setIconResource(R.drawable.ic_refresh_24)
                retry.iconTint = row.tintList(R.color.brand_accent)
                retry.iconPadding = 0
                retry.iconGravity = MaterialButton.ICON_GRAVITY_TEXT_START
                val side = (12 * view.resources.displayMetrics.density).toInt()
                retry.setPadding(side, retry.paddingTop, side, retry.paddingBottom)
            }
        }

        fun bindAdd(place: CardPosition) {
            current = null
            asked = false
            row.icon.dispose()
            row.place(place)
            row.icon(R.drawable.ic_add_24, tint = R.color.brand_accent)
            row.title.setText(R.string.network_add_folder)
            row.title.setTextColor(row.color(R.color.brand_accent))
            row.subtitle.visibility = View.GONE
            row.spinner.visibility = View.GONE
            row.retry.visibility = View.GONE
            row.remove.visibility = View.GONE
        }

        fun bind(source: NetworkRow.Source) {
            val item = source.item
            current = item
            asked = false
            // A recycled row may still be loading a DLNA device's icon, which would land on this one.
            row.icon.dispose()
            row.place(source.place)
            row.title.setTextColor(row.color(R.color.rc_on_surface))
            row.subtitle.visibility = View.VISIBLE

            val failed = source.state == RowState.UNREACHABLE || source.state == RowState.FAILED
            describe(item, failed)
            when (source.state) {
                RowState.IDLE -> row.subtitle.setTextColor(row.color(R.color.rc_secondary))
                RowState.CONNECTING -> {
                    row.subtitle.setText(R.string.network_connecting)
                    row.subtitle.setTextColor(row.color(R.color.brand_accent))
                }
                RowState.UNREACHABLE, RowState.FAILED -> {
                    row.subtitle.setText(
                        if (source.state == RowState.UNREACHABLE) R.string.playback_server_unavailable
                        else R.string.network_folder_failed
                    )
                    row.subtitle.setTextColor(row.color(R.color.rc_danger))
                }
            }
            // An address stays on one line, cut in the middle: wrapped, it breaks inside a word.
            val address = item is NetworkItem.SmbShare && source.state == RowState.IDLE
            // What is wrong with a source is never cut off.
            row.subtitle.maxLines = when {
                failed -> Int.MAX_VALUE
                address -> 1
                else -> 2
            }
            row.subtitle.ellipsize = if (address) TextUtils.TruncateAt.MIDDLE else TextUtils.TruncateAt.END
            row.spinner.visibility = if (source.state == RowState.CONNECTING) View.VISIBLE else View.GONE
            // "Retry" takes the place of the remove button: both do not fit beside the text on a
            // narrow phone.
            val removable = isDeletable(item) && source.state == RowState.IDLE
            // A button that goes away with the remote on it hands the remote back to its row.
            if ((!failed && row.retry.isFocused) || (!removable && row.remove.isFocused)) row.view.requestFocus()
            row.retry.visibility = if (failed) View.VISIBLE else View.GONE
            row.remove.visibility = if (removable) View.VISIBLE else View.GONE
            // A found server stays where it is: only its saved login goes, so no trash for it.
            val logOut = item is NetworkItem.SmbServer || item is NetworkItem.MediaServer
            row.remove.setImageResource(if (logOut) R.drawable.ic_logout_24 else R.drawable.ic_delete_24)
            row.remove.imageTintList = row.tintList(if (logOut) R.color.rc_secondary else R.color.rc_danger)
            row.remove.contentDescription = itemView.context.getString(
                when {
                    item is NetworkItem.MediaServer -> R.string.media_server_sign_out_name
                    logOut -> R.string.smb_login_remove_name
                    else -> R.string.source_remove_name
                },
                row.title.text
            )
        }

        /** Name, second line and icon. A source that did not open has a red icon. */
        private fun describe(item: NetworkItem, failed: Boolean) {
            val context = itemView.context
            fun tile(picture: Int, tile: Int, tint: Int) = if (failed) {
                row.icon(picture, R.drawable.bg_tile_danger, R.color.rc_danger)
            } else {
                row.icon(picture, tile, tint)
            }

            fun folder() = tile(R.drawable.ic_folder_24, R.drawable.bg_tile_accent, R.color.brand_accent)
            fun server(picture: Int) = tile(picture, R.drawable.bg_tile_network, R.color.source_network)
            fun quiet(picture: Int) = tile(picture, R.drawable.bg_tile_muted, R.color.rc_secondary)

            when (item) {
                is NetworkItem.SmbShare -> {
                    row.title.text = item.name
                    row.subtitle.text = smbPlace(item.uri)
                    folder()
                }

                is NetworkItem.SmbServer -> {
                    row.title.text = item.name
                    row.subtitle.text = context.getString(R.string.smb_server_subtitle, smbPlace(item.uri))
                    server(R.drawable.ic_server_24)
                }

                is NetworkItem.MediaServer -> {
                    row.title.text = item.server.name
                    row.subtitle.text = listOf(item.server.kind.title, item.userName)
                        .filter { it.isNotEmpty() }.joinToString(" · ")
                    // The server's own mark keeps its colors; a failure is told by the line under the name.
                    row.serverIcon(item.server.kind)
                }

                is NetworkItem.DlnaDevice -> {
                    row.title.text = item.friendlyName.ifBlank { context.getString(R.string.dlna_device_fallback) }
                    row.subtitle.setText(R.string.network_media_server)
                    server(R.drawable.ic_media_server_24)
                    val iconUrl = item.iconUrl
                    if (!failed && !iconUrl.isNullOrBlank()) {
                        // The server's own icon keeps its colors; ours stays if that one won't load.
                        row.icon.load(iconUrl) {
                            crossfade(true)
                            listener(
                                onSuccess = { _, _ -> row.icon.imageTintList = null },
                                onError = { _, _ -> server(R.drawable.ic_media_server_24) },
                            )
                        }
                    }
                }

                is NetworkItem.SmbUp, is NetworkItem.DlnaUp -> {
                    row.title.text = if (item is NetworkItem.DlnaUp) {
                        item.folder.ifBlank { context.getString(R.string.dlna_device_fallback) }
                    } else (item as NetworkItem.SmbUp).folder
                    row.subtitle.setText(R.string.dlna_up_subtitle)
                    quiet(R.drawable.ic_arrow_up_24)
                }

                is NetworkItem.SmbEntryItem -> {
                    row.title.text = item.title
                    if (item.isDirectory) {
                        row.subtitle.setText(R.string.dlna_folder_subtitle)
                        folder()
                    } else {
                        row.subtitle.text = Formatter.formatShortFileSize(context, item.size)
                        val audio = item.title.substringAfterLast('.', "").lowercase() in AUDIO_EXT
                        quiet(if (audio) R.drawable.ic_audio_24 else R.drawable.ic_video_24)
                    }
                }

                is NetworkItem.DlnaContainer -> {
                    row.title.text = item.title
                    row.subtitle.setText(R.string.dlna_folder_subtitle)
                    folder()
                }

                is NetworkItem.DlnaMedia -> {
                    row.title.text = item.title
                    val details = mediaDetails(
                        item.durationMs?.let { DateUtils.formatElapsedTime(it / 1000) },
                        item.size?.let { Formatter.formatShortFileSize(context, it) },
                    )
                    row.subtitle.text = details
                    if (details.isEmpty()) row.subtitle.visibility = View.GONE
                    val audio = item.mime.orEmpty().startsWith("audio")
                    val picture = if (audio) R.drawable.ic_audio_24 else R.drawable.ic_video_24
                    quiet(picture)
                    // A server that numbers its library anew gives an old address to another film: the
                    // picture is remembered under the film as well.
                    item.artUrl?.let {
                        row.cover(it, key = "$it ${item.title} ${item.size}", otherwise = { quiet(picture) })
                    }
                }

                is NetworkItem.WebSource -> {
                    row.title.text = item.title
                    val (name, logo) = when (item.type) {
                        WebSourceType.YADISK_FOLDER -> R.string.source_yadisk to R.drawable.ic_source_yadisk
                        WebSourceType.MAILRU_FOLDER -> R.string.source_mailru to R.drawable.ic_source_mailru
                        WebSourceType.VK_PLAYLIST, WebSourceType.VK_GROUP -> R.string.source_vk to R.drawable.ic_source_vk
                    }
                    row.subtitle.setText(name)
                    // The logos are self-contained: no tile under them.
                    row.icon(logo)
                }
            }
        }

        private fun smbPlace(address: String): String = FtpAddress.parse(address)?.let { ftp ->
            val port = if (ftp.port != FtpAddress.PORT) ":${ftp.port}" else ""
            val folder = ftp.path.firstOrNull()
                ?.let { "/" + FtpAddress.display(it, java.util.Locale.getDefault().toLanguageTag()) }
                .orEmpty()
            "FTP · ${ftp.host}$port$folder"
        } ?: try {
            val u = Uri.parse(address)
            val host = u.host ?: address
            val port = if (u.port != -1) ":${u.port}" else ""
            val share = u.pathSegments.firstOrNull()?.let { "/$it" } ?: ""
            "$host$port$share"
        } catch (_: Exception) {
            address
        }
    }
}

/** The second line of a film or a song on a media server: how long it is and how big. */
internal fun mediaDetails(duration: String?, size: String?): String =
    listOfNotNull(duration, size).joinToString(" · ")
