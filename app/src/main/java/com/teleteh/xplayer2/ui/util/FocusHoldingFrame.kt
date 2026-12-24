package com.teleteh.xplayer2.ui.util

import android.content.Context
import android.util.AttributeSet
import android.view.FocusFinder
import android.view.View
import android.widget.FrameLayout

/** A menu inside the window of what it covers: the arrows stay in it until it is closed. */
class FocusHoldingFrame(context: Context, attrs: AttributeSet?) : FrameLayout(context, attrs) {
    override fun focusSearch(focused: View?, direction: Int): View? =
        FocusFinder.getInstance().findNextFocus(this, focused, direction)
}
