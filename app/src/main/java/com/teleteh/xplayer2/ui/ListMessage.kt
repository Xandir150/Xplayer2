package com.teleteh.xplayer2.ui

import android.app.Activity
import android.view.View
import android.widget.TextView
import com.teleteh.xplayer2.R

/** What activity_vk_club says in place of its list: that it is empty, or why it could not be loaded. */
internal class ListMessage(activity: Activity, onRetry: () -> Unit) {
    private val box: View = activity.findViewById(R.id.listMessage)
    private val text: TextView = activity.findViewById(R.id.tvEmpty)
    private val retry: View = activity.findViewById(R.id.btnRetry)

    init {
        retry.setOnClickListener { onRetry() }
    }

    fun hide() {
        box.visibility = View.GONE
    }

    fun show(message: Int, canRetry: Boolean = false) {
        text.setText(message)
        retry.visibility = if (canRetry) View.VISIBLE else View.GONE
        box.visibility = View.VISIBLE
        // With a remote control there is nothing else on the screen to press.
        if (canRetry && !retry.isInTouchMode) retry.requestFocus()
    }
}
