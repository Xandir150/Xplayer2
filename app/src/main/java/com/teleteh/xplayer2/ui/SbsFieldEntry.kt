package com.teleteh.xplayer2.ui

import android.view.inputmethod.InputMethodManager
import android.widget.EditText

/**
 * Typing into a text field of a page while the screen is the 3D pair of the glasses. The system
 * keyboard is one window over both eyes, so there the field opens a question of its own, which is
 * shown to each eye and has [SbsKeyboard] in it. On any other screen the field works as usual.
 */
object SbsFieldEntry {

    /** OK or a tap on [field]: the question in 3D, the system keyboard otherwise. */
    fun attach(field: EditText) {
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
                hint = field.hint
                setText(field.text)
                setSelection(text.length)
            }
            Sbs3dDialog.builder(context)
                .setView(entry)
                .setPositiveButton(android.R.string.ok) { _, _ -> field.setText(entry.text) }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
    }
}
