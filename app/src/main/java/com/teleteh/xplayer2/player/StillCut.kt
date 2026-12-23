package com.teleteh.xplayer2.player

/** What of a frame that shows both eyes is kept as a film's picture: the first eye, in its own shape. */
internal object StillCut {
    /** The first eye is [width] x [height] from the upper left corner, to be shown [shownWidth] wide. */
    data class Eye(val width: Int, val height: Int, val shownWidth: Int)

    /** How the one frame [argb] is laid out, or null when it does not say. */
    fun layout(argb: IntArray, width: Int, height: Int): StereoMode? =
        StereoFrameDetector().run { add(argb, width, height); judge() }

    /** Null when the whole frame is the picture. */
    fun firstEye(width: Int, height: Int, layout: StereoMode, namedFull: Boolean = false): Eye? {
        if (layout == StereoMode.Off) return null
        val sbs = layout == StereoMode.Sbs
        val w = if (sbs) width / 2 else width
        val h = if (sbs) height else height / 2
        if (w < 2 || h < 2) return null
        val aspect = SourceLayoutRule.eyeAspect(width.toFloat() / height, sbs, namedFull)
        return Eye(w, h, (h * aspect).toInt().coerceAtLeast(1))
    }
}
