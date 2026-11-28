package com.teleteh.xplayer2.ui.util

import android.app.Activity
import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.os.Build
import android.view.Display
import android.content.pm.PackageManager

object DisplayUtils {
    private const val ULTRAWIDE_RATIO = 3.2f // ~32:10..32:9

    /**
     * True when the device's own screen is already the 3D panel. This is the case for companion
     * devices (Pocket TV and similar) whose only display is the glasses: they have no second
     * display and no phone, so a pair in 3D mode shows up as a 32:9 default display.
     */
    fun isPrimaryUltraWide(context: Context): Boolean {
        val m = context.resources.displayMetrics
        return m.heightPixels > 0 && m.widthPixels.toFloat() / m.heightPixels >= ULTRAWIDE_RATIO
    }

    /** What [pickExternal] needs to know about a display — plain values, so it is JVM-testable. */
    data class Candidate(val id: Int, val widthPx: Int, val heightPx: Int, val on: Boolean)

    /**
     * Which of the non-default displays the picture goes to, or null for none.
     *
     * A pair of glasses in its 3D mode is unmistakable — a 32:9 panel — and wins outright. With
     * none, the glasses are in 2D and look like any other screen, so the choice is between
     * whatever else the device has. Two rules then, both learnt from a phone with a small second
     * screen on its back: a display that is switched off cannot take a window at all (the show
     * fails and the film falls back onto the phone, merely mirrored to the glasses), so it is not
     * a candidate; and among those that are on the largest is the one somebody plugged in to
     * watch on. "The first one listed" was the old rule, and the built-in second screen is listed
     * first.
     */
    fun pickExternal(candidates: List<Candidate>): Int? {
        val usable = candidates.filter { it.on && it.widthPx > 0 && it.heightPx > 0 }
        usable.firstOrNull { it.widthPx.toFloat() / it.heightPx >= ULTRAWIDE_RATIO }?.let { return it.id }
        return usable.maxByOrNull { it.widthPx.toLong() * it.heightPx }?.id
    }

    fun findUltraWideExternalDisplay(context: Context): Display? {
        val dm = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        // Prefer presentation displays
        val displays = (dm.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)
            .asList() + dm.displays.asList())
            .distinctBy { it.displayId }
            .filter { it.displayId != Display.DEFAULT_DISPLAY }
        val candidates = displays.map { d ->
            var w = 0
            var h = 0
            try {
                val res = context.createDisplayContext(d).resources.displayMetrics
                w = res.widthPixels
                h = res.heightPixels
            } catch (_: Throwable) {
                val metrics = android.util.DisplayMetrics()
                @Suppress("DEPRECATION") d.getMetrics(metrics)
                w = metrics.widthPixels
                h = metrics.heightPixels
            }
            Candidate(d.displayId, w, h, on = d.isValid && d.state != Display.STATE_OFF)
        }
        val id = pickExternal(candidates) ?: return null
        return displays.firstOrNull { it.displayId == id }
    }

    fun startOnBestDisplay(activity: Activity, intent: Intent) {
        // Always launch on primary display (phone)
        // Video will be shown on external display via Presentation
        try {
            activity.startActivity(intent)
        } catch (e: SecurityException) {
            // URI permission may have expired or be invalid
            // Try without the URI grant flag, or show error
            android.util.Log.e("DisplayUtils", "SecurityException starting activity", e)
            try {
                // Remove URI and try again - user will need to re-select the file
                val fallbackIntent = Intent(intent).apply {
                    data = null
                    clipData = null
                    removeFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                activity.startActivity(fallbackIntent)
                android.widget.Toast.makeText(
                    activity,
                    activity.getString(com.teleteh.xplayer2.R.string.file_unavailable),
                    android.widget.Toast.LENGTH_LONG
                ).show()
            } catch (e2: Exception) {
                android.widget.Toast.makeText(
                    activity,
                    activity.getString(com.teleteh.xplayer2.R.string.file_open_failed, e.message),
                    android.widget.Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    fun startOnPrimaryDisplay(activity: Activity, intent: Intent) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val opts = ActivityOptions.makeBasic().setLaunchDisplayId(Display.DEFAULT_DISPLAY)
            activity.startActivity(intent, opts.toBundle())
        } else {
            activity.startActivity(intent)
        }
    }
}
