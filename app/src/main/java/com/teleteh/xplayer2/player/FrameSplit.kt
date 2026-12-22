package com.teleteh.xplayer2.player

import kotlin.math.abs
import kotlin.math.min

/**
 * Where one eye's half of a packed 3D frame lies inside the decoder's buffer.
 *
 * A decoder's buffer may be larger than the picture: 1080 lines are stored as 1088, and the
 * SurfaceTexture matrix cuts the picture out of it. Half of the buffer is then not half of the
 * picture. Splitting at the middle of the buffer moved the two eyes of an over-under film 8 panel
 * lines apart, a vertical offset that no film has and that tires the eyes.
 *
 * The same matrix also leaves out one texel at each cropped edge, so that filtering does not pick
 * up the padding. That edge belongs to the whole picture; the seam between the eyes has none, and
 * without a correction one line of offset stays. Each half therefore gets the edge on both of its
 * sides, which also keeps a line of one eye out of the other.
 *
 * Both functions give the `uScale` and `uOffset` of a part that is [scale] of the picture and
 * starts at [offset] (0..1), applied after [matrix], along [axis] (0 = x, 1 = y) of the texture.
 * [size] is the picture's size on that axis in pixels. Without a crop they return their input.
 */
object FrameSplit {

    fun scale(matrix: FloatArray, axis: Int, size: Int, scale: Float): Float {
        val span = abs(matrix[axis] + matrix[4 + axis])
        if (span <= 0f) return scale
        val edge = edge(matrix, axis, size, span)
        return ((span + 2 * edge) * scale - 2 * edge) / span
    }

    fun offset(matrix: FloatArray, axis: Int, size: Int, scale: Float, offset: Float): Float {
        val span = abs(matrix[axis] + matrix[4 + axis])
        val low = low(matrix, axis)
        val edge = edge(matrix, axis, size, span)
        // The part starts (span + 2 * edge) * offset into the picture; the shader has already put
        // the picture's first visible point at `low`.
        return low * (1f - scale(matrix, axis, size, scale)) + (span + 2 * edge) * offset
    }

    /** The lowest texture coordinate of the picture. Only one of x and y feeds an axis. */
    private fun low(matrix: FloatArray, axis: Int): Float {
        val start = matrix[12 + axis]
        return min(start, start + matrix[axis] + matrix[4 + axis])
    }

    /**
     * What the matrix left out at each edge: a texel, or half of one for some formats. Pictures
     * start at the beginning of the buffer, so all that is before [low] is that edge; the limit of
     * one texel is for a picture that starts further in.
     */
    private fun edge(matrix: FloatArray, axis: Int, size: Int, span: Float): Float =
        if (size <= 2) 0f else low(matrix, axis).coerceIn(0f, span / (size - 2))
}
