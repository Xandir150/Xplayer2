package com.teleteh.xplayer2.player

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Tells from the picture itself whether a film is a stereo pair. A half-width pair has the shape of
 * an ordinary film and, more often than not, no tag, so nothing else can tell.
 *
 * The two halves of a pair show the same thing, moved sideways a little. So small tiles of one half
 * are looked for at the same place of the other. In an ordinary picture they are not there. Left
 * out are the tiles that would be found in any picture: flat or black ones, those with lines in
 * one direction only (the edge of a black bar, a horizon, a column), and those that repeat (the
 * windows of a house, a fence, the rows of a stand).
 *
 * One frame proves nothing, so it takes [VOTES] that agree. Not thread-safe.
 */
internal class StereoFrameDetector {

    /** What the frames so far say, or null while they do not say enough. */
    var layout: StereoMode? = null
        private set

    /** The name or the shape speaks of a pair, so it takes more to call the film flat. */
    @Volatile var pairExpected = false

    private var candidate: StereoMode? = null
    private var votes = 0
    private val luma = FloatArray(SIZE * SIZE)
    private val last = FloatArray(SIZE * SIZE)

    /** @return true when [layout] has just changed. [argb] is a whole frame scaled to [w] x [h]. */
    fun add(argb: IntArray, w: Int, h: Int): Boolean {
        shrink(argb, w, h)
        // A still picture says the same thing again, which is no second opinion.
        var moved = 0f
        for (i in luma.indices) { moved += abs(luma[i] - last[i]); last[i] = luma[i] }
        if (moved / luma.size < MIN_CHANGE) return false
        val vote = judge() ?: return false
        if (vote == candidate) votes++ else { candidate = vote; votes = 1 }
        if (vote == layout) return false
        val needed = when {
            layout != null -> VOTES_TO_CHANGE
            vote == StereoMode.Off && pairExpected -> VOTES_AGAINST_NAME
            vote == StereoMode.Off -> VOTES
            else -> VOTES_PAIR
        }
        if (votes < needed) return false
        layout = vote
        return true
    }

    /** One frame's opinion, or null when it is too dark, too flat or in between. */
    internal fun judge(): StereoMode? {
        val sbs = matching(SIZE / 2, 0, SIZE / 2, SIZE)
        val ou = matching(0, SIZE / 2, SIZE, SIZE / 2)
        return when {
            sbs != null && sbs >= PAIR && (ou == null || ou < sbs - MARGIN) -> StereoMode.Sbs
            ou != null && ou >= PAIR && (sbs == null || sbs < ou - MARGIN) -> StereoMode.Ou
            sbs != null && ou != null && sbs <= FLAT && ou <= FLAT -> StereoMode.Off
            else -> null
        }
    }

    /** Share of the usable tiles of the first half that are found in the other one, [dx],[dy] away. */
    private fun matching(dx: Int, dy: Int, halfW: Int, halfH: Int): Float? {
        var usable = 0
        var found = 0
        var y = 0
        while (y + TILE <= halfH) {
            var x = 0
            while (x + TILE <= halfW) {
                // A tile that repeats would be found in the other half of any picture.
                if (usable(x, y) && !repeats(x, y, along = dx > 0, length = if (dx > 0) halfW else halfH)) {
                    usable++
                    var best = -1f
                    for (shift in max(-SHIFT, -x)..min(SHIFT, halfW - TILE - x)) {
                        best = max(best, correlation(x, y, x + shift + dx, y + dy))
                    }
                    if (best > SAME) found++
                }
                x += TILE
            }
            y += TILE
        }
        return if (usable < MIN_TILES) null else found.toFloat() / usable
    }

    /** Whether the tile is also found farther on in its own half, in the direction of the other one. */
    private fun repeats(x: Int, y: Int, along: Boolean, length: Int): Boolean {
        val at = if (along) x else y
        for (to in 0..length - TILE) {
            if (abs(to - at) < TILE) continue
            if (correlation(x, y, if (along) to else x, if (along) y else to) > SAME) return true
        }
        return false
    }

    private fun usable(x0: Int, y0: Int): Boolean {
        var across = 0f
        var down = 0f
        var black = 0
        for (y in y0 until y0 + TILE) for (x in x0 until x0 + TILE) {
            val v = luma[y * SIZE + x]
            if (v < BLACK) black++
            if (x > x0) across += abs(v - luma[y * SIZE + x - 1])
            if (y > y0) down += abs(v - luma[(y - 1) * SIZE + x])
        }
        val pairs = TILE * (TILE - 1)
        across /= pairs; down /= pairs
        return black * 5 < TILE * TILE && min(across, down) > MIN_TEXTURE && min(across, down) * 4 > max(across, down)
    }

    private fun correlation(ax: Int, ay: Int, bx: Int, by: Int): Float {
        var sa = 0f; var sb = 0f; var saa = 0f; var sbb = 0f; var sab = 0f
        for (y in 0 until TILE) for (x in 0 until TILE) {
            val a = luma[(ay + y) * SIZE + ax + x]
            val b = luma[(by + y) * SIZE + bx + x]
            sa += a; sb += b; saa += a * a; sbb += b * b; sab += a * b
        }
        val n = (TILE * TILE).toFloat()
        val va = saa - sa * sa / n
        val vb = sbb - sb * sb / n
        if (va < 1f || vb < 1f) return 0f
        return (sab - sa * sb / n) / sqrt(va * vb)
    }

    private fun shrink(argb: IntArray, w: Int, h: Int) {
        for (y in 0 until SIZE) {
            val y0 = y * h / SIZE
            val y1 = max(y0 + 1, (y + 1) * h / SIZE)
            for (x in 0 until SIZE) {
                val x0 = x * w / SIZE
                val x1 = max(x0 + 1, (x + 1) * w / SIZE)
                var sum = 0
                for (yy in y0 until y1) for (xx in x0 until x1) {
                    val p = argb[yy * w + xx]
                    sum += (p shr 16 and 255) * 77 + (p shr 8 and 255) * 150 + (p and 255) * 29
                }
                luma[y * SIZE + x] = sum / 256f / ((y1 - y0) * (x1 - x0))
            }
        }
    }

    companion object {
        /** How often a frame is worth looking at. */
        const val INTERVAL_NANOS = 400_000_000L
        const val LATER_INTERVAL_NANOS = 2_000_000_000L

        private const val SIZE = 128
        private const val TILE = 8
        /** Pixels of 64 in a half, so up to a tenth of the picture's width. */
        private const val SHIFT = 6
        private const val SAME = 0.85f
        private const val BLACK = 14f
        private const val MIN_TEXTURE = 1.5f
        private const val MIN_TILES = 10
        private const val MIN_CHANGE = 0.4f
        private const val PAIR = 0.6f
        private const val FLAT = 0.35f
        private const val MARGIN = 0.25f
        const val VOTES = 3
        const val VOTES_PAIR = 4
        const val VOTES_AGAINST_NAME = 12
        const val VOTES_TO_CHANGE = 6
    }
}
