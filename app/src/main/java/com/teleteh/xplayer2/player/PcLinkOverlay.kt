package com.teleteh.xplayer2.player

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.graphics.toColorInt
import com.teleteh.xplayer2.R
import com.teleteh.xplayer2.ui.SbsMirrorLayout
import com.teleteh.xplayer2.ui.util.TvFocus

/**
 * What lies over the PC's picture in the player's own window: the connection's state, the sound
 * switch, and behind a tap on the state a latency and throughput readout. Drawn once for each eye
 * when the glasses are the only screen.
 */
internal class PcLinkOverlay private constructor(
    activity: Activity,
    onMute: () -> Unit,
    /** A long press on the state. False when there is nothing to re-centre. */
    onRecenter: () -> Boolean,
    /** The readout; true for the first one after a pause. */
    private val debugText: (first: Boolean) -> String
) {
    private val uiHandler = Handler(Looper.getMainLooper())
    private val pad = (12 * activity.resources.displayMetrics.density).toInt()

    private val status = TextView(activity).apply {
        styleChip()
        // The overlay is also the toggle: there is no other UI in this mode, and the debug
        // readout is exactly what a "why is it laggy?" report needs.
        setOnClickListener { toggleDebug() }
        // …and the re-center handle: long-press snaps the world-fixed desktop back to dead
        // ahead (gyro yaw drifts over a long session). Harmless no-op on the phone fallback.
        setOnLongClickListener { onRecenter() }
    }

    // The mute control. Its own tap target opposite the status line: the status line is
    // already the debug toggle, and muting must never be one mis-tap away from that.
    private val audio = TextView(activity).apply {
        styleChip()
        visibility = View.GONE
        setOnClickListener { onMute() }
    }

    private val debug = TextView(activity).apply {
        setTextColor("#80FF80".toColorInt())
        setBackgroundColor("#B0000000".toColorInt())
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        typeface = Typeface.MONOSPACE
        setPadding(pad, pad / 2, pad, pad / 2)
        visibility = View.GONE
    }

    private val lowSignal = LowSignalView(activity)

    private val padMode = PadModeView(activity)

    private val view: View

    init {
        val chips = FrameLayout(activity)
        chips.addView(status, at(Gravity.TOP or Gravity.START))
        chips.addView(audio, at(Gravity.TOP or Gravity.END))
        chips.addView(debug, at(Gravity.BOTTOM or Gravity.START))
        val density = activity.resources.displayMetrics.density
        chips.addView(lowSignal, at(Gravity.BOTTOM or Gravity.END).apply {
            width = (40 * density).toInt()
            height = width
            // Above where the PC's taskbar usually is, with its clock.
            bottomMargin = (44 * density).toInt()
        })
        chips.addView(padMode, at(Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            width = (64 * density).toInt()
            height = width
            bottomMargin = (44 * density).toInt()
        })
        // Out of reach of the focus until a remote asks: the first view able to take it would get it at
        // once and stand bright, ringed, over the desktop for the whole session.
        listOf(status, audio).forEach { chip ->
            chip.isFocusable = false
            chip.setOnFocusChangeListener { v, _ -> dim(v, v.tag == true) }
        }
        view = SbsMirrorLayout(activity).apply {
            addView(chips)
            attachOverlay()
        }
    }

    private fun TextView.styleChip() {
        TvFocus.ring(this)
        setTextColor(Color.WHITE)
        setBackgroundColor("#B0000000".toColorInt())
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        setPadding(pad, pad / 2, pad, pad / 2)
        isClickable = true
    }

    private fun at(where: Int) = FrameLayout.LayoutParams(
        ViewGroup.LayoutParams.WRAP_CONTENT,
        ViewGroup.LayoutParams.WRAP_CONTENT
    ).apply {
        gravity = where
        setMargins(pad, pad, pad, pad)
    }

    fun showStatus(text: String, dim: Boolean) {
        status.text = text
        // Dimmed = "everything is fine": still there (and still tappable) but out of the way of
        // the picture. Anything else stays fully legible.
        dim(status, dim)
    }

    fun showLowSignal(low: Boolean) = lowSignal.show(low)

    fun showPadMode(isMouse: Boolean) = padMode.show(isMouse)

    /**
     * Shows the speaker button only while there is audio to mute — a PC that sends none (an older
     * server, or one whose capture failed) gets no dead control, and the debug overlay is where
     * "why is there no sound" is answered.
     *
     * Muted stays visible: it is the one state the user has to be able to undo. So does the moment
     * after unmuting, when the PC has stopped sending and its answer is still on the wire — see
     * [PcLinkAudioRouting].
     */
    fun showAudio(visible: Boolean, muted: Boolean) {
        audio.visibility = if (visible) View.VISIBLE else View.GONE
        if (!visible) return
        audio.setText(if (muted) R.string.pclink_audio_muted else R.string.pclink_audio_on)
        dim(audio, !muted)
    }

    /**
     * The remote's way to the two buttons: the first press only shows where it stands, and after a
     * few quiet seconds the buttons go back to their faint selves.
     * True when the press was spent on that.
     */
    fun wake(keyCode: Int): Boolean {
        val arrow = keyCode in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_CENTER
        if (!arrow && keyCode != KeyEvent.KEYCODE_ENTER) return false
        val chips = listOf(audio, status).filter { it.visibility == View.VISIBLE }
        if (chips.isEmpty()) return false
        uiHandler.removeCallbacks(rest)
        uiHandler.postDelayed(rest, AWAKE_MS)
        if (chips.any { it.isFocused }) return false
        chips.forEach { it.isFocusable = true }
        chips.first().requestFocus()
        return true
    }

    private val rest = Runnable { listOf(audio, status).forEach { it.isFocusable = false } }

    /** Faint over the picture while all is well, but never while the remote stands on it. */
    private fun dim(chip: View, dim: Boolean) {
        chip.tag = dim
        chip.alpha = if (dim && !chip.isFocused) 0.35f else 1f
    }

    private fun toggleDebug() {
        if (debug.visibility == View.VISIBLE) {
            debug.visibility = View.GONE
            pauseDebug()
        } else {
            debug.visibility = View.VISIBLE
            resumeDebug()
        }
    }

    private var debugTicker: Runnable? = null

    /** Updates the readout again, if it is open. */
    fun resumeDebug() {
        if (debug.visibility != View.VISIBLE) return
        pauseDebug()
        val tick = object : Runnable {
            private var first = true
            override fun run() {
                debug.text = debugText(first)
                first = false
                uiHandler.postDelayed(this, DEBUG_INTERVAL_MS)
            }
        }
        debugTicker = tick
        uiHandler.post(tick)
    }

    fun pauseDebug() {
        debugTicker?.let { uiHandler.removeCallbacks(it) }
        debugTicker = null
    }

    fun remove() {
        pauseDebug()
        uiHandler.removeCallbacks(rest)
        (view.parent as? ViewGroup)?.removeView(view)
    }

    companion object {
        private const val DEBUG_INTERVAL_MS = 500L
        private const val AWAKE_MS = 6000L

        /** Puts it over everything in [activity]'s window; null when there is no window yet. */
        fun show(
            activity: Activity,
            onMute: () -> Unit,
            onRecenter: () -> Boolean,
            debugText: (first: Boolean) -> String
        ): PcLinkOverlay? {
            val root = activity.findViewById<ViewGroup>(android.R.id.content) ?: return null
            return PcLinkOverlay(activity, onMute, onRecenter, debugText).also { root.addView(it.view) }
        }
    }
}
