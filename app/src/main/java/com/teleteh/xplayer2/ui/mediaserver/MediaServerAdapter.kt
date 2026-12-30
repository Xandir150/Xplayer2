package com.teleteh.xplayer2.ui.mediaserver

import android.annotation.SuppressLint
import android.text.format.DateUtils
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.annotation.StringRes
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import coil3.dispose
import coil3.load
import coil3.request.crossfade
import com.teleteh.xplayer2.R
import com.teleteh.xplayer2.data.mediaserver.EntryType
import com.teleteh.xplayer2.data.mediaserver.MediaEntry
import com.teleteh.xplayer2.ui.util.CardPosition
import com.teleteh.xplayer2.ui.util.CardRow

/** A part of the first screen of a server, or all of a folder ([title] null). */
internal data class MediaSection(@StringRes val title: Int?, val entries: List<MediaEntry>)

/**
 * Films and series as posters, episodes as frames with their names, libraries and folders as rows.
 * [onFiltered] is told whether a search has left nothing.
 */
internal class MediaServerAdapter(
    private val onFiltered: (nothingLeft: Boolean) -> Unit,
    private val onClick: (MediaEntry) -> Unit,
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    private sealed class Line(val key: String) {
        data class Header(@StringRes val title: Int) : Line(title.toString())
        data class Row(val entry: MediaEntry, val place: CardPosition) : Line(entry.id)
        data class Poster(val entry: MediaEntry) : Line(entry.id)
        data class Episode(val entry: MediaEntry) : Line(entry.id)
    }

    private var all = emptyList<MediaSection>()
    private var shown = emptyList<Line>()
    private var query = ""

    private class Plain(view: View) : RecyclerView.ViewHolder(view)
    private class RowHolder(view: View) : RecyclerView.ViewHolder(view) {
        val row = CardRow(view)
    }

    fun submit(sections: List<MediaSection>) {
        all = sections
        // A list read again changes in places; the TV's focus stays on its card.
        applyFilter(inPlace = shown.size in 1..MOST_COMPARED)
    }

    fun filter(text: String) {
        query = text.trim()
        applyFilter(inPlace = false)
    }

    /** How many of [spans] columns the line at [position] takes. */
    fun spanOf(position: Int, spans: Int): Int = if (shown.getOrNull(position) is Line.Poster) 1 else spans

    @SuppressLint("NotifyDataSetChanged")
    private fun applyFilter(inPlace: Boolean) {
        val lines = ArrayList<Line>()
        for (section in all) {
            val found = if (query.isEmpty()) section.entries else section.entries.filter {
                it.title.contains(query, ignoreCase = true) || it.subtitle?.contains(query, ignoreCase = true) == true
            }
            if (found.isEmpty()) continue
            section.title?.let { lines += Line.Header(it) }
            val rows = found.filter(::isRow)
            found.forEach { entry ->
                lines += when {
                    isRow(entry) -> Line.Row(entry, CardPosition.of(rows.indexOf(entry), rows.size))
                    // In a row of what to watch next an episode stands as a poster among the films.
                    entry.type == EntryType.EPISODE && section.title == null -> Line.Episode(entry)
                    else -> Line.Poster(entry)
                }
            }
        }
        val before = shown
        shown = lines
        if (inPlace) DiffUtil.calculateDiff(Changes(before, lines)).dispatchUpdatesTo(this)
        else notifyDataSetChanged()
        if (all.any { it.entries.isNotEmpty() }) onFiltered(lines.isEmpty())
    }

    private class Changes(private val old: List<Line>, private val new: List<Line>) : DiffUtil.Callback() {
        override fun getOldListSize() = old.size
        override fun getNewListSize() = new.size
        override fun areItemsTheSame(from: Int, to: Int): Boolean {
            val a = old[from]
            val b = new[to]
            return a.javaClass == b.javaClass && a.key == b.key
        }

        override fun areContentsTheSame(from: Int, to: Int) = old[from] == new[to]

        // With a payload the view itself is kept, and its focus with it.
        override fun getChangePayload(from: Int, to: Int): Any = Unit
    }

    private fun isRow(entry: MediaEntry) = entry.type == EntryType.LIBRARY || entry.type == EntryType.FOLDER

    override fun getItemCount() = shown.size

    override fun getItemViewType(position: Int): Int = when (shown[position]) {
        is Line.Header -> R.layout.item_section_header
        is Line.Row -> R.layout.item_card_row
        is Line.Poster -> R.layout.item_media_poster
        is Line.Episode -> R.layout.item_vk_video
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val view = LayoutInflater.from(parent.context).inflate(viewType, parent, false)
        return if (viewType == R.layout.item_card_row) RowHolder(view) else Plain(view)
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        val view = holder.itemView
        when (val line = shown[position]) {
            is Line.Header -> view.findViewById<TextView>(R.id.tvHeader).setText(line.title)
            is Line.Row -> {
                val row = (holder as RowHolder).row
                row.icon.dispose()
                row.place(line.place)
                row.icon(R.drawable.ic_folder_24, R.drawable.bg_tile_accent, R.color.brand_accent)
                row.title.text = line.entry.title
                row.subtitle.visibility = View.GONE
                row.subtitle.text = ""
                row.view.setOnClickListener { onClick(line.entry) }
            }
            is Line.Poster -> {
                val entry = line.entry
                picture(view.findViewById(R.id.ivIcon), entry.imageUrl)
                val episode = entry.type == EntryType.EPISODE
                // An episode on its own is known by its series.
                val series = entry.subtitle?.takeIf { episode }
                view.findViewById<TextView>(R.id.tvTitle).text = series ?: entry.title
                view.findViewById<TextView>(R.id.tvSubtitle).text =
                    if (series != null) underSeries(series, entry.title) else entry.subtitle.orEmpty()
                val progress = view.findViewById<ProgressBar>(R.id.progressWatched)
                val watched = watched(entry)
                progress.visibility = if (watched != null) View.VISIBLE else View.INVISIBLE
                progress.progress = watched ?: 0
                view.setOnClickListener { onClick(entry) }
            }
            is Line.Episode -> {
                val entry = line.entry
                picture(view.findViewById(R.id.ivThumb), entry.imageUrl)
                view.findViewById<TextView>(R.id.tvTitle).text =
                    listOfNotNull(entry.subtitle, entry.title).distinct().joinToString(" · ")
                // On the frame: how long it is, how far it was watched, or that it was.
                val duration = view.findViewById<TextView>(R.id.tvDuration)
                val length = if (entry.durationMs > 0) DateUtils.formatElapsedTime(entry.durationMs / 1000) else ""
                duration.text = when {
                    entry.played -> "✓ $length".trim()
                    entry.resumeMs > 0 -> "${DateUtils.formatElapsedTime(entry.resumeMs / 1000)} / $length"
                    else -> length
                }
                duration.visibility = if (duration.text.isNotEmpty()) View.VISIBLE else View.GONE
                view.setOnClickListener { onClick(entry) }
            }
        }
    }

    private fun picture(view: ImageView, url: String?) {
        view.dispose()
        view.setImageDrawable(null)
        if (url != null) view.load(url) { crossfade(true) }
    }

    companion object {
        /** A longer list is redrawn whole: comparing it would hold the screen up. */
        private const val MOST_COMPARED = 2_000

        /** The line under an episode's series: nothing when the server names it after its file. */
        fun underSeries(series: String, name: String): String =
            if (name.equals(series, ignoreCase = true)) "" else name

        /** How far a film was watched, in thousandths; null for one not begun. */
        fun watched(entry: MediaEntry): Int? = when {
            entry.played -> 1000
            entry.resumeMs > 0 && entry.durationMs > 0 ->
                (entry.resumeMs * 1000 / entry.durationMs).toInt().coerceIn(0, 1000)
            else -> null
        }
    }
}
