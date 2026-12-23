package com.teleteh.xplayer2.ui.pclink

import android.content.Context
import android.text.format.DateUtils
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.updateLayoutParams
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.teleteh.xplayer2.R
import com.teleteh.xplayer2.data.network.PcLinkPairing
import com.teleteh.xplayer2.data.network.PcLinkServer
import com.teleteh.xplayer2.ui.util.CardPosition
import com.teleteh.xplayer2.ui.util.CardRow
import com.teleteh.xplayer2.ui.util.TvFocus
import java.time.Instant

/** What the short look on the network says about the computer of the first card. */
internal enum class Presence { LOOKING, ONLINE, NOT_SEEN }

/** A line of the PC-Mirror list. */
internal sealed class PcRow {
    /** The computer last used. */
    data class Hero(val pc: PcLinkPairing, val presence: Presence) : PcRow()
    data object OthersHeader : PcRow()
    data class Other(val pc: PcLinkPairing, val place: CardPosition) : PcRow()
    data class Add(val place: CardPosition) : PcRow()
}

/** [pairings] come newest first, as the store gives them. No computers, no rows. */
internal fun pcRows(pairings: List<PcLinkPairing>, presence: Presence): List<PcRow> {
    val first = pairings.firstOrNull() ?: return emptyList()
    val others = pairings.drop(1)
    return buildList {
        add(PcRow.Hero(first, presence))
        if (others.isNotEmpty()) add(PcRow.OthersHeader)
        val size = others.size + 1
        others.forEachIndexed { i, pc -> add(PcRow.Other(pc, CardPosition.of(i, size))) }
        add(PcRow.Add(CardPosition.of(others.size, size)))
    }
}

/**
 * Whether [server] answered for the computer of [pairing]. A server says which it is; one too old
 * for that is known by the address it was last reached at.
 */
internal fun isSameComputer(server: PcLinkServer, pairing: PcLinkPairing): Boolean =
    server.serverId?.equals(pairing.serverId, ignoreCase = true) ?: (server.host == pairing.lastHost)

private fun lastSeen(pc: PcLinkPairing): Long? =
    runCatching { Instant.parse(pc.lastSeenAt).toEpochMilli() }.getOrNull()

/** "3 days ago"; within the first minute "Just now", for "0 minutes ago" reads like a fault. */
private fun ago(context: Context, time: Long): CharSequence =
    if (System.currentTimeMillis() - time < DateUtils.MINUTE_IN_MILLIS) {
        context.getString(R.string.pclink_just_now)
    } else {
        relativeSeen(time)
    }

/** When the computer was last reached; without a date, where. */
private fun seen(context: Context, pc: PcLinkPairing): CharSequence =
    lastSeen(pc)?.let { ago(context, it) }
        ?: pc.lastHost ?: context.getString(R.string.pclink_paired_no_address)

internal class PcListAdapter(
    private val onConnect: (PcLinkPairing) -> Unit,
    private val onForget: (PcLinkPairing) -> Unit,
    private val onAdd: () -> Unit,
) : ListAdapter<PcRow, RecyclerView.ViewHolder>(DIFF) {

    fun pairingAt(position: Int): PcLinkPairing? = pairingOf(currentList.getOrNull(position))

    fun positionOf(pairing: PcLinkPairing): Int =
        currentList.indexOfFirst { pairingOf(it)?.serverId == pairing.serverId }

    override fun getItemViewType(position: Int): Int = when (getItem(position)) {
        is PcRow.Hero -> R.layout.item_pc_hero
        PcRow.OthersHeader -> R.layout.item_section_header
        is PcRow.Other, is PcRow.Add -> R.layout.item_card_row
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val view = LayoutInflater.from(parent.context).inflate(viewType, parent, false)
        return when (viewType) {
            R.layout.item_pc_hero -> HeroHolder(view)
            R.layout.item_card_row -> RowHolder(view)
            else -> HeaderHolder(view)
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val row = getItem(position)) {
            is PcRow.Hero -> (holder as HeroHolder).bind(row)
            PcRow.OthersHeader ->
                holder.itemView.findViewById<TextView>(R.id.tvHeader).setText(R.string.pclink_other_computers)
            is PcRow.Other -> (holder as RowHolder).bind(row)
            is PcRow.Add -> (holder as RowHolder).bindAdd(row.place)
        }
    }

    private class HeaderHolder(view: View) : RecyclerView.ViewHolder(view)

    private inner class HeroHolder(view: View) : RecyclerView.ViewHolder(view) {
        private val name: TextView = view.findViewById(R.id.tvHeroName)
        private val state: TextView = view.findViewById(R.id.tvHeroState)
        private val dot: ImageView = view.findViewById(R.id.ivOnlineDot)
        private val connect: View = view.findViewById(R.id.btnHeroConnect)
        private val forget: View = view.findViewById(R.id.btnHeroForget)
        private var pc: PcLinkPairing? = null

        init {
            val context = view.context
            if (TvFocus.isTelevision(context)) {
                connect.foreground = ContextCompat.getDrawable(context, R.drawable.pill_focus_ring)
                TvFocus.ring(forget)
            }
            connect.setOnClickListener { pc?.let(onConnect) }
            // A finger may hit the card anywhere; the D-pad stops on the button.
            view.setOnClickListener { pc?.let(onConnect) }
            view.isFocusable = false
            val held = View.OnLongClickListener { pc?.let(onForget); pc != null }
            view.setOnLongClickListener(held)
            connect.setOnLongClickListener(held)
            forget.setOnClickListener { pc?.let(onForget) }
            // The trash is above the button and not beside it: the arrows of a remote need telling.
            connect.setOnKeyListener(step(KeyEvent.KEYCODE_DPAD_RIGHT, forget))
            forget.setOnKeyListener(step(KeyEvent.KEYCODE_DPAD_LEFT, connect))
        }

        private fun step(key: Int, to: View) = View.OnKeyListener { _, keyCode, event ->
            keyCode == key && event.action == KeyEvent.ACTION_DOWN && to.requestFocus()
        }

        fun bind(row: PcRow.Hero) {
            pc = row.pc
            val context = itemView.context
            name.text = row.pc.name
            dot.visibility = if (row.presence == Presence.ONLINE) View.VISIBLE else View.GONE
            state.text = when (row.presence) {
                Presence.ONLINE -> context.getString(R.string.pclink_online)
                Presence.LOOKING -> context.getString(R.string.pclink_looking)
                // No answer is not "offline": only when it was last reached is certain.
                Presence.NOT_SEEN -> lastSeen(row.pc)
                    ?.let { context.getString(R.string.pclink_last_connected, ago(context, it)) }
                    ?: seen(context, row.pc)
            }
            connect.contentDescription = "${context.getString(R.string.pclink_connect)}, ${row.pc.name}"
            forget.contentDescription = context.getString(R.string.pclink_forget_name, row.pc.name)
        }
    }

    private inner class RowHolder(view: View) : RecyclerView.ViewHolder(view) {
        private val row = CardRow(view)
        private var pc: PcLinkPairing? = null

        init {
            view.setOnClickListener { pc?.let(onConnect) ?: onAdd() }
            view.setOnLongClickListener { pc?.let(onForget); pc != null }
            row.remove.setOnClickListener { pc?.let(onForget) }
        }

        fun bind(other: PcRow.Other) {
            pc = other.pc
            val context = itemView.context
            margin(0)
            row.place(other.place)
            row.icon(R.drawable.ic_computer_24, R.drawable.bg_tile_muted, R.color.rc_secondary)
            row.title.text = other.pc.name
            row.title.setTextColor(row.color(R.color.rc_on_surface))
            row.subtitle.visibility = View.VISIBLE
            row.subtitle.text = seen(context, other.pc)
            row.remove.visibility = View.VISIBLE
            row.remove.contentDescription = context.getString(R.string.pclink_forget_name, other.pc.name)
        }

        fun bindAdd(place: CardPosition) {
            pc = null
            // Alone, it is not part of any section: it stands off the card above it.
            margin(if (place == CardPosition.SINGLE) 20 else 0)
            row.place(place)
            row.icon(R.drawable.ic_add_24, tint = R.color.brand_accent)
            row.title.setText(R.string.pclink_add_pc)
            row.title.setTextColor(row.color(R.color.brand_accent))
            row.subtitle.visibility = View.GONE
            row.remove.visibility = View.GONE
        }

        private fun margin(topDp: Int) {
            val top = (topDp * itemView.resources.displayMetrics.density).toInt()
            itemView.updateLayoutParams<ViewGroup.MarginLayoutParams> { topMargin = top }
        }
    }

    private companion object {
        fun pairingOf(row: PcRow?): PcLinkPairing? = when (row) {
            is PcRow.Hero -> row.pc
            is PcRow.Other -> row.pc
            else -> null
        }

        val DIFF = object : DiffUtil.ItemCallback<PcRow>() {
            // A PC is its fingerprint; the name and the address around it are just what we know
            // about it today.
            override fun areItemsTheSame(oldItem: PcRow, newItem: PcRow): Boolean = when (oldItem) {
                is PcRow.Hero -> newItem is PcRow.Hero && oldItem.pc.serverId == newItem.pc.serverId
                is PcRow.Other -> newItem is PcRow.Other && oldItem.pc.serverId == newItem.pc.serverId
                PcRow.OthersHeader -> newItem == PcRow.OthersHeader
                is PcRow.Add -> newItem is PcRow.Add
            }

            override fun areContentsTheSame(oldItem: PcRow, newItem: PcRow): Boolean = oldItem == newItem
        }
    }
}
