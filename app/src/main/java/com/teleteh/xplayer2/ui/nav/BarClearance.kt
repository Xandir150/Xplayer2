package com.teleteh.xplayer2.ui.nav

import android.view.View
import android.view.ViewGroup
import androidx.core.view.marginBottom
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.recyclerview.widget.RecyclerView
import com.teleteh.xplayer2.R

/**
 * The pages run behind the floating bar, so their ends need room above it. A view asks for that
 * room with a tag in its layout: [PADDING] for a list or a page that scrolls under the bar,
 * [MARGIN] for a button that must stay above it.
 */
internal object BarClearance {
    const val PADDING = "barPadding"
    const val MARGIN = "barMargin"

    fun apply(view: View, clearance: Int) {
        when (view.tag) {
            PADDING -> view.updatePadding(bottom = base(view) { view.paddingBottom } + clearance)
            MARGIN -> {
                val base = base(view) { view.marginBottom }
                view.updateLayoutParams<ViewGroup.MarginLayoutParams> { bottomMargin = base + clearance }
            }
        }
        if (view is ViewGroup && view !is RecyclerView) {
            for (i in 0 until view.childCount) apply(view.getChildAt(i), clearance)
        }
    }

    /** The value of the layout, remembered before the first change. */
    private fun base(view: View, current: () -> Int): Int =
        view.getTag(R.id.tag_bar_base) as? Int
            ?: current().also { view.setTag(R.id.tag_bar_base, it) }
}
