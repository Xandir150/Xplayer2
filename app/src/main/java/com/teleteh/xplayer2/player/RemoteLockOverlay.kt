package com.teleteh.xplayer2.player

import android.app.Activity
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.teleteh.xplayer2.R
import kotlin.math.hypot

/**
 * The remote's lock screen: the phone looks switched off and ignores touches, but stays awake and
 * goes on feeding the glasses.
 *
 * Switching the phone's screen off for real is not available to us — the power button puts the
 * whole device to sleep, and the DisplayPort output the glasses live on goes with it. What other
 * apps that "keep running with the screen off" actually do is this: paint the screen black (on an
 * OLED panel a black pixel is an unlit one), drop the backlight to its floor, hide the system
 * bars, and swallow every touch except one deliberate gesture.
 *
 * It differs from [RemoteScreenDim], which also goes black, in the one way that matters in a
 * pocket or on a tray table: the dim wakes on *any* touch, so a brush against the glass lights the
 * remote and the next brush presses something. This wakes only when the lock in the middle is
 * pressed and held for [HOLD_MS] — long enough, and in a small enough place, that it does not
 * happen by accident.
 *
 * The lock stays faintly visible so it can be found in the dark; any touch brightens it and shows
 * what to do for a couple of seconds.
 */
class RemoteLockOverlay(
    private val activity: Activity,
    private val onHaptic: () -> Unit,
    private val onUnlocked: () -> Unit,
) {
    var isLocked = false
        private set

    private val handler = Handler(Looper.getMainLooper())
    private var root: FrameLayout? = null
    private var icon: ImageView? = null
    private var hint: TextView? = null
    private var holding = false

    private val unlockRunnable = Runnable { if (holding) unlock() }
    private val restRunnable = Runnable {
        icon?.animate()?.alpha(REST_ALPHA)?.setDuration(400)?.start()
        hint?.animate()?.alpha(0f)?.setDuration(400)?.start()
    }

    private fun ensureViews() {
        if (root != null) return
        val content = activity.findViewById<View>(android.R.id.content) as? ViewGroup ?: return
        val d = activity.resources.displayMetrics.density
        val lock = ImageView(activity).apply {
            setImageResource(R.drawable.ic_lock_24)
            alpha = REST_ALPHA
            layoutParams = LinearLayout.LayoutParams((ICON_DP * d).toInt(), (ICON_DP * d).toInt())
        }
        val text = TextView(activity).apply {
            setText(R.string.remote_lock_hint)
            setTextColor(Color.WHITE)
            textSize = 14f
            alpha = 0f
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = (16 * d).toInt() }
        }
        val column = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            addView(lock)
            addView(text)
        }
        val frame = FrameLayout(activity).apply {
            setBackgroundColor(Color.BLACK)
            visibility = View.GONE
            // Sits above everything and takes every touch, so nothing under it can be reached
            // even if an event slipped past the activity's own dispatch.
            isClickable = true
            isFocusable = true
            addView(
                column,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER
                )
            )
        }
        content.addView(
            frame,
            ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )
        root = frame
        icon = lock
        hint = text
    }

    fun lock() {
        ensureViews()
        if (isLocked) return
        isLocked = true
        holding = false
        root?.visibility = View.VISIBLE
        root?.bringToFront()
        apply()
        // Say what to do once, then settle to the faint lock.
        nudge()
    }

    /** The window is going away or to the background: drop a half-made unlock and the pending rest. */
    fun onPause() {
        cancelHold()
        handler.removeCallbacks(restRunnable)
    }

    /** Put the black screen and the floor backlight back after the window was paused. */
    fun reapply() {
        if (isLocked) {
            apply()
            nudge()
        }
    }

    private fun apply() {
        activity.window.attributes = activity.window.attributes.apply {
            screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_OFF
        }
        setSystemBarsHidden(true)
    }

    fun unlock() {
        if (!isLocked) return
        isLocked = false
        holding = false
        handler.removeCallbacks(unlockRunnable)
        handler.removeCallbacks(restRunnable)
        icon?.animate()?.cancel()
        icon?.scaleX = 1f
        icon?.scaleY = 1f
        root?.visibility = View.GONE
        activity.window.attributes = activity.window.attributes.apply {
            screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        }
        setSystemBarsHidden(false)
        onHaptic()
        onUnlocked()
    }

    /** Every touch while locked comes here and goes no further. */
    fun onTouch(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                nudge()
                if (onLock(ev)) {
                    holding = true
                    onHaptic()
                    icon?.animate()?.scaleX(1.35f)?.scaleY(1.35f)?.setDuration(HOLD_MS)?.start()
                    handler.postDelayed(unlockRunnable, HOLD_MS)
                }
            }
            MotionEvent.ACTION_MOVE -> if (holding && !onLock(ev)) cancelHold()
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> cancelHold()
        }
        return true
    }

    private fun cancelHold() {
        if (!holding) return
        holding = false
        handler.removeCallbacks(unlockRunnable)
        icon?.animate()?.scaleX(1f)?.scaleY(1f)?.setDuration(150)?.start()
    }

    private fun nudge() {
        handler.removeCallbacks(restRunnable)
        icon?.animate()?.alpha(1f)?.setDuration(120)?.start()
        hint?.animate()?.alpha(0.8f)?.setDuration(120)?.start()
        handler.postDelayed(restRunnable, NUDGE_MS)
    }

    private fun onLock(ev: MotionEvent): Boolean {
        val v = icon ?: return false
        val loc = IntArray(2)
        v.getLocationOnScreen(loc)
        val cx = loc[0] + v.width / 2f
        val cy = loc[1] + v.height / 2f
        val reach = HIT_DP * activity.resources.displayMetrics.density
        return hypot(ev.rawX - cx, ev.rawY - cy) <= reach
    }

    private fun setSystemBarsHidden(hidden: Boolean) {
        val window = activity.window ?: return
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        if (hidden) {
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    private companion object {
        /** How long the lock must be held. Long enough not to happen in a pocket. */
        const val HOLD_MS = 1200L

        /** How long the lock stays bright, and the instruction visible, after a touch. */
        const val NUDGE_MS = 2500L

        /** The lock at rest: findable in a dark cabin, not a light in it. */
        const val REST_ALPHA = 0.22f
        const val ICON_DP = 56f

        /** Reach of the hold around the lock's centre — a thumb, not a fingertip. */
        const val HIT_DP = 64f
    }
}
