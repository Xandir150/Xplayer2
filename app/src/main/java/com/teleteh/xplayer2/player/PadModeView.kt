package com.teleteh.xplayer2.player

import android.content.Context
import android.util.AttributeSet
import androidx.appcompat.widget.AppCompatImageView
import com.teleteh.xplayer2.R

/** Shows for a moment that a controller has become the mouse of the PC, or a controller again. */
class PadModeView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) :
    AppCompatImageView(context, attrs) {

    private val hide = Runnable { visibility = GONE }

    init {
        setBackgroundResource(R.drawable.bg_glasses_note)
        val pad = (10 * resources.displayMetrics.density).toInt()
        setPadding(pad, pad, pad, pad)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        visibility = GONE
    }

    fun show(isMouse: Boolean) {
        setImageResource(if (isMouse) R.drawable.ic_mouse_24 else R.drawable.ic_gamepad_24)
        visibility = VISIBLE
        removeCallbacks(hide)
        postDelayed(hide, SHOWN_MS)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(hide)
        visibility = GONE
        super.onDetachedFromWindow()
    }

    private companion object {
        const val SHOWN_MS = 2_500L
    }
}
