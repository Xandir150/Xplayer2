package com.teleteh.xplayer2.ui.util

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.drawable.Drawable

/**
 * The picture of a film that has none of its own yet: mountains under a moon. The colours follow
 * the film's history key, so a film always gets the same ones. Drawn, not stored; it never moves.
 */
class SceneryDrawable(key: String) : Drawable() {
    private class Colors(val skyTop: Long, val skyLow: Long, val moon: Long, val far: Long, val near: Long)

    private val colors = PALETTES[paletteIndex(key)]
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var sky: Shader? = null
    private val far = Path()
    private val near = Path()
    private var width = 0f
    private var sceneHeight = 0f

    override fun onBoundsChange(bounds: Rect) {
        width = bounds.width().toFloat()
        val height = bounds.height().toFloat()
        // On an upright screen the scene stands at the top, and the dark ground runs down from it.
        sceneHeight = if (height > width) height * 0.45f else height
        sky = LinearGradient(
            0f, 0f, 0f, sceneHeight,
            colors.skyTop.toInt(), colors.skyLow.toInt(), Shader.TileMode.CLAMP
        )
        ridge(far, FAR)
        ridge(near, NEAR)
    }

    private fun ridge(path: Path, points: FloatArray) {
        path.rewind()
        path.moveTo(0f, sceneHeight)
        for (i in points.indices step 2) path.lineTo(points[i] * width, points[i + 1] * sceneHeight)
        path.lineTo(width, sceneHeight)
        path.close()
    }

    override fun draw(canvas: Canvas) {
        val save = canvas.save()
        canvas.translate(bounds.left.toFloat(), bounds.top.toFloat())
        paint.shader = sky
        canvas.drawRect(0f, 0f, width, sceneHeight, paint)
        paint.shader = null
        paint.color = colors.moon.toInt()
        canvas.drawCircle(width * 0.7f, sceneHeight * 0.4f, minOf(width * 0.105f, sceneHeight * 0.19f), paint)
        paint.color = colors.far.toInt()
        canvas.drawPath(far, paint)
        paint.color = colors.near.toInt()
        canvas.drawPath(near, paint)
        if (bounds.height() > sceneHeight) canvas.drawRect(0f, sceneHeight, width, bounds.height().toFloat(), paint)
        canvas.restoreToCount(save)
    }

    override fun setAlpha(alpha: Int) = Unit

    override fun setColorFilter(colorFilter: ColorFilter?) = Unit

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.OPAQUE

    companion object {
        /** Lavender, sea, crimson, dusk. */
        private val PALETTES = arrayOf(
            Colors(0xFF0E1430, 0xFF4A2D66, 0xFFE9DDFF, 0xFF1E1535, 0xFF0B0815),
            Colors(0xFF04202B, 0xFF0B525C, 0xFF7CE0C3, 0xFF07333E, 0xFF021317),
            Colors(0xFF1A0A20, 0xFF5E1A40, 0xFFFFCF6B, 0xFF2A0F2E, 0xFF0E0512),
            Colors(0xFF2A1208, 0xFF7E3A14, 0xFFFFD9A0, 0xFF54260F, 0xFF1B0C06),
        )

        /** Ridge lines, as x and y shares of the scene. */
        private val FAR = floatArrayOf(
            0f, 0.66f, 0.18f, 0.48f, 0.34f, 0.66f, 0.52f, 0.42f, 0.75f, 0.72f, 0.87f, 0.6f, 1f, 0.68f
        )
        private val NEAR = floatArrayOf(
            0f, 0.84f, 0.21f, 0.7f, 0.45f, 0.83f, 0.65f, 0.76f, 0.85f, 0.88f, 1f, 0.8f
        )

        /** The same key gives the same colours, also after a restart. */
        internal fun paletteIndex(key: String): Int = Math.floorMod(key.hashCode(), 4)
    }
}
