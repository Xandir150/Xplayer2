package com.teleteh.xplayer2.ui.util

import android.view.KeyEvent
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.core.view.doOnLayout
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.snackbar.Snackbar
import com.teleteh.xplayer2.R

/**
 * "Deleted — Undo" under a list.
 *
 * With a remote the selection goes to Undo at once: from the middle of a long list no arrow would
 * reach it in time. Any arrow or Back leads from there to the row that took the deleted one's place.
 */
object UndoBar {
    private const val TOUCH_MS = 5_000
    private const val REMOTE_MS = 10_000

    /**
     * Call it right after the row was taken out of the list; the list may show that a moment later.
     * Not from the commit callback of `submitList`: the next `submitList` can cancel that one, and a
     * deletion without a way back is worse than a bar that comes early.
     *
     * @param position where the row was.
     * @param whenEmpty takes the selection when the list has no rows left.
     * @param undo puts the row back, then calls `shown` once the list has it.
     * @param gone the time to undo is over.
     * @param above what the bar must not cover.
     */
    fun show(
        activity: ComponentActivity,
        list: RecyclerView,
        position: Int,
        text: CharSequence,
        whenEmpty: () -> View?,
        undo: (shown: () -> Unit) -> Unit,
        gone: () -> Unit = {},
        above: View? = activity.findViewById(R.id.bottomBar),
    ) {
        val remote = !list.isInTouchMode
        val bar = Snackbar.make(list, text, if (remote) REMOTE_MS else TOUCH_MS)
        val button = bar.view.findViewById<View>(com.google.android.material.R.id.snackbar_action)
        val back = object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() = bar.dismiss()
        }
        bar.setAnchorView(above?.takeIf { it.isShown })
            .setAction(R.string.undo) {
                // At once, or the focus leaves with the bar; and again when the row is back.
                if (remote) focusRow(list, position, whenEmpty)
                undo { if (remote) focusRow(list, position, whenEmpty) }
            }
            .addCallback(object : Snackbar.Callback() {
                override fun onDismissed(bar: Snackbar?, event: Int) {
                    back.remove()
                    if (event == DISMISS_EVENT_ACTION) return
                    if (button?.isFocused == true) focusRow(list, position, whenEmpty)
                    gone()
                }
            })
        if (remote && button != null) {
            (button as? MaterialButton)?.let(TvFocus::outline)
            button.setOnFocusChangeListener { _, focused -> back.isEnabled = focused }
            button.setOnKeyListener { _, keyCode, event ->
                val arrow = keyCode in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_RIGHT
                if (arrow && event.action == KeyEvent.ACTION_DOWN) focusRow(list, position, whenEmpty)
                arrow
            }
            activity.onBackPressedDispatcher.addCallback(back)
            bar.view.doOnLayout { it.post { button.requestFocus() } }
        }
        bar.show()
    }

    /** The row now at [position], or the last one. It may need a layout pass to exist. */
    private fun focusRow(list: RecyclerView, position: Int, whenEmpty: () -> View?, tries: Int = 5) {
        val index = rowAfterDelete(position, list.adapter?.itemCount ?: 0)
        if (index < 0) {
            whenEmpty()?.requestFocus()
            return
        }
        val row = list.findViewHolderForAdapterPosition(index)?.itemView
        if (row != null && row.requestFocus()) return
        // A heading or a note has taken the row's place: the nearest row that can be chosen.
        if (row != null && !row.hasFocusable()) {
            val near = (index - 1 downTo 0) + (index + 1 until (list.adapter?.itemCount ?: 0))
            if (near.any { list.findViewHolderForAdapterPosition(it)?.itemView?.requestFocus() == true }) return
            if (tries == 0) whenEmpty()?.requestFocus()
        }
        if (tries == 0 || !list.isAttachedToWindow) return
        if (row == null) list.scrollToPosition(index)
        list.postOnAnimation { focusRow(list, position, whenEmpty, tries - 1) }
    }

    internal fun rowAfterDelete(position: Int, count: Int): Int =
        if (count <= 0) -1 else position.coerceIn(0, count - 1)
}
