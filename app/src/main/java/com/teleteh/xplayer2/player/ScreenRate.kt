package com.teleteh.xplayer2.player

import android.content.Context
import android.graphics.Color
import android.os.Build
import android.util.Log
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import androidx.annotation.RequiresApi
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The refresh rate the phone's screen should have while a film is in the glasses.
 *
 * Android refreshes the glasses in step with the phone. At the 60 Hz of a still remote, 24 frames a
 * second move by 33 and 50 ms in turn; at 48 Hz, always by 42.
 */
internal object ScreenRate {
    /** The remote's own movements have to look right as well. */
    private const val LEAST = 47f
    /** 23.976 frames on a screen with 48 Hz: a step differs once in 40 seconds. */
    private const val SAME = 0.003f

    /** The lowest of the [offered] rates that shows each frame equally long, or 0 if there is none. */
    fun forFilm(film: Float, offered: Collection<Float>): Float {
        if (film <= 0f) return 0f
        return offered.filter { rate ->
            val times = (rate / film).roundToInt()
            rate >= LEAST && times >= 1 && abs(rate / film / times - 1f) < SAME
        }.minOrNull() ?: 0f
    }
}

/**
 * One dark pixel on the remote that asks the system for a [ScreenRate]. The system goes by what the
 * surfaces on the phone itself ask for: neither the film's surface in the glasses nor the
 * window's preferredRefreshRate has any effect (Samsung S23 Ultra, Android 17).
 */
@RequiresApi(Build.VERSION_CODES.R)
internal class ScreenRateView(context: Context) : SurfaceView(context), SurfaceHolder.Callback {
    private var asked = 0f

    init {
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        holder.addCallback(this)
    }

    fun show(film: Float) {
        val modes = display?.supportedModes ?: return
        val now = display.mode
        val rate = ScreenRate.forFilm(film, modes.filter {
            it.physicalWidth == now.physicalWidth && it.physicalHeight == now.physicalHeight
        }.map { it.refreshRate })
        if (rate == asked) return
        asked = rate
        ask()
    }

    private fun ask() {
        val surface = holder.surface?.takeIf { it.isValid } ?: return
        try {
            surface.setFrameRate(
                asked,
                if (asked > 0f) Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE
                else Surface.FRAME_RATE_COMPATIBILITY_DEFAULT,
            )
            Log.i("ScreenRate", "Asked for $asked Hz")
        } catch (_: IllegalStateException) {
            // The surface has just gone. The next one asks on its own.
        }
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        // Without a picture the surface does not count.
        val canvas = try { holder.lockCanvas() } catch (_: RuntimeException) { null } ?: return
        canvas.drawColor(Color.BLACK)
        try { holder.unlockCanvasAndPost(canvas) } catch (_: RuntimeException) { return }
        ask()
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit
    override fun surfaceDestroyed(holder: SurfaceHolder) = Unit
}
