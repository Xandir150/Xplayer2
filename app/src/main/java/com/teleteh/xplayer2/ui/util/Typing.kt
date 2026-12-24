package com.teleteh.xplayer2.ui.util

import android.content.Context
import android.provider.Settings
import com.teleteh.xplayer2.ui.SbsKeyboard
import com.teleteh.xplayer2.ui.Sbs3dDialog

/** When a text field gets the app's own [SbsKeyboard] in place of the system one. */
object Typing {

    /** In 3D the system keyboard is one window over both eyes; a few cannot be worked by keys. */
    fun needsOwnKeyboard(context: Context): Boolean =
        Sbs3dDialog.isUltraWide(context) || systemKeyboardIgnoresKeys(context)

    /**
     * The keyboard of the Android sources takes no notice of the arrows: they move the page behind
     * it, and OK presses whatever they reached there. On a phone that is no matter. XREAL Beam and
     * many boxes ship it and have no touch screen, so nothing could be typed on them. The keyboards
     * of Google TV and of other makers have their own names and are left in charge.
     */
    fun systemKeyboardIgnoresKeys(context: Context): Boolean = systemKeyboardIgnoresKeys(
        TvFocus.hasTouchscreen(context),
        Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
    )

    internal fun systemKeyboardIgnoresKeys(hasTouchscreen: Boolean, inputMethod: String?): Boolean =
        !hasTouchscreen && inputMethod?.startsWith("com.android.inputmethod.latin/") == true
}
