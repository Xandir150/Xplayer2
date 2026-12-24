package com.teleteh.xplayer2.data.depth

import kotlin.math.abs

/**
 * The part of the frame the depth model sees: the picture without the film's black bars. In
 * fractions of the frame, [top] from its upper edge.
 */
data class DepthRect(val left: Float, val top: Float, val width: Float, val height: Float) {
    /** The lower edge as the GL shaders count, from the bottom of the frame. */
    val glBottom get() = 1f - top - height

    companion object {
        val FULL = DepthRect(0f, 0f, 1f, 1f)
    }
}

/**
 * Finds the black bars in small copies of whole frames, so that the depth model gets the picture
 * alone: it takes a bar for something near, and that eats up the depth of the film.
 *
 * One frame proves nothing. A dark scene has black edges too, and a subtitle lights up a bar. Only
 * even bars are cut (above and below, left and right), and only after several frames agree. The
 * picture is taken back sooner, as soon as it reaches an edge of the frame. Each wrong cut makes the
 * next one slower: a new rectangle starts the depth anew, which can be seen.
 *
 * One for a film. The GL thread adds frames, the main thread may [reset].
 */
class PictureBars {
    @get:Synchronized
    var rect = DepthRect.FULL
        private set
    private val across = Axis()
    private val down = Axis()

    @Synchronized
    fun reset() {
        rect = DepthRect.FULL
        across.reset()
        down.reset()
    }

    /** Takes a whole frame of [size] x [size] ARGB pixels and gives the part to use from now on. */
    @Synchronized
    fun add(pixels: IntArray, size: Int): DepthRect {
        val rows = IntArray(size)
        for (y in 0 until size) for (x in 0 until size) if (lit(pixels[y * size + x])) rows[y]++
        val first = rows.indexOfFirst { it > size * NOISE }
        // All black: a fade or a pause between scenes.
        if (first < 0) return rect
        val last = rows.indexOfLast { it > size * NOISE }
        val columns = IntArray(size)
        for (y in first..last) for (x in 0 until size) if (lit(pixels[y * size + x])) columns[x]++
        down.add(rows, size)
        across.add(columns, last - first + 1)
        val s = size.toFloat()
        val left = across.bar / s
        val top = down.bar / s
        if (left != rect.left || top != rect.top) rect = DepthRect(left, top, 1f - 2 * left, 1f - 2 * top)
        return rect
    }

    /** The bars on two opposite sides, in lines of the small frame. */
    private class Axis {
        var bar = 0
            private set
        private var candidate = 0
        private var seen = 0
        private var missed = 0
        private var needed = CUTS_AFTER
        private var held = 0

        fun reset() {
            bar = 0
            seen = 0
            missed = 0
            needed = CUTS_AFTER
            held = 0
        }

        /** [lit]: how many pixels of each line are not black, of [length]. */
        fun add(lit: IntArray, length: Int) {
            val found = measure(lit, length)
            if (found == null) {
                // Frames that do not tell may lie between those that agree, but not many.
                if (++missed >= FORGETS_AFTER) seen = 0
                return
            }
            missed = 0
            if (abs(found - bar) <= HELD) {
                seen = 0
                if (bar > 0 && ++held >= TRUSTED_AFTER) needed = CUTS_AFTER
                return
            }
            seen = if (seen > 0 && abs(found - candidate) <= HELD) seen + 1 else 1
            candidate = found
            val opens = found < bar
            if (seen < if (opens) OPENS_AFTER else needed) return
            if (opens) needed = (needed * 2).coerceAtMost(CUTS_AFTER_AT_MOST)
            bar = if (found < THIN) 0 else found
            seen = 0
            held = 0
        }

        /** The bar on each side, 0 for a picture that reaches the edge, null when this frame does not tell. */
        private fun measure(lit: IntArray, length: Int): Int? {
            val end = lit.size - 1
            // A subtitle does not reach the edge of the frame, a picture does, if only on one side.
            if (lit[1] >= length * EDGE_LIT || lit[end - 1] >= length * EDGE_LIT) return 0
            val before = lit.indexOfFirst { it > length * NOISE }
            val after = end - lit.indexOfLast { it > length * NOISE }
            if (before > end || before + after > end || abs(before - after) > HELD) return null
            val bar = minOf(before, after)
            if (bar > lit.size * WIDEST) return null
            // A picture ends at a bar at once. A dark scene fades out.
            if (lit[before + 1] < length * EDGE_LIT || lit[end - after - 1] < length * EDGE_LIT) return null
            return bar
        }
    }

    companion object {
        /** Two looks a second are enough. */
        const val INTERVAL_NANOS = 500_000_000L
        private const val CUTS_AFTER = 4
        private const val CUTS_AFTER_AT_MOST = 32
        private const val OPENS_AFTER = 2
        private const val FORGETS_AFTER = 6
        /** A cut that has held for a minute was right. */
        private const val TRUSTED_AFTER = 120
        /** Of 255. Black is 0 or 16, and the noise of a compressed film stays below this. */
        private const val BLACK = 24
        private const val NOISE = 0.02f
        private const val EDGE_LIT = 0.3f
        private const val WIDEST = 0.3f
        /** Lines of the small frame: thinner bars are left, and a measurement wavers by so much. */
        private const val THIN = 6
        private const val HELD = 3

        private fun lit(argb: Int): Boolean =
            ((argb shr 16) and 0xFF) * 54 + ((argb shr 8) and 0xFF) * 183 + (argb and 0xFF) * 19 > BLACK * 256
    }
}
