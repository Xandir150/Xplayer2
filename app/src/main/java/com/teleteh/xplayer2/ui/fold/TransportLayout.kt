package com.teleteh.xplayer2.ui.fold

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.widget.FrameLayout
import kotlin.math.roundToInt

/**
 * Rewind, play, forward, and around them the buttons for the film before and after, which stand
 * only where there is such a film. Keep the same focusable views when the hinge moves.
 */
class TransportLayout(context: Context, attrs: AttributeSet?) : FrameLayout(context, attrs) {
    /**
     * Words under the buttons, in a view that fills the same space: they go where a low window
     * leaves them no room, or they would run across the buttons.
     */
    var wordsUnder: View? = null

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val density = resources.displayMetrics.density
        val all = (0 until childCount).map { getChildAt(it) }
        var shown = all.filter { it.visibility != GONE }
        fun taken(views: List<View>) = views.sumOf { it.measuredWidth } // all targets are square
        // A window too small for all of them in either direction keeps the three in the middle.
        if (shown.size > 3 && width < taken(shown) && height < taken(shown)) {
            val middle = shown.drop(1).dropLast(1).takeIf { shown.size == 5 } ?: shown
            (shown - middle.toSet()).forEach { it.layout(0, 0, 0, 0) }
            shown = middle
        }
        val buttons = taken(shown)
        val vertical = width < buttons
        val span = if (vertical) height else width
        val gaps = (shown.size - 1).coerceAtLeast(1)
        val gap = FoldGeometry.transportGap(span, buttons, (22 * density).roundToInt(), gaps)
        var offset = (span - buttons - gaps * gap) / 2
        for (button in shown) {
            val size = button.measuredWidth
            val x = when {
                vertical -> (width - size) / 2
                layoutDirection == LAYOUT_DIRECTION_RTL -> width - offset - size
                else -> offset
            }
            val y = if (vertical) offset else (height - size) / 2
            button.layout(x, y, x + size, y + size)
            offset += size + gap
        }
        wordsUnder?.let { words ->
            val lowest = shown.maxOfOrNull { it.bottom } ?: 0
            words.visibility = if (words.top >= lowest) VISIBLE else INVISIBLE
        }
    }
}
