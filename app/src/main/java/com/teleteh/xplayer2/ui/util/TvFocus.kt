package com.teleteh.xplayer2.ui.util

import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageButton
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import com.google.android.material.floatingactionbutton.FloatingActionButton
import com.teleteh.xplayer2.R

/**
 * Helpers to make D-pad / TV navigation usable and visible. The platform's default focus
 * highlight is too subtle (and custom menu items built from plain TextViews aren't even
 * focusable), so on a TV/box without a touchscreen the selection looks frozen.
 */
object TvFocus {

    /** A TV or a box driven by remote/D-pad rather than touch. */
    fun isTelevision(context: android.content.Context): Boolean {
        val ui = context.getSystemService(android.content.Context.UI_MODE_SERVICE) as? android.app.UiModeManager
        return ui?.currentModeType == android.content.res.Configuration.UI_MODE_TYPE_TELEVISION ||
            !context.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_TOUCHSCREEN)
    }

    /** Return null for normal spatial navigation, including between rows of the same list. */
    internal fun upTarget(page: View, focused: View, activeTab: View): View? {
        if (focused.id in intArrayOf(R.id.etUrl, R.id.btnOpenUrl, R.id.btnOpenFile, R.id.btnOpenRemote) &&
            page.findViewById<View>(focused.id) === focused
        ) return activeTab

        val pcs = page.findViewById<RecyclerView>(R.id.rvPairedPcs)
        if (pcs != null && page.findViewById<View>(R.id.btnFindPc) === focused) {
            if ((pcs.adapter?.itemCount ?: 0) == 0) return activeTab
            val layout = pcs.layoutManager as? LinearLayoutManager ?: return null
            return layout.findViewByPosition(layout.findLastVisibleItemPosition())
        }

        // Network has the URL field above its rows. Let Android reach it before the strip.
        val list = pcs ?: page.findViewById<RecyclerView>(R.id.rvRecent) ?: return null
        val row = list.findContainingItemView(focused) ?: return null
        val position = list.getChildAdapterPosition(row)
        // In a grid the whole first row leads up to the tabs, not only its first card.
        val grid = list.layoutManager as? GridLayoutManager
        val firstRow = if (grid != null && position >= 0) {
            grid.spanSizeLookup.getSpanGroupIndex(position, grid.spanCount) == 0
        } else {
            position == 0
        }
        return activeTab.takeIf { firstRow }
    }

    /** Draw a bright focus ring (foreground) over a control so D-pad selection is obvious. */
    fun ring(v: View) {
        v.foreground = ContextCompat.getDrawable(v.context, R.drawable.tv_focus_ring)
    }

    /** Recursively apply [ring] to every Button / ImageButton under [root]. */
    fun applyToButtons(root: View) {
        if (root is FloatingActionButton) {
            root.foreground = ContextCompat.getDrawable(root.context, R.drawable.pill_focus_ring)
        } else if (root is Button || root is ImageButton) {
            ring(root)
        }
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) applyToButtons(root.getChildAt(i))
        }
    }

    /**
     * The pager keeps its neighbour pages attached beside the visible one, and an arrow key found
     * the buttons there: the focus left the screen. Only the page [current] may take it.
     */
    fun keepOnPage(pager: ViewPager2, current: Int = pager.currentItem) {
        val pages = pager.getChildAt(0) as? RecyclerView ?: return
        for (i in 0 until pages.childCount) {
            val page = pages.getChildAt(i) as? ViewGroup ?: continue
            page.descendantFocusability = if (pages.getChildAdapterPosition(page) == current) {
                ViewGroup.FOCUS_BEFORE_DESCENDANTS
            } else {
                ViewGroup.FOCUS_BLOCK_DESCENDANTS
            }
        }
    }

    /** Make a custom menu item (e.g. a TextView) reachable by D-pad and show focus on it. */
    fun makeFocusableItem(v: View) {
        v.isFocusable = true
        v.isFocusableInTouchMode = false
        ring(v)
    }
}
