package com.teleteh.xplayer2.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.Region
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewParent
import android.widget.CheckBox
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.teleteh.xplayer2.R
import com.teleteh.xplayer2.ui.util.DisplayUtils
import com.teleteh.xplayer2.ui.util.TvFocus

/**
 * Mirrors its content side-by-side across a wide (e.g., 32:9) screen for SBS UI.
 * - Draws the child twice: left and right halves.
 * - Remaps touch input from the right half into the left-half coordinates.
 * - Mirrors ultra-wide panels automatically. Browsers can also opt in via the toolbar.
 *
 * Assumes a single child (like FrameLayout).
 */
class SbsMirrorLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : ViewGroup(context, attrs) {

    internal var forceMirror = false
        set(value) {
            field = value
            requestLayout()
            overlay?.invalidate()
            post(::syncStatusBar)
        }
    private var toggle: CheckBox? = null
    private var primaryUltraWide = false
    val isMirroring: Boolean get() = forceMirror || primaryUltraWide
    private var overlay: MirrorOverlayView? = null

    override fun onFinishInflate() {
        super.onFinishInflate()
        toggle = findViewById<CheckBox>(R.id.sbsToggle)?.apply {
            primaryUltraWide = DisplayUtils.isPrimaryUltraWide(context)
            TvFocus.ring(this)
            setOnCheckedChangeListener { _, checked -> forceMirror = checked }
        }
        attachOverlay()
    }

    /** Adds the mirror overlay. Inflation does it; code that builds this layout calls it once the content is in. */
    fun attachOverlay() {
        if (overlay == null) {
            overlay = MirrorOverlayView(context)
            addView(overlay, generateDefaultLayoutParams())
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        toggle?.let {
            primaryUltraWide = DisplayUtils.isPrimaryUltraWide(context)
            it.visibility = if (primaryUltraWide) GONE else VISIBLE
        }
        val child = contentChild()
        if (child != null) {
            if (shouldMirror(w, h)) {
                val halfSpec = MeasureSpec.makeMeasureSpec(w / 2, MeasureSpec.EXACTLY)
                measureChildWithMargins(child, halfSpec, 0, heightMeasureSpec, 0)
            } else {
                measureChildWithMargins(child, widthMeasureSpec, 0, heightMeasureSpec, 0)
            }
        }
        // Overlay always matches parent
        overlay?.measure(
            MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY)
        )
        setMeasuredDimension(w, h)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val child = contentChild() ?: return
        val w = r - l
        val h = b - t
        if (shouldMirror(w, h)) {
            val left = paddingLeft
            val top = paddingTop
            val right = left + (w / 2) - paddingRight
            val bottom = h - paddingBottom
            child.layout(left, top, right, bottom)
        } else {
            child.layout(paddingLeft, paddingTop, w - paddingRight, h - paddingBottom)
        }
        overlay?.layout(0, 0, w, h)
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (hasWindowFocus) syncStatusBar()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (hasWindowFocus()) post(::syncStatusBar)
    }

    /** Set while the status bar is away on this layout's account. */
    private var hidStatusBar = false

    /**
     * The status bar is one across both eyes, so a screen drawn as a pair goes without it, and gets it
     * back with the single picture. A bar that the screen itself keeps hidden is left alone.
     */
    private fun syncStatusBar() {
        if (width == 0) return
        val pair = shouldMirror(width, height)
        if (!pair && !hidStatusBar) return
        var c: Context? = context
        while (c is ContextWrapper && c !is Activity) c = c.baseContext
        val window = (c as? Activity)?.window ?: return
        val bars = WindowCompat.getInsetsController(window, this)
        if (pair) {
            if (ViewCompat.getRootWindowInsets(this)?.isVisible(WindowInsetsCompat.Type.statusBars()) != true) return
            bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            bars.hide(WindowInsetsCompat.Type.statusBars())
            hidStatusBar = true
        } else {
            bars.show(WindowInsetsCompat.Type.statusBars())
            hidStatusBar = false
        }
    }

    override fun dispatchDraw(canvas: Canvas) {
        // Default drawing: content child + overlay child handles mirroring
        super.dispatchDraw(canvas)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
    }

    override fun onDescendantInvalidated(child: View, target: View) {
        super.onDescendantInvalidated(child, target)
        // When mirroring, any change on the left needs a redraw on the right half too
        if (child !== overlay && shouldMirror(width, height)) {
            val half = width / 2
            invalidate(half, 0, width, height)
            overlay?.invalidate()
        }
    }

    override fun invalidateChildInParent(location: IntArray?, dirty: Rect?): ViewParent? {
        val parent = super.invalidateChildInParent(location, dirty)
        if (dirty != null && shouldMirror(width, height)) {
            // Mirror the dirty rect to the right side
            val half = width / 2
            val mirrored = Rect(dirty)
            mirrored.offset(half, 0)
            invalidate(mirrored)
        }
        return parent
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        val w = width
        val h = height
        if (!shouldMirror(w, h)) return super.dispatchTouchEvent(ev)
        val half = w / 2
        val inRight = ev.x >= half
        val child = contentChild() ?: return super.dispatchTouchEvent(ev)
        return if (!inRight) {
            // Left half: pass through as-is
            super.dispatchTouchEvent(ev)
        } else {
            // Right half: remap X coords by subtracting half width for all pointers
            val pointerCount = ev.pointerCount
            val props = arrayOfNulls<MotionEvent.PointerProperties>(pointerCount)
            val coords = arrayOfNulls<MotionEvent.PointerCoords>(pointerCount)
            for (i in 0 until pointerCount) {
                val p = MotionEvent.PointerProperties()
                ev.getPointerProperties(i, p)
                props[i] = p
                val c = MotionEvent.PointerCoords()
                ev.getPointerCoords(i, c)
                c.x -= half
                coords[i] = c
            }
            val remapped = MotionEvent.obtain(
                ev.downTime,
                ev.eventTime,
                ev.action,
                pointerCount,
                props.requireNoNulls(),
                coords.requireNoNulls(),
                ev.metaState,
                ev.buttonState,
                ev.xPrecision,
                ev.yPrecision,
                ev.deviceId,
                ev.edgeFlags,
                ev.source,
                ev.flags
            )
            val handled = super.dispatchTouchEvent(remapped)
            remapped.recycle()
            handled
        }
    }

    private fun shouldMirror(w: Int, h: Int): Boolean {
        if (w <= 0 || h <= 0) return false
        // The IME shrinking a search screen must not turn an ordinary phone into a stereo panel.
        if (toggle != null) return isMirroring
        return forceMirror || w.toFloat() / h >= 3.2f
    }

    private fun contentChild(): View? {
        val n = childCount
        for (i in 0 until n) {
            val c = getChildAt(i)
            if (c !== overlay) return c
        }
        return null
    }

    private inner class MirrorOverlayView(context: Context) : View(context) {

        init {
            // Minimal non-transparent background so window doesn't treat area as transparent
            setBackgroundColor(0x01000000)
        }

        override fun onDraw(canvas: Canvas) {
            val parent = this@SbsMirrorLayout
            val w = parent.width
            val h = parent.height
            if (!parent.shouldMirror(w, h)) return
            val content = parent.contentChild() ?: return
            val half = w / 2
            // Draw the content directly onto the window canvas on the right half.
            // This keeps rendering on the hardware canvas and avoids SW bitmap usage.
            val save = canvas.save()
            canvas.clipRect(half, 0, w, h)
            canvas.translate(half - content.left.toFloat(), -content.top.toFloat())
            content.draw(canvas)
            canvas.restoreToCount(save)
        }

        override fun gatherTransparentRegion(region: Region?): Boolean =
            super.gatherTransparentRegion(region)
    }

    override fun generateLayoutParams(attrs: AttributeSet?): LayoutParams {
        return MarginLayoutParams(context, attrs)
    }

    override fun generateDefaultLayoutParams(): LayoutParams {
        return MarginLayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
    }

    override fun checkLayoutParams(p: LayoutParams?): Boolean {
        return p is MarginLayoutParams
    }
}
