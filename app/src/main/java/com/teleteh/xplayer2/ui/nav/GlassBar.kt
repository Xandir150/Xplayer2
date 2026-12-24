package com.teleteh.xplayer2.ui.nav

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.Shader
import android.os.Build
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.dynamicanimation.animation.FloatValueHolder
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import com.teleteh.xplayer2.R

/**
 * The floating pane of glass that holds the bottom navigation: blurred pages behind it on
 * Android 12 and later (an almost opaque fill before that), a thin border, and a lavender mark
 * under the chosen item that slides to the next one. It replaces the ripple of the items, and
 * draws the ring around the one that has the focus of a keyboard or a remote: the ripple of the
 * navigation view shows no focus on the chosen item.
 *
 * The items are those of the navigation view inside, found by their menu ids.
 */
class GlassBar @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) :
    FrameLayout(context, attrs) {

    /** What shows through the glass. */
    var backdrop: BackdropLayout? = null

    private val density = resources.displayMetrics.density
    private val corner = CORNER_DP * density
    private val maxWidth = (MAX_WIDTH_DP * density).toInt()
    private val accent = ContextCompat.getColor(context, R.color.brand_accent)
    private val page = ContextCompat.getColor(context, R.color.rc_bg)

    private val shape = RectF()
    private val outlinePath = Path()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val border = stroke(BORDER)
    private val shine = stroke(Color.WHITE)
    private val mark = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ColorUtils.setAlphaComponent(accent, MARK_ALPHA)
    }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = RING_DP * density
        color = ContextCompat.getColor(context, R.color.focus_ring)
    }
    private val focusMoved = ViewTreeObserver.OnGlobalFocusChangeListener { _, _ -> invalidate() }
    private val touch = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val glass = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Glass() else null

    private var selectedId = NO_ID
    /** Where the mark was when the current slide began, and how far the slide has come. */
    private val slideFrom = RectF()
    private var slideProgress = 1f
    private val slide = SpringAnimation(FloatValueHolder()).apply {
        spring = SpringForce(SPRING_END).setStiffness(STIFFNESS).setDampingRatio(DAMPING)
        addUpdateListener { _, value, _ ->
            slideProgress = value / SPRING_END
            invalidate()
        }
        addEndListener { _, cancelled, _, _ -> if (!cancelled) slideProgress = 1f }
    }

    /** Set while a finger swipes between pages: the mark then moves with the finger. */
    private var followed: RectF? = null

    private var pressed: View? = null
    private val pressBox = RectF()
    private var pressShown = 0f
    private var pressFade: ValueAnimator? = null

    init {
        setWillNotDraw(false)
        // A touch between two items must not reach the list behind the glass.
        isClickable = true
        isFocusable = false
        elevation = ELEVATION_DP * density
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, corner)
                outline.alpha = SHADOW_ALPHA
            }
        }
    }

    /** Moves the mark under the item [id]; [animate] lets it slide there. */
    fun moveTo(id: Int, animate: Boolean = true) {
        if (id == selectedId) return
        val from = RectF()
        val had = markBox(from)
        selectedId = id
        slide.cancel()
        // With animations switched off in the system the mark jumps.
        if (animate && had && followed == null && ValueAnimator.areAnimatorsEnabled()) {
            slideFrom.set(from)
            slideProgress = 0f
            slide.setStartValue(0f)
            slide.start()
        } else {
            slideProgress = 1f
        }
        invalidate()
    }

    /** Holds the mark [fraction] of the way from item [fromId] to item [toId]. */
    fun follow(fromId: Int, toId: Int, fraction: Float) {
        val from = RectF()
        if (!boundsOf(fromId, from)) return
        val to = RectF()
        if (!boundsOf(toId, to)) to.set(from)
        slide.cancel()
        slideProgress = 1f
        followed = between(from, to, fraction)
        invalidate()
    }

    /** The swipe is over: the mark belongs to the chosen item again. */
    fun release() {
        if (followed == null) return
        followed = null
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val spec = if (MeasureSpec.getSize(widthMeasureSpec) > maxWidth) {
            MeasureSpec.makeMeasureSpec(maxWidth, MeasureSpec.EXACTLY)
        } else {
            widthMeasureSpec
        }
        super.onMeasure(spec, heightMeasureSpec)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        // The items move when the Glasses page comes or goes, at the same size of the bar.
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val half = density / 2
        shape.set(half, half, w - half, h - half)
        outlinePath.reset()
        outlinePath.addRoundRect(0f, 0f, w.toFloat(), h.toFloat(), corner, corner, Path.Direction.CW)
        shine.shader = LinearGradient(
            0f, 0f, w.toFloat(), 0f,
            intArrayOf(Color.TRANSPARENT, SHINE, SHINE, Color.TRANSPARENT),
            floatArrayOf(0f, 0.2f, 0.8f, 1f), Shader.TileMode.CLAMP,
        )
        followed = null
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        viewTreeObserver.addOnGlobalFocusChangeListener(focusMoved)
    }

    override fun onDetachedFromWindow() {
        viewTreeObserver.removeOnGlobalFocusChangeListener(focusMoved)
        super.onDetachedFromWindow()
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val blurred = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && glass != null &&
            glass.draw(canvas)
        fill.color = if (blurred) GLASS_FILL else SOLID_FILL
        canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), corner, corner, fill)

        val box = RectF()
        if (markBox(box)) canvas.drawRoundRect(box, MARK_CORNER_DP * density, MARK_CORNER_DP * density, mark)
        if (pressShown > 0f) {
            touch.alpha = (PRESS_ALPHA * pressShown).toInt()
            canvas.drawRoundRect(pressBox, MARK_CORNER_DP * density, MARK_CORNER_DP * density, touch)
        }

        // Not behind a sheet or a dialog: the item there keeps the focus, but not the keyboard.
        val focused = findFocus()
        if (focused != null && hasWindowFocus()) {
            boundsOf(focused, box)
            box.inset(ring.strokeWidth / 2, ring.strokeWidth / 2)
            val radius = MARK_CORNER_DP * density - ring.strokeWidth / 2
            canvas.drawRoundRect(box, radius, radius, ring)
        }

        canvas.drawRoundRect(shape, corner, corner, border)
        // The light on the upper edge of the pane.
        canvas.drawLine(corner / 2, density * 1.5f, width - corner / 2, density * 1.5f, shine)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> press(itemAt(event.x, event.y))
            MotionEvent.ACTION_MOVE -> pressed?.let { if (itemAt(event.x, event.y) !== it) press(null) }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> press(null)
        }
        return super.dispatchTouchEvent(event)
    }

    /** Answers the finger at once: the item sinks a little and lights up, and comes back on lift. */
    private fun press(item: View?) {
        if (item === pressed) return
        pressed?.animate()?.scaleX(1f)?.scaleY(1f)?.setDuration(RELEASE_MS)?.start()
        pressed = item
        if (item != null) {
            boundsOf(item, pressBox)
            item.animate().scaleX(PRESS_SCALE).scaleY(PRESS_SCALE).setDuration(PRESS_MS).start()
        }
        pressFade?.cancel()
        pressFade = ValueAnimator.ofFloat(pressShown, if (item != null) 1f else 0f).apply {
            duration = if (item != null) PRESS_MS else RELEASE_MS
            addUpdateListener {
                pressShown = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun itemAt(x: Float, y: Float): View? {
        val navigation = getChildAt(0) as? ViewGroup ?: return null
        val menu = navigation.getChildAt(0) as? ViewGroup ?: return null
        val box = RectF()
        for (i in 0 until menu.childCount) {
            val item = menu.getChildAt(i)
            if (item.visibility != VISIBLE) continue
            boundsOf(item, box)
            if (box.contains(x, y)) return item
        }
        return null
    }

    /** Where the mark is now; false while there is no item to mark. */
    private fun markBox(out: RectF): Boolean {
        followed?.let {
            out.set(it)
            return true
        }
        val to = RectF()
        if (!boundsOf(selectedId, to)) return false
        out.set(if (slideProgress == 1f) to else between(slideFrom, to, slideProgress))
        return true
    }

    private fun boundsOf(id: Int, out: RectF): Boolean {
        if (id == NO_ID) return false
        val item = findViewById<View>(id) ?: return false
        if (item.visibility != VISIBLE || item.width == 0) return false
        boundsOf(item, out)
        return true
    }

    private fun boundsOf(item: View, out: RectF) {
        // Without the sink of a press: the offsets of the layout only.
        val rect = Rect(0, 0, item.width, item.height)
        var view = item
        while (view !== this) {
            rect.offset(view.left, view.top)
            view = view.parent as? View ?: break
        }
        out.set(rect)
    }

    private fun between(from: RectF, to: RectF, fraction: Float) = RectF(
        from.left + (to.left - from.left) * fraction,
        from.top + (to.top - from.top) * fraction,
        from.right + (to.right - from.right) * fraction,
        from.bottom + (to.bottom - from.bottom) * fraction,
    )

    private fun stroke(colour: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = density
        color = colour
    }

    /** The pages behind the bar, blurred and a little more colourful. */
    @RequiresApi(Build.VERSION_CODES.S)
    private inner class Glass {
        private val node = RenderNode("glass").apply {
            val radius = BLUR_DP * density
            val blur = RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP)
            val colours = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(SATURATION) })
            setRenderEffect(RenderEffect.createColorFilterEffect(colours, blur))
        }

        fun draw(canvas: Canvas): Boolean {
            val source = backdrop ?: return false
            val content = source.node ?: return false
            if (!canvas.isHardwareAccelerated || !content.hasDisplayList()) return false
            node.setPosition(0, 0, width, height)
            val recording = node.beginRecording()
            // The pages have no background of their own; a see-through blur would let them
            // show sharp underneath.
            recording.drawColor(page)
            recording.translate((source.left - left).toFloat(), (source.top - top).toFloat())
            recording.drawRenderNode(content)
            node.endRecording()
            val save = canvas.save()
            canvas.clipPath(outlinePath)
            canvas.drawRenderNode(node)
            canvas.restoreToCount(save)
            return true
        }
    }

    private companion object {
        const val CORNER_DP = 24f
        const val MARK_CORNER_DP = 20f
        const val RING_DP = 3f
        const val MAX_WIDTH_DP = 510f
        const val ELEVATION_DP = 8f
        const val SHADOW_ALPHA = 0.6f
        const val BLUR_DP = 24f
        const val SATURATION = 1.65f
        const val GLASS_FILL = 0xA325252C.toInt()
        const val SOLID_FILL = 0xF5212128.toInt()
        const val BORDER = 0x24FFFFFF
        const val SHINE = 0x1AFFFFFF
        const val MARK_ALPHA = 0x2E
        const val PRESS_ALPHA = 26
        const val PRESS_SCALE = 0.93f
        const val PRESS_MS = 80L
        const val RELEASE_MS = 220L
        const val SPRING_END = 1000f
        /** Settles in about a third of a second, with hardly any overshoot. */
        const val STIFFNESS = 500f
        const val DAMPING = 0.85f
    }
}
