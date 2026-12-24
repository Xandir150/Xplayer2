package com.teleteh.xplayer2.player

import java.util.Random
import kotlin.math.roundToInt

/**
 * The noise of the renderer's dither, made once and read as a texture. Worked out in the shader for
 * each pixel it cost more than the HDR colours did (28 ms of 62 for a 3840x1080 frame on the
 * Mali-G52 of an XREAL Beam), and a 3D film lost frames.
 */
object DitherNoise {
    /** A side of the square that repeats over the picture. A power of two, or it cannot repeat. */
    const val SIZE = 256

    /**
     * [SIZE] by [SIZE] RGBA pixels. Red, green and blue each hold a noise of their own with a
     * triangular distribution from -1 to 1, stored as 0 to 255. Alpha is opaque.
     */
    fun pixels(): ByteArray {
        val random = Random(1)
        return ByteArray(SIZE * SIZE * 4) {
            if (it % 4 == 3) -1
            else ((random.nextFloat() + random.nextFloat()) * 127.5f).roundToInt().toByte()
        }
    }
}
