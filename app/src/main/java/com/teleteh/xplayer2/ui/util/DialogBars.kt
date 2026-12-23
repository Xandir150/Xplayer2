package com.teleteh.xplayer2.ui.util

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

/**
 * Runs [show] for this dialog so that the system bars its [host] screen has hidden stay hidden: a
 * film hides them, and a new window would bring them back over it.
 */
internal fun Dialog.showKeepingBarsHidden(host: Context, show: () -> Unit) {
    val hidden = hiddenBars(host)
    if (hidden == 0) {
        show()
        return
    }
    window?.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
    show()
    window?.let { window ->
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(hidden)
        }
        window.clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
    }
}

private fun hiddenBars(host: Context): Int {
    var current: Context? = host
    while (current != null && current !is Activity) current = (current as? ContextWrapper)?.baseContext
    val decor = (current as? Activity)?.window?.decorView ?: return 0
    val insets = ViewCompat.getRootWindowInsets(decor) ?: return 0
    var hidden = 0
    for (type in intArrayOf(WindowInsetsCompat.Type.statusBars(), WindowInsetsCompat.Type.navigationBars())) {
        if (!insets.isVisible(type)) hidden = hidden or type
    }
    return hidden
}
