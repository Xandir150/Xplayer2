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

/**
 * The folders and videos of a shared cloud folder in one card. [onFiltered] is told whether a search
 * has left nothing of a folder that has files.
 */
internal class CloudFolderAdapter(
    private val onFiltered: (nothingLeft: Boolean) -> Unit,
    private val onClick: (CloudItem) -> Unit,
) : RecyclerView.Adapter<CloudFolderAdapter.Holder>() {
    private var all = emptyList<CloudItem>()
    private var shown = emptyList<CloudItem>()
    private var query = ""

    class Holder(view: View) : RecyclerView.ViewHolder(view) {
        internal val row = CardRow(view)
    }

    fun submit(list: List<CloudItem>) {
        all = list.toList()
        applyFilter()
    }

    fun filter(text: String) {
        query = text.trim()
        applyFilter()
    }

    @SuppressLint("NotifyDataSetChanged")
    private fun applyFilter() {
        shown = if (query.isEmpty()) all else all.filter { it.name.contains(query, ignoreCase = true) }
        notifyDataSetChanged()
        // Also after loading: the search may have been typed before the files were there.
        if (all.isNotEmpty()) onFiltered(shown.isEmpty())
    }

    override fun getItemCount() = shown.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        Holder(LayoutInflater.from(parent.context).inflate(R.layout.item_card_row, parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val item = shown[position]
        val row = holder.row
        // A recycled row may still be loading another film's picture.
        row.icon.dispose()
        row.place(CardPosition.of(position, shown.size))
        row.title.text = item.name
        when (item) {
            is CloudItem.Folder -> {
                row.icon(R.drawable.ic_folder_24, R.drawable.bg_tile_accent, R.color.brand_accent)
                row.subtitle.setText(R.string.dlna_folder_subtitle)
                row.subtitle.visibility = View.VISIBLE
            }
            is CloudItem.Video -> {
                fun plain() = row.icon(R.drawable.ic_video_24, R.drawable.bg_tile_muted, R.color.rc_secondary)
                plain()
                item.picture?.let { row.cover(it, key = it, otherwise = ::plain) }
                // Empty and not only hidden: the menu in the glasses reads the text.
                row.subtitle.text =
                    if (item.size > 0) Formatter.formatShortFileSize(row.view.context, item.size) else ""
                row.subtitle.visibility = if (item.size > 0) View.VISIBLE else View.GONE
            }
        }
        row.view.setOnClickListener { onClick(item) }
    }
}
