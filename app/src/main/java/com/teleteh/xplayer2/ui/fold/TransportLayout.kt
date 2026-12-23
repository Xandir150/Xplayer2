package com.teleteh.xplayer2.ui.fold

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.widget.FrameLayout
import kotlin.math.roundToInt

/** Rewind, play, forward. Keep the same focusable views when the hinge moves. */
class TransportLayout(context: Context, attrs: AttributeSet?) : FrameLayout(context, attrs) {
    /**
     * Words under the buttons, in a view that fills the same space: they go where a low window
     * leaves them no room, or they would run across the buttons.
     */
    var wordsUnder: View? = null

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val density = resources.displayMetrics.density
        val buttons = getChildAt(0).measuredWidth + getChildAt(1).measuredWidth + getChildAt(2).measuredWidth
        val vertical = width < buttons
        val span = if (vertical) height else width
        val gap = FoldGeometry.transportGap(span, buttons, (22 * density).roundToInt())
        var offset = (span - buttons - 2 * gap) / 2
        for (index in 0 until childCount) {
            val button = getChildAt(index)
            val size = button.measuredWidth // all three targets are square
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
            val lowest = (0 until childCount).maxOf { getChildAt(it).bottom }
            words.visibility = if (words.top >= lowest) VISIBLE else INVISIBLE
        }
    }
}
