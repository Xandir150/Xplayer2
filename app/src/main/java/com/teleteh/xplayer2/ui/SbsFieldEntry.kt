package com.teleteh.xplayer2.ui

import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout

/**
 * Typing into a text field of a page while the screen is the 3D pair of the glasses. The system
 * keyboard is one window over both eyes, so there the field opens a question of its own, which is
 * shown to each eye and has [SbsKeyboard] in it. On any other screen the field works as usual.
 */
object SbsFieldEntry {

    /** OK or a tap on [field]: the question in 3D, the system keyboard otherwise. */
    fun attach(field: EditText) {
        // A tap or a mouse click focuses the field, and focus alone brings the system keyboard up.
        // Looked at on each layout: the glasses change between 2D and 3D under a living screen.
        field.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            field.showSoftInputOnFocus = !Sbs3dDialog.isUltraWide(field.context)
        }
        field.setOnClickListener {
            val context = field.context
            if (!Sbs3dDialog.isUltraWide(context)) {
                // With a click listener on it, OK no longer brings the keyboard up by itself.
                context.getSystemService(InputMethodManager::class.java)
                    ?.showSoftInput(field, InputMethodManager.SHOW_IMPLICIT)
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
}
