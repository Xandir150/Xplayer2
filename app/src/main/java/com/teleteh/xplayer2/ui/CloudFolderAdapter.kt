package com.teleteh.xplayer2.ui

import android.annotation.SuppressLint
import android.text.format.Formatter
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import coil3.dispose
import com.teleteh.xplayer2.R
import com.teleteh.xplayer2.ui.util.CardPosition
import com.teleteh.xplayer2.ui.util.CardRow

/** A line of a shared cloud folder. [size] is in bytes, 0 if not known. */
internal data class CloudEntry(val name: String, val isFolder: Boolean, val size: Long, val picture: String? = null)

/**
 * The folders and videos of a shared cloud folder in one card. [describe] says how an entry of the
 * service looks; [onFiltered] is told whether a search has left nothing of a folder that has files.
 */
internal class CloudFolderAdapter<T>(
    private val describe: (T) -> CloudEntry,
    private val onFiltered: (nothingLeft: Boolean) -> Unit,
    private val onClick: (T) -> Unit,
) : RecyclerView.Adapter<CloudFolderAdapter.Holder>() {
    private var all = emptyList<T>()
    private var shown = emptyList<T>()
    private var query = ""

    class Holder(view: View) : RecyclerView.ViewHolder(view) {
        internal val row = CardRow(view)
    }

    fun submit(list: List<T>) {
        all = list.toList()
        applyFilter()
    }

    fun filter(text: String) {
        query = text.trim()
        applyFilter()
    }

    @SuppressLint("NotifyDataSetChanged")
    private fun applyFilter() {
        shown = if (query.isEmpty()) all else all.filter { describe(it).name.contains(query, ignoreCase = true) }
        notifyDataSetChanged()
        // Also after loading: the search may have been typed before the files were there.
        if (all.isNotEmpty()) onFiltered(shown.isEmpty())
    }

    override fun getItemCount() = shown.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        Holder(LayoutInflater.from(parent.context).inflate(R.layout.item_card_row, parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val item = shown[position]
        val entry = describe(item)
        val row = holder.row
        // A recycled row may still be loading another film's picture.
        row.icon.dispose()
        row.place(CardPosition.of(position, shown.size))
        row.title.text = entry.name
        if (entry.isFolder) {
            row.icon(R.drawable.ic_folder_24, R.drawable.bg_tile_accent, R.color.brand_accent)
            row.subtitle.setText(R.string.dlna_folder_subtitle)
            row.subtitle.visibility = View.VISIBLE
        } else {
            fun plain() = row.icon(R.drawable.ic_video_24, R.drawable.bg_tile_muted, R.color.rc_secondary)
            plain()
            entry.picture?.let { row.cover(it, key = it, otherwise = ::plain) }
            // Empty and not only hidden: the menu in the glasses reads the text.
            row.subtitle.text = if (entry.size > 0) Formatter.formatShortFileSize(row.view.context, entry.size) else ""
            row.subtitle.visibility = if (entry.size > 0) View.VISIBLE else View.GONE
        }
        row.view.setOnClickListener { onClick(item) }
    }
}
