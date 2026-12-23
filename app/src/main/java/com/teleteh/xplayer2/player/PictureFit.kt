package com.teleteh.xplayer2.player

/** Where a picture lands on the panel, in its pixels. */
internal data class FitRect(val x: Int, val y: Int, val width: Int, val height: Int)

/**
 * Where a film's picture goes in the area one eye has, for every path of the GL renderer.
 *
 * It is never stretched. In Auto it keeps its own shape on every screen, with black bars on two
 * sides where the shapes differ, and it is as large as that allows, however few pixels the film
 * has. Only a format the viewer picks changes the shape. Auto once filled the area instead; the
 * owner decided against that (December 2026).
 */
internal object PictureFit {

    /**
     * [area] is what one eye has. [frameShape] is the shape of the whole decoded frame; of a pair
     * ([packing]) one picture is shown, and [namedFull] is what the film's name says of it. [mode] is the format picked, 0 for Auto. [pixelAspect] is
     * the width of one panel pixel over its height.
     */
    fun place(
        area: FitRect, mode: Int, frameShape: Float, packing: Packing, pixelAspect: Float, namedFull: Boolean = false
    ): FitRect {
        val own = if (packing == Packing.MONO) frameShape
        else SourceLayoutRule.eyeAspect(frameShape, packing == Packing.SBS, namedFull)
        // The shape the viewer should see; where an eye's pixels are twice as wide as tall, the
        // rect that shows it is half as wide.
        val target = getTargetAspectRatio(mode, own) / pixelAspect
        if (area.width <= 0 || area.height <= 0 || !(target > 0f)) return area
        return if (area.width.toFloat() / area.height > target) {
            val width = (area.height * target).toInt().coerceAtLeast(1)
            FitRect(area.x + (area.width - width) / 2, area.y, width, area.height)
        } else {
            val height = (area.width / target).toInt().coerceAtLeast(1)
            FitRect(area.x, area.y + (area.height - height) / 2, area.width, height)
        }
    }

    /**
     * The "Shift" switch of an over-under film: the two eyes' pictures move apart up and down, by
     * [fraction] of their height between them, as far as the black bars of [area] allow: nothing
     * is squeezed and nothing is cut off. [up] is the eye that shows the upper half; rects are in
     * GL's coordinates, y upwards.
     */
    fun shifted(rect: FitRect, area: FitRect, fraction: Float, up: Boolean): FitRect {
        val apart = (fraction * rect.height).toInt()
        val room = minOf(rect.y - area.y, area.y + area.height - rect.y - rect.height).coerceAtLeast(0)
        val move = minOf(if (up) apart - apart / 2 else apart / 2, room)
        return rect.copy(y = if (up) rect.y + move else rect.y - move)
    }
}
