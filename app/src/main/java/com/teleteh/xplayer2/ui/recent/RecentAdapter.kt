package com.teleteh.xplayer2.ui.recent

import android.content.Context
import android.hardware.display.DisplayManager
import android.net.Uri
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import coil3.dispose
import coil3.load
import com.teleteh.xplayer2.R
import com.teleteh.xplayer2.data.PosterStore
import com.teleteh.xplayer2.data.RecentEntry
import com.teleteh.xplayer2.data.SourceType
import com.teleteh.xplayer2.ui.util.SceneryDrawable
import java.util.concurrent.TimeUnit

class RecentAdapter(
    private val onClick: (RecentEntry) -> Unit,
    private val onLongClick: (RecentEntry) -> Unit = {}
) : ListAdapter<RecentEntry, RecentAdapter.VH>(Diff) {

    object Diff : DiffUtil.ItemCallback<RecentEntry>() {
        override fun areItemsTheSame(oldItem: RecentEntry, newItem: RecentEntry): Boolean =
            oldItem.uri == newItem.uri

        override fun areContentsTheSame(oldItem: RecentEntry, newItem: RecentEntry): Boolean =
            oldItem == newItem
    }

    /** Set by the list: whether the first film is shown as the large card. */
    var hero = false
        set(value) {
            if (field == value) return
            field = value
            notifyDataSetChanged()
        }

    class VH(view: View, val onClick: (Int) -> Unit, val onLongClick: (Int) -> Unit) :
        RecyclerView.ViewHolder(view) {
        val picture: ImageView = view.findViewById(R.id.ivPicture)
        val progress: ProgressBar = view.findViewById(R.id.progressWatched)
        val sourceIcon: ImageView = view.findViewById(R.id.ivSourceIcon)
        val title: TextView = view.findViewById(R.id.tvTitle)
        val badge: TextView = view.findViewById(R.id.tvBadge)
        val sbsState: TextView = view.findViewById(R.id.tvSbsState)
        /** Only on the large card. */
        val subtitle: TextView? = view.findViewById(R.id.tvSubtitle)
        val moreLabel: TextView? = view.findViewById(R.id.tvMoreLabel)

        init {
            // Focusable for D-pad and remote.
            view.isFocusable = true
            view.isLongClickable = true
            // With glasses on, the menu in them follows the card the finger is on; without them a
            // tap acts at once and no card stays marked.
            view.setOnTouchListener { v, event ->
                if (event.action == MotionEvent.ACTION_DOWN) {
                    val mirrored = hasSecondScreen(v.context)
                    v.isFocusableInTouchMode = mirrored
                    if (mirrored) v.requestFocus()
                }
                false
            }
            view.setOnClickListener { onClick(bindingAdapterPosition) }
            // Long-press deletes — works for touch AND D-pad/remote (long-press of the centre key on
            // the focused row), so it's the delete path where there's no touch (XREAL Beam / TV).
            view.setOnLongClickListener { onLongClick(bindingAdapterPosition); true }
            picture.clipToOutline = true
        }
    }

    override fun getItemViewType(position: Int): Int =
        if (hero && position == 0) R.layout.item_recent_hero else R.layout.item_recent_tile

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(viewType, parent, false)
        return VH(
            v,
            onClick = { pos -> if (pos != RecyclerView.NO_POSITION) onClick(getItem(pos)) },
            onLongClick = { pos -> if (pos != RecyclerView.NO_POSITION) onLongClick(getItem(pos)) }
        )
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = getItem(position)
        val context = holder.itemView.context
        holder.title.text = item.title

        // Source icon based on type
        val sourceType = item.sourceType ?: RecentEntry.detectSourceType(Uri.parse(item.uri))
        val iconRes = when (sourceType) {
            SourceType.VK -> R.drawable.ic_source_vk
            SourceType.OK -> R.drawable.ic_source_ok
            SourceType.LOCAL -> R.drawable.ic_source_local
            SourceType.NETWORK -> R.drawable.ic_source_network
            SourceType.YANDEX -> R.drawable.ic_source_yadisk
            SourceType.MAILRU -> R.drawable.ic_source_mailru
            SourceType.UNKNOWN -> R.drawable.ic_source_unknown
        }
        holder.sourceIcon.setImageResource(iconRes)
        bindPicture(holder, item)

        val watched = RecentCards.watched(item.lastPositionMs, item.durationMs, item.completed)
        holder.progress.visibility = if (watched != null) View.VISIBLE else View.INVISIBLE
        holder.progress.progress = watched ?: 0

        // One format label. What the film was last played as (2 = SBS, 1 = OU→SBS) is the single
        // source of truth; the URI's frame-packing hint (3 = SBS, 4 = OU) only stands in for it.
        val playedAs: Int? = when (item.stereoMode) {
            2 -> R.string.menu_stereo_short
            1 -> R.string.remote_ou_to_sbs
            else -> null
        }
        val hinted: Int? = when (item.framePacking) {
            3 -> R.string.menu_stereo_short
            4 -> R.string.remote_ou_to_sbs
            else -> null
        }
        showBadge(holder.sbsState, playedAs)
        showBadge(holder.badge, hinted.takeIf { playedAs == null })

        holder.subtitle?.text = subtitle(context, item)
        holder.moreLabel?.visibility = if (itemCount > 1) View.VISIBLE else View.GONE
    }

    private fun showBadge(view: TextView, label: Int?) {
        view.visibility = if (label != null) View.VISIBLE else View.GONE
        if (label != null) view.setText(label)
    }

    private fun bindPicture(holder: VH, item: RecentEntry) {
        val file = PosterStore.find(holder.itemView.context, item.uri)
        if (file == null) {
            holder.picture.dispose()
            holder.picture.scaleType = ImageView.ScaleType.CENTER_CROP
            holder.picture.setImageDrawable(SceneryDrawable(item.uri))
            return
        }
        holder.picture.load(file) {
            // The file keeps its name when the picture in it is replaced.
            memoryCacheKey("${file.path}:${file.lastModified()}")
            listener(onSuccess = { _, result ->
                // An upright poster is shown whole; a frame fills the card.
                holder.picture.scaleType = if (result.image.height > result.image.width) {
                    ImageView.ScaleType.FIT_CENTER
                } else {
                    ImageView.ScaleType.CENTER_CROP
                }
            })
        }
    }

    private fun subtitle(context: Context, item: RecentEntry): String {
        if (item.completed) return context.getString(R.string.recent_completed)
        RecentCards.minutesLeft(item.lastPositionMs, item.durationMs)?.let {
            val hours = it / 60
            return when {
                hours == 0L -> context.getString(R.string.recent_left_min, it)
                it % 60 == 0L -> context.getString(R.string.recent_left_hours, hours)
                else -> context.getString(R.string.recent_left_hours_min, hours, it % 60)
            }
        }
        return context.getString(R.string.recent_position_prefix) + formatMs(item.lastPositionMs)
    }

    private fun formatMs(ms: Long): String {
        val totalSec = TimeUnit.MILLISECONDS.toSeconds(ms)
        val h = totalSec / 3600
        val m = (totalSec % 3600) / 60
        val s = totalSec % 60
        return if (h > 0) String.format("%d:%02d:%02d", h, m, s) else String.format(
            "%02d:%02d",
            m,
            s
        )
    }
}

private fun hasSecondScreen(context: Context): Boolean =
    context.getSystemService(DisplayManager::class.java)
        ?.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)?.isNotEmpty() == true
