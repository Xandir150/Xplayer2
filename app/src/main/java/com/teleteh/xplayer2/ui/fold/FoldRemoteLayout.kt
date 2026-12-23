package com.teleteh.xplayer2.ui.fold

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.widget.LinearLayout
import androidx.activity.ComponentActivity
import androidx.window.layout.FoldingFeature
import kotlin.math.roundToInt

/** Header and touchpad in one pane; scrollable settings in the other. */
class FoldRemoteLayout @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) :
    LinearLayout(context, attrs) {
    private companion object {
        /** Room for the three transport buttons and the page handle. */
        const val TOUCHPAD_MIN_DP = 180
        /** One row of the controls under it, so that they can always be reached. */
        const val REST_MIN_DP = 72
    }

    private var fold: FoldingFeature? = null
    private var panes: FoldGeometry.Panes? = null

    fun observe(activity: ComponentActivity) {
        observeFold(activity) { fold = it; requestLayout() }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        // Use the new measured size during window resizing, before layout updates width/height.
        panes = foldPanes(fold, measuredWidth, measuredHeight)
        val split = panes ?: return keepTouchpad()
        if (childCount < 3) return
        val header = getChildAt(0)
        header.measure(MeasureSpec.makeMeasureSpec(split.first.width, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(split.first.height, MeasureSpec.AT_MOST))
        measurePane(getChildAt(1), split.first.width, split.first.height - header.measuredHeight)
        var available = split.second.height
        for (index in 2 until childCount - 1) {
            val child = getChildAt(index)
            if (child.visibility == View.GONE) continue
            val lp = child.layoutParams as LayoutParams
            child.measure(MeasureSpec.makeMeasureSpec((split.second.width - lp.leftMargin - lp.rightMargin).coerceAtLeast(0), MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec((available - lp.topMargin - lp.bottomMargin).coerceAtLeast(0), MeasureSpec.AT_MOST))
            available -= child.measuredHeight + lp.topMargin + lp.bottomMargin
        }
        measurePane(getChildAt(childCount - 1), split.second.width, available)
    }

    /**
     * The touchpad (second child) takes what the others leave. In a low window that is nothing, so
     * the last part gives up height and scrolls, down to [REST_MIN_DP]. Only for a last part that
     * asks for no weight.
     */
    private fun keepTouchpad() {
        if (childCount < 3) return
        val pad = getChildAt(1)
        val rest = getChildAt(childCount - 1)
        if ((rest.layoutParams as LayoutParams).weight != 0f) return
        val density = resources.displayMetrics.density
        val wanted = (TOUCHPAD_MIN_DP * density).roundToInt()
        if (pad.measuredHeight >= wanted) return
        var available = measuredHeight - paddingTop - paddingBottom
        for (index in 0 until childCount) {
            val child = getChildAt(index)
            if (child.visibility == View.GONE) continue
            val lp = child.layoutParams as LayoutParams
            available -= lp.topMargin + lp.bottomMargin
            if (child !== pad && child !== rest) available -= child.measuredHeight
        }
        available = available.coerceAtLeast(0)
        val restHeight = minOf(
            rest.measuredHeight,
            maxOf((REST_MIN_DP * density).roundToInt(), available - wanted),
            available
        )
        fun exact(px: Int) = MeasureSpec.makeMeasureSpec(px, MeasureSpec.EXACTLY)
        rest.measure(exact(rest.measuredWidth), exact(restHeight))
        pad.measure(exact(pad.measuredWidth), exact(available - restHeight))
    }

    // Relax the card gutters before resorting to a vertical transport column.
    private fun sideMargin(view: View, width: Int): Int {
        val lp = view.layoutParams as LayoutParams
        val row = (160 * resources.displayMetrics.density).roundToInt()
        return ((width - row) / 2).coerceIn(0, lp.leftMargin)
    }

    private fun measurePane(view: View, width: Int, height: Int) {
        val lp = view.layoutParams as LayoutParams
        view.measure(MeasureSpec.makeMeasureSpec((width - 2 * sideMargin(view, width)).coerceAtLeast(0), MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec((height - lp.topMargin - lp.bottomMargin).coerceAtLeast(0), MeasureSpec.EXACTLY))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val split = panes
        if (split == null || childCount < 3) { super.onLayout(changed, l, t, r, b); return }
        val header = getChildAt(0)
        header.layout(split.first.left, split.first.top, split.first.right, split.first.top + header.measuredHeight)
        place(getChildAt(1), split.first, split.first.top + header.measuredHeight)
        var top = split.second.top
        for (index in 2 until childCount) {
            val child = getChildAt(index)
            if (child.visibility == View.GONE) continue
            place(child, split.second, top)
            val lp = child.layoutParams as LayoutParams
            top += child.measuredHeight + lp.topMargin + lp.bottomMargin
        }
    }

    private fun place(view: View, pane: FoldGeometry.Box, top: Int) {
        val lp = view.layoutParams as LayoutParams
        val x = pane.left + (pane.width - view.measuredWidth) / 2
        val y = top + lp.topMargin
        view.layout(x, y, x + view.measuredWidth, y + view.measuredHeight)
    }
}
