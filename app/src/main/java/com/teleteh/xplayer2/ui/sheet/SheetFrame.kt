package com.teleteh.xplayer2.ui.sheet

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import androidx.dynamicanimation.animation.DynamicAnimation
import androidx.dynamicanimation.animation.SpringAnimation
import kotlin.math.abs

/**
 * The dimmed backdrop and the panel of a bottom sheet. The panel follows the finger, goes on
 * with the speed the finger left it at, and settles on a spring that can be caught mid-way.
 *
 * [panel] hangs [overshoot] pixels below the screen, so that pulling it past the top shows no gap.
 */
internal class SheetFrame(context: Context) : FrameLayout(context) {
    private val density = resources.displayMetrics.density
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    val overshoot = (OVERSHOOT_DP * density).toInt()

    private val scrim = View(context).apply {
        setBackgroundColor(Color.BLACK)
        alpha = 0f
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    lateinit var panel: View
        private set
    private lateinit var scroll: View

    /** The user asked to close the sheet: a tap outside it, or a swipe down. */
    var onDismissRequest: () -> Unit = {}

    private var spring: SpringAnimation? = null
    private var closing = false
    private var speed = 0f

    private var tracker: VelocityTracker? = null
    private var downX = 0f
    private var downY = 0f
    private var startY = 0f
    private var startOffset = 0f
    private var inPanel = false
    private var dragging = false

    /** How much of the panel stands on the screen when it is fully open. */
    private val travel: Float get() = (panel.height - overshoot).coerceAtLeast(1).toFloat()

    fun attach(panel: View, scroll: View) {
        this.panel = panel
        this.scroll = scroll
        addView(scrim, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        val params = panel.layoutParams as LayoutParams
        params.bottomMargin = -overshoot
        addView(panel, params)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val max = (MAX_WIDTH_DP * density).toInt()
        panel.layoutParams.width = if (width > max) max else LayoutParams.MATCH_PARENT
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    /** Slides the panel up from below. Call once, after the first layout. */
    fun enter() {
        panel.translationY = travel
        springTo(0f, OPEN_DAMPING, 0f) {}
    }

    /** Slides the panel away, then runs [end]. */
    fun exit(end: () -> Unit) {
        if (closing) return
        closing = true
        springTo(travel, CLOSE_DAMPING, speed, end)
    }

    private fun springTo(target: Float, damping: Float, velocity: Float, end: () -> Unit) {
        spring?.cancel()
        spring = null
        if (!ValueAnimator.areAnimatorsEnabled()) {
            panel.translationY = target
            updateScrim()
            end()
            return
        }
        var done = false
        fun finish() {
            if (done) return
            done = true
            end()
        }
        spring = SpringAnimation(panel, DynamicAnimation.TRANSLATION_Y, target).apply {
            spring.stiffness = STIFFNESS
            spring.dampingRatio = damping
            setStartVelocity(velocity)
            addUpdateListener { _, value, v ->
                speed = v
                updateScrim()
                // Off the screen is gone: do not wait for the tail of the spring.
                if (closing && value >= travel) post { finish() }
            }
            addEndListener { _, canceled, _, _ ->
                speed = 0f
                if (!canceled) finish()
            }
            start()
        }
    }

    private fun updateScrim() {
        scrim.alpha = SCRIM_ALPHA * (1f - panel.translationY / travel).coerceIn(0f, 1f)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (closing) return true
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            tracker?.recycle()
            tracker = VelocityTracker.obtain()
            downX = event.x
            downY = event.y
            inPanel = event.y >= panel.top + panel.translationY &&
                event.x >= panel.left && event.x < panel.right
            dragging = false
        }
        tracker?.addMovement(event)
        return super.dispatchTouchEvent(event)
    }

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN ->
                // A finger on a sheet that is still moving catches it where it is.
                if (inPanel && spring?.isRunning == true && panel.translationY > CATCH_DP * density) {
                    startDrag(event.y)
                }
            MotionEvent.ACTION_MOVE -> if (!dragging && startsDrag(event)) startDrag(event.y)
        }
        return dragging
    }

    @Suppress("ClickableViewAccessibility") // Back and the handle close the sheet without touch.
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                if (!dragging && startsDrag(event)) startDrag(event.y)
                if (dragging) {
                    panel.translationY = rubberBand(startOffset + event.y - startY)
                    updateScrim()
                }
            }
            MotionEvent.ACTION_UP -> if (dragging) {
                release()
            } else if (!inPanel && abs(event.x - downX) < slop && abs(event.y - downY) < slop) {
                onDismissRequest()
            }
            MotionEvent.ACTION_CANCEL -> if (dragging) {
                dragging = false
                springTo(0f, OPEN_DAMPING, 0f) {}
            }
        }
        return true
    }

    private fun startsDrag(event: MotionEvent): Boolean {
        if (!inPanel) return false
        val dy = event.y - downY
        if (abs(dy) <= slop || abs(dy) <= abs(event.x - downX)) return false
        // A list that can still scroll keeps the finger.
        return if (dy > 0) !scroll.canScrollVertically(-1) else !scroll.canScrollVertically(1)
    }

    private fun startDrag(y: Float) {
        spring?.cancel()
        spring = null
        dragging = true
        startY = y
        startOffset = panel.translationY
    }

    private fun release() {
        dragging = false
        val velocity = tracker?.run {
            computeCurrentVelocity(1000)
            yVelocity
        } ?: 0f
        // Where the flick is heading, not only where the finger left the panel.
        if (panel.translationY + velocity * PROJECTION_SECONDS > travel * DISMISS_FRACTION) {
            speed = velocity
            onDismissRequest()
        } else {
            springTo(0f, OPEN_DAMPING, velocity) {}
        }
    }

    private fun rubberBand(offset: Float): Float {
        if (offset >= 0f) return offset
        val over = -offset
        return -(over * travel * RUBBER) / (travel + RUBBER * over)
    }

    override fun onDetachedFromWindow() {
        spring?.cancel()
        tracker?.recycle()
        tracker = null
        super.onDetachedFromWindow()
    }

    private companion object {
        const val MAX_WIDTH_DP = 520
        const val OVERSHOOT_DP = 160
        const val CATCH_DP = 4
        const val STIFFNESS = 340f
        const val OPEN_DAMPING = 0.84f
        const val CLOSE_DAMPING = 1f
        const val SCRIM_ALPHA = 0.62f
        const val PROJECTION_SECONDS = 0.2f
        const val DISMISS_FRACTION = 0.45f
        const val RUBBER = 0.55f
    }
}
