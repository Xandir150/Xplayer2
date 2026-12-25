package com.teleteh.xplayer2.player

import android.content.Context
import android.util.AttributeSet
import androidx.appcompat.widget.AppCompatImageView
import com.teleteh.xplayer2.R

/**
 * Blinks in the corner of the screen while the link is too weak for the full quality of a PC's
 * picture. Every change of it redraws the window over the picture: so it steps between bright and
 * faint once a second instead of fading.
 */
class LowSignalView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) :
    AppCompatImageView(context, attrs) {

    private val blink = object : Runnable {
        override fun run() {
            alpha = if (alpha == 1f) FAINT else 1f
            postDelayed(this, STEP_MS)
        }
    }

    init {
        setImageResource(R.drawable.ic_low_signal_24)
        setBackgroundResource(R.drawable.bg_glasses_note)
        val pad = (6 * resources.displayMetrics.density).toInt()
        setPadding(pad, pad, pad, pad)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        visibility = GONE
    }

    fun show(low: Boolean) {
        val wanted = if (low) VISIBLE else GONE
        if (visibility == wanted) return
        visibility = wanted
        restart()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        restart()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(blink)
        super.onDetachedFromWindow()
    }

    private fun restart() {
        removeCallbacks(blink)
        alpha = 1f
        if (visibility == VISIBLE && isAttachedToWindow) postDelayed(blink, STEP_MS)
    }

    private companion object {
        const val STEP_MS = 1_000L
        const val FAINT = 0.3f
    }
}
