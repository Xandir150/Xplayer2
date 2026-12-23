package com.teleteh.xplayer2.ui.util

import android.view.View
import android.widget.ScrollView

/** What a page shows while it has no rows: a picture, then what can be done. */
object EmptyPage {
    /** The room in which the picture and both buttons stand without scrolling. */
    private const val PICTURE_NEEDS_DP = 340

    /**
     * The picture is decoration: where [page] is low (the 3D screen, a split window) it gives its
     * room to the buttons. Followed at every layout, for these windows change under a live page.
     */
    fun keepButtonsInSight(page: ScrollView, picture: View) {
        page.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            val room = page.height - page.paddingTop - page.paddingBottom
            val low = room < PICTURE_NEEDS_DP * page.resources.displayMetrics.density
            val wanted = if (low) View.GONE else View.VISIBLE
            // Posted: a view must not change its size in the middle of a layout.
            if (picture.visibility != wanted) picture.post { picture.visibility = wanted }
        }
    }
}
