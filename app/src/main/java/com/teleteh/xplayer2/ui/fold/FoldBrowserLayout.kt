package com.teleteh.xplayer2.ui.fold

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.widget.LinearLayout
import androidx.activity.ComponentActivity
import androidx.window.layout.FoldingFeature
import com.teleteh.xplayer2.ui.fold.FoldGeometry.Box
import kotlin.math.roundToInt

/**
 * The weighted page/list gets its own pane. The toolbar, actions and optional footer
 * stay together, using their ordinary positions around the space the list vacated.
 * Nothing is detached, so the focused editor, pager and list keep their state.
 */
class FoldBrowserLayout(context: Context, attrs: AttributeSet?) : LinearLayout(context, attrs) {
    private var fold: FoldingFeature? = null
    private var actions: Box? = null
    private var list: Box? = null
    private lateinit var content: View
    private var spacer = 0

    fun observe(activity: ComponentActivity) {
        observeFold(activity) { fold = it; requestLayout() }
    }

    override fun onFinishInflate() {
        super.onFinishInflate()
        content = (0 until childCount).map { getChildAt(it) }.single {
            (it.layoutParams as LayoutParams).weight > 0
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        val split = foldPanes(fold, w, h, includeEdge = true)
        if (split == null) {
            actions = null
            list = null
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            return
        }

        val horizontal = fold?.orientation == FoldingFeature.Orientation.HORIZONTAL
        val minimum = ((if (horizontal) 240 else 180) * resources.displayMetrics.density).roundToInt()
        val panes = FoldGeometry.browser(split, horizontal, minimum)
        val primary = panes.first
        actions = primary
        list = panes.second
        // LinearLayout applies its own system padding. Include it once in the temporary specs.
        super.onMeasure(exact(primary.width + paddingLeft + paddingRight),
            exact(primary.height + paddingTop + paddingBottom))
        spacer = content.measuredHeight
        list?.let { content.measure(exact(it.width), exact(it.height)) }
        setMeasuredDimension(w, h)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val pane = actions
        if (pane == null) {
            super.onLayout(changed, l, t, r, b)
            return
        }
        var y = pane.top
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child.visibility == GONE) continue
            val target = list
            if (child === content && target != null) {
                child.layout(target.left, target.top, target.right, target.bottom)
                y += spacer
            } else {
                val lp = child.layoutParams as LayoutParams
                val x = pane.left + lp.leftMargin
                y += lp.topMargin
                child.layout(x, y, x + child.measuredWidth, y + child.measuredHeight)
                y += child.measuredHeight + lp.bottomMargin
            }
        }
    }

    private fun exact(size: Int) = MeasureSpec.makeMeasureSpec(size, MeasureSpec.EXACTLY)
}
