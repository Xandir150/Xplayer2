package com.teleteh.xplayer2.ui.util

import android.content.res.ColorStateList
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import androidx.annotation.ColorRes
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import coil3.load
import coil3.size.Scale
import com.teleteh.xplayer2.R

/** The views of `item_card_row`, the row that the Network and PC-Mirror lists share. */
internal class CardRow(val view: View) {
    private val divider: View = view.findViewById(R.id.divider)
    val icon: ImageView = view.findViewById(R.id.ivIcon)
    val title: TextView = view.findViewById(R.id.tvTitle)
    val subtitle: TextView = view.findViewById(R.id.tvSubtitle)
    val spinner: View = view.findViewById(R.id.spinner)
    val retry: View = view.findViewById(R.id.btnRetry)
    val remove: ImageButton = view.findViewById(R.id.btnRemove)
    private var position: CardPosition? = null

    init {
        if (TvFocus.isTelevision(view.context)) {
            retry.foreground = ContextCompat.getDrawable(view.context, R.drawable.pill_focus_ring)
            TvFocus.ring(remove)
        }
        // Right leads from the row to its buttons, Left back again.
        view.setOnKeyListener(steps(left = null, right = { listOf(retry, remove) }))
        retry.setOnKeyListener(steps(left = { listOf(view) }, right = { listOf(remove) }))
        remove.setOnKeyListener(steps(left = { listOf(retry, view) }, right = null))
    }

    private fun steps(left: (() -> List<View>)?, right: (() -> List<View>)?) =
        View.OnKeyListener { _, keyCode, event ->
            val next = when (keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> left
                KeyEvent.KEYCODE_DPAD_RIGHT -> right
                else -> null
            } ?: return@OnKeyListener false
            event.action == KeyEvent.ACTION_DOWN &&
                next().firstOrNull { it.visibility == View.VISIBLE }?.requestFocus() == true
        }

    /**
     * A tap takes the focus before it acts, so that a text field above the list lets go of the
     * keyboard. [longPressed] says that this press has already done something else; [onDown]
     * starts each touch afresh.
     */
    fun takeFocusOnTap(onDown: () -> Unit, longPressed: () -> Boolean) {
        view.isFocusableInTouchMode = true
        var down = false
        view.setOnTouchListener { v, event ->
            if (event.action == MotionEvent.ACTION_DOWN) {
                down = true
                onDown()
            }
            if (event.action == MotionEvent.ACTION_UP && down && !longPressed()) {
                down = false
                // The view does not see this lift, so it would go on to a long press by itself.
                v.cancelLongPress()
                v.isPressed = false
                v.requestFocus()
                v.performClick()
                true
            } else false
        }
    }

    fun place(at: CardPosition) {
        divider.visibility = if (at.opensCard) View.GONE else View.VISIBLE
        if (position == at) return
        position = at
        view.setCardBackground(at)
    }

    /** An icon on a tinted tile; without a [tile], a picture that has its own colors. */
    fun icon(@DrawableRes picture: Int, @DrawableRes tile: Int = 0, @ColorRes tint: Int = 0) {
        val density = view.resources.displayMetrics.density
        val pad = ((if (tile != 0) 8 else 4) * density).toInt()
        icon.setPadding(pad, pad, pad, pad)
        icon.scaleType = ImageView.ScaleType.CENTER_INSIDE
        icon.clipToOutline = false
        icon.setBackgroundResource(tile)
        icon.imageTintList = tintList(tint)
        icon.setImageResource(picture)
    }

    /**
     * A film's own picture filling the icon's tile. [otherwise] puts the icon back if the picture
     * does not load; until it does, the tile is empty.
     */
    fun cover(url: String, key: String, otherwise: () -> Unit) {
        val side = icon.layoutParams.width
        icon.load(url) {
            size(side)
            // It is cut to fill the tile, so it must not be read in small enough to fit inside it.
            scale(Scale.FILL)
            memoryCacheKey(key)
            diskCacheKey(key)
            listener(
                onSuccess = { _, _ ->
                    icon.setPadding(0, 0, 0, 0)
                    icon.imageTintList = null
                    icon.scaleType = ImageView.ScaleType.CENTER_CROP
                    icon.clipToOutline = true
                },
                onError = { _, _ -> otherwise() },
            )
        }
    }

    fun tintList(@ColorRes tint: Int): ColorStateList? =
        if (tint == 0) null else ColorStateList.valueOf(ContextCompat.getColor(view.context, tint))

    fun color(@ColorRes id: Int): Int = ContextCompat.getColor(view.context, id)
}
