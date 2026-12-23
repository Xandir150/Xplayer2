package com.teleteh.xplayer2.ui.util

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.teleteh.xplayer2.R
import com.teleteh.xplayer2.ui.Sbs3dDialog
import com.teleteh.xplayer2.ui.SbsMirrorLayout
import java.lang.ref.WeakReference

/**
 * A short message, as a toast, that can be read on a screen which shows the two eyes side by side.
 *
 * The system draws a toast once, in the middle: there half of it reaches each eye. On such a screen
 * the message is drawn in the app's own window, once for each eye, and it follows the user to the
 * next screen of the app. Anywhere else it is an ordinary toast. Main thread only.
 */
object AppNotice : Application.ActivityLifecycleCallbacks {
    private const val SHORT_MS = 2_500L
    private const val LONG_MS = 4_500L

    private var front: WeakReference<Activity>? = null
    private var holder: WeakReference<Activity>? = null
    private var shown: View? = null
    private var message: CharSequence? = null
    private val handler = Handler(Looper.getMainLooper())
    private val clear = Runnable {
        message = null
        remove()
    }

    fun show(context: Context, text: CharSequence, length: Int = Toast.LENGTH_SHORT) {
        // The screen in front, not the caller's: a late message from one behind would be drawn unseen.
        val target = front?.get()?.takeUnless { it.isFinishing || it.isDestroyed }
            ?: activityOf(context)?.takeUnless { it.isFinishing || it.isDestroyed }
        if (target == null || !Sbs3dDialog.isUltraWide(target)) {
            Toast.makeText(context, text, length).show()
            return
        }
        message = text
        handler.removeCallbacks(clear)
        handler.postAtTime(clear, SystemClock.uptimeMillis() + if (length == Toast.LENGTH_LONG) LONG_MS else SHORT_MS)
        draw(target)
    }

    fun show(context: Context, text: Int, length: Int = Toast.LENGTH_SHORT) =
        show(context, context.getString(text), length)

    private fun activityOf(context: Context): Activity? {
        var current: Context? = context
        while (current != null && current !is Activity) current = (current as? ContextWrapper)?.baseContext
        return current as? Activity
    }

    private fun draw(activity: Activity) {
        remove()
        val text = message ?: return
        val decor = activity.window?.decorView as? ViewGroup ?: return
        val metrics = activity.resources.displayMetrics
        fun dp(value: Int) = (value * metrics.density).toInt()
        val label = TextView(activity).apply {
            this.text = text
            textSize = 16f
            gravity = Gravity.CENTER
            maxLines = 4
            maxWidth = (metrics.widthPixels / 2 * 0.8f).toInt()
            setTextColor(ContextCompat.getColor(activity, R.color.rc_on_surface))
            setPadding(dp(20), dp(12), dp(20), dp(12))
            background = GradientDrawable().apply {
                setColor(ContextCompat.getColor(activity, R.color.rc_row))
                setStroke(dp(1), ContextCompat.getColor(activity, R.color.rc_outline))
                cornerRadius = dp(24).toFloat()
            }
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        val eye = FrameLayout(activity).apply {
            addView(label, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.CENTER_HORIZONTAL,
                // Near the top: the bottom is where a film's subtitles and time stand.
            ).apply { topMargin = metrics.heightPixels / 6 })
        }
        val mirror = SbsMirrorLayout(activity).apply {
            forceMirror = true
            addView(eye)
            attachOverlay()
        }
        decor.addView(mirror, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        shown = mirror
        holder = WeakReference(activity)
    }

    private fun remove() {
        shown?.let { (it.parent as? ViewGroup)?.removeView(it) }
        shown = null
        holder = null
    }

    override fun onActivityResumed(activity: Activity) {
        front = WeakReference(activity)
        if (message != null && holder?.get() !== activity && Sbs3dDialog.isUltraWide(activity)) draw(activity)
    }

    override fun onActivityPaused(activity: Activity) {
        if (front?.get() === activity) front = null
    }

    override fun onActivityDestroyed(activity: Activity) {
        if (holder?.get() === activity) remove()
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivityStarted(activity: Activity) = Unit
    override fun onActivityStopped(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
}
