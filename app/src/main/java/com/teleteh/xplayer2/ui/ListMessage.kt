package com.teleteh.xplayer2.ui

import android.app.Activity
import android.view.View
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.teleteh.xplayer2.R

/** What activity_vk_club says in place of its list: that it is empty, or why it could not be loaded. */
internal class ListMessage(activity: Activity, onRetry: () -> Unit) {
    private val box: View = activity.findViewById(R.id.listMessage)
    private val text: TextView = activity.findViewById(R.id.tvEmpty)
    private val retry: View = activity.findViewById(R.id.btnRetry)
    private val list: RecyclerView = activity.findViewById(R.id.rvVideos)
    private val search: TextView = activity.findViewById(R.id.etSearch)

    init {
        retry.setOnClickListener {
            // The button goes away now, and a remote control's focus would jump to the toolbar. The
            // list holds it instead, and hands it to its first row when there is one.
            list.visibility = View.VISIBLE
            if (!retry.isInTouchMode) list.requestFocus()
            onRetry()
        }
    }

    fun hide() {
        box.visibility = View.GONE
        list.visibility = View.VISIBLE
    }

    /** A search among the loaded files has left none of them, or some again. */
    fun showSearch(nothingLeft: Boolean) = if (nothingLeft) show(R.string.search_nothing_found) else hide()

    fun show(message: Int, canRetry: Boolean = false) {
        text.setText(message)
        retry.visibility = if (canRetry) View.VISIBLE else View.GONE
        box.visibility = View.VISIBLE
        // With a remote control there is nothing else on the screen to press, unless a search is
        // being typed.
        val typing = search.isFocused && search.text.isNotEmpty()
        if (canRetry && !retry.isInTouchMode && !typing) retry.requestFocus()
        // The empty list lies behind the button and would catch the arrow keys on their way to it.
        list.visibility = View.INVISIBLE
    }
}
