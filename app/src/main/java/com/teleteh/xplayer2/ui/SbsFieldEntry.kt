package com.teleteh.xplayer2.ui

import android.view.View
import android.view.ViewTreeObserver
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import com.teleteh.xplayer2.ui.util.Typing

/**
 * Typing into a text field of a page where the system keyboard will not do: while the screen is the
 * 3D pair of the glasses, or where that keyboard ignores the keys (see [Typing]). There the field
 * opens a question of its own, with [SbsKeyboard] in it, shown to each eye in 3D. Anywhere else the
 * field works as usual.
 */
object SbsFieldEntry {

    /** OK or a tap on [field]: the question with our keyboard, or the system keyboard. */
    fun attach(field: EditText) {
        followScreen(field)
        field.setOnClickListener {
            val context = field.context
            if (!Typing.needsOwnKeyboard(context)) {
                // With a click listener on it, OK no longer brings the keyboard up by itself.
                // Asked for by the person, as the field itself would: a box remote counts as a keyboard,
                // and an implicit request is refused then.
                context.getSystemService(InputMethodManager::class.java)?.showSoftInput(field, 0)
                return@setOnClickListener
            }
            val entry = EditText(context).apply {
                setSingleLine()
                inputType = field.inputType
                setText(field.text)
                setSelection(text.length)
            }
            // The keyboard's question gives the spare height to its view: one line stays one line in a box.
            val box = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(entry, LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            }
            Sbs3dDialog.builder(context)
                .setTitle(field.hint)
                .setView(box)
                .setPositiveButton(android.R.string.ok) { _, _ -> field.setText(entry.text) }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
    }

    /**
     * With our keyboard a tap must be a click at once: a field that takes the focus by touch spends
     * the first tap on that, and the focus alone would bring the system keyboard up. Looked at on each
     * layout of the window, since the glasses change between 2D and 3D under a living screen and the
     * field, drawn into one half of the pair, keeps its own bounds.
     */
    private fun followScreen(field: EditText) {
        val follow = ViewTreeObserver.OnGlobalLayoutListener {
            val own = Typing.needsOwnKeyboard(field.context)
            if (field.isFocusableInTouchMode == own) field.isFocusableInTouchMode = !own
            field.showSoftInputOnFocus = !own
        }
        field.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = v.viewTreeObserver.addOnGlobalLayoutListener(follow)
            override fun onViewDetachedFromWindow(v: View) = v.viewTreeObserver.removeOnGlobalLayoutListener(follow)
        })
        if (field.isAttachedToWindow) field.viewTreeObserver.addOnGlobalLayoutListener(follow)
    }
}
