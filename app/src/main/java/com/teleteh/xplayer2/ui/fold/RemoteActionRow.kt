package com.teleteh.xplayer2.ui.fold

import android.content.Context
import android.util.AttributeSet
import android.widget.FrameLayout
import android.widget.TextView
import kotlin.math.roundToInt

/** Equal targets, wrapping whole groups in reading order when the pane/font requires it. */
class RemoteActionRow(context: Context, attrs: AttributeSet?) : FrameLayout(context, attrs) {
    private val target = (48 * resources.displayMetrics.density).roundToInt()
    /** Between the targets, across and down. */
    var gap = (4 * resources.displayMetrics.density).roundToInt()
    private var columns = 1
    private var rowHeight = 0

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val available = (width - paddingLeft - paddingRight).coerceAtLeast(0)
        var count = 0
        var minimum = target
        val free = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child.visibility == GONE) continue
            count++
            if (child is TextView && child.text.isNotEmpty()) {
                child.measure(MeasureSpec.makeMeasureSpec(available, MeasureSpec.AT_MOST), free)
                minimum = maxOf(minimum, child.measuredWidth)
            }
        }
        // The six PC media keys break into two triples (transport, volume).
        val fits = (available + gap) / (minimum + gap)
        columns = if (count == 6 && fits in 3..5) 3 else minOf(count, fits).coerceAtLeast(1)
        val cell = (available + gap) / columns - gap
        val spec = MeasureSpec.makeMeasureSpec(cell.coerceAtLeast(0), MeasureSpec.EXACTLY)
        rowHeight = target
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child.visibility == GONE) continue
            child.measure(spec, if (child is TextView) free else MeasureSpec.makeMeasureSpec(target, MeasureSpec.EXACTLY))
            rowHeight = maxOf(rowHeight, child.measuredHeight)
        }
        val rows = (count + columns - 1) / columns
        val height = paddingTop + paddingBottom + rows * rowHeight + (rows - 1).coerceAtLeast(0) * gap
        setMeasuredDimension(width, resolveSize(height, heightMeasureSpec))
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        var position = 0
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child.visibility == GONE) continue
            val x = position % columns * (child.measuredWidth + gap)
            val start = if (layoutDirection == LAYOUT_DIRECTION_RTL) width - paddingRight - x - child.measuredWidth
                else paddingLeft + x
            val y = paddingTop + position / columns * (rowHeight + gap)
            child.layout(start, y, start + child.measuredWidth, y + child.measuredHeight)
            position++
        }
    }
}
