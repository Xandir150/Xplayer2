package com.teleteh.xplayer2.ui.util

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.view.View
import androidx.core.content.ContextCompat
import com.teleteh.xplayer2.R

/** A row's place in the rounded card that holds the rows of one section of a list. */
enum class CardPosition {
    SINGLE, FIRST, MIDDLE, LAST;

    val opensCard: Boolean get() = this == SINGLE || this == FIRST
    private val closesCard: Boolean get() = this == SINGLE || this == LAST

    /** Corner radii for [GradientDrawable.setCornerRadii], in pixels. */
    fun radii(radius: Float): FloatArray {
        val top = if (opensCard) radius else 0f
        val bottom = if (closesCard) radius else 0f
        return floatArrayOf(top, top, top, top, bottom, bottom, bottom, bottom)
    }

    companion object {
        fun of(index: Int, size: Int): CardPosition = when {
            size <= 1 -> SINGLE
            index == 0 -> FIRST
            index == size - 1 -> LAST
            else -> MIDDLE
        }
    }
}

private const val CARD_RADIUS_DP = 20f

/**
 * Paints this view as its part of a card. The focus ring of keys and game controllers follows the
 * same corners, so that it does not cut across the rounded end of a card.
 */
fun View.setCardBackground(position: CardPosition) {
    val density = resources.displayMetrics.density
    val radii = position.radii(CARD_RADIUS_DP * density)
    fun shape(color: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadii = radii
    }
    background = object : RippleDrawable(
        ColorStateList.valueOf(ContextCompat.getColor(context, R.color.rc_row_pressed)),
        shape(ContextCompat.getColor(context, R.color.rc_row)),
        shape(Color.WHITE),
    ) {
        // A tapped row keeps the focus. Under a finger that means nothing, and the row would stay
        // lit, also as a row of the folder it has opened.
        override fun onStateChange(stateSet: IntArray): Boolean = super.onStateChange(
            if (isInTouchMode) stateSet.filter { it != android.R.attr.state_focused }.toIntArray() else stateSet
        )
    }
    foreground = cardFocusRing(position)
    TvFocus.followTouchMode(this)
}

private fun View.cardFocusRing(position: CardPosition): Drawable {
    val density = resources.displayMetrics.density
    val width = (3 * density).toInt()
    val ring = GradientDrawable().apply {
        setColor(0x22BB86FC)
        setStroke(width, ContextCompat.getColor(context, R.color.focus_ring))
        // Rounded on all sides: a middle row's ring would otherwise read as part of the card.
        val inner = position.radii(CARD_RADIUS_DP * density).map { maxOf(it, 8 * density) }
        cornerRadii = inner.toFloatArray()
    }
    return object : StateListDrawable() {
        // Under a finger the focus means nothing, see the background.
        override fun onStateChange(stateSet: IntArray): Boolean = super.onStateChange(
            if (isInTouchMode) stateSet.filter { it != android.R.attr.state_focused }.toIntArray() else stateSet
        )
    }.apply {
        // Not behind a sheet or a dialog: the row there keeps the focus, but not the remote.
        addState(intArrayOf(android.R.attr.state_focused, android.R.attr.state_window_focused), LayerDrawable(arrayOf(ring)))
        addState(intArrayOf(), GradientDrawable().apply { setColor(Color.TRANSPARENT) })
    }
}
