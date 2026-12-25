package com.teleteh.xplayer2.ui.files

import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.teleteh.xplayer2.R
import com.teleteh.xplayer2.data.RecentEntry
import com.teleteh.xplayer2.ui.recent.RecentAdapter
import com.teleteh.xplayer2.ui.recent.RecentCards
import com.teleteh.xplayer2.ui.recent.hasSecondScreen
import com.teleteh.xplayer2.ui.recent.recentSubtitle
import com.teleteh.xplayer2.ui.recent.showFilmPicture
import com.teleteh.xplayer2.ui.util.TvFocus

/** The films of this device that were watched: a small picture, the name and what is left. */
internal class RecentFilesAdapter(
    private val onClick: (RecentEntry) -> Unit,
    private val onLongClick: (RecentEntry) -> Unit,
) : ListAdapter<RecentEntry, RecentFilesAdapter.VH>(RecentAdapter.Diff) {

    class VH(view: View) : RecyclerView.ViewHolder(view) {
        val picture: ImageView = view.findViewById(R.id.ivPicture)
        val progress: ProgressBar = view.findViewById(R.id.progressWatched)
        val badge: TextView = view.findViewById(R.id.tvBadge3d)
        val title: TextView = view.findViewById(R.id.tvFileTitle)
        val subtitle: TextView = view.findViewById(R.id.tvFileSubtitle)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_file_row, parent, false)
        val holder = VH(view)
        holder.picture.clipToOutline = true
        TvFocus.ringForKeys(view)
        // With glasses on, the menu in them follows the row the finger is on (as on Recent).
        view.setOnTouchListener { v, event ->
            if (event.action == MotionEvent.ACTION_DOWN) {
                val mirrored = hasSecondScreen(v.context)
                v.isFocusableInTouchMode = mirrored
                if (mirrored) v.requestFocus()
            }
            false
        }
        view.setOnClickListener {
            val position = holder.bindingAdapterPosition
            if (position != RecyclerView.NO_POSITION) onClick(getItem(position))
        }
        view.setOnLongClickListener {
            val position = holder.bindingAdapterPosition
            if (position != RecyclerView.NO_POSITION) onLongClick(getItem(position))
            true
        }
        return holder
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = getItem(position)
        holder.title.text = item.title
        holder.subtitle.text = recentSubtitle(holder.itemView.context, item)
        holder.picture.showFilmPicture(item)
        val watched = RecentCards.watched(item.lastPositionMs, item.durationMs, item.completed)
        holder.progress.visibility = if (watched != null) View.VISIBLE else View.INVISIBLE
        holder.progress.progress = watched ?: 0
        holder.badge.visibility = if (isStereo(item)) View.VISIBLE else View.GONE
    }
}

/** Whether the film was last played, or is marked, as side-by-side or over-under. */
internal fun isStereo(item: RecentEntry): Boolean = when (item.stereoMode) {
    1, 2 -> true
    0 -> false
    else -> item.framePacking == 3 || item.framePacking == 4
}
