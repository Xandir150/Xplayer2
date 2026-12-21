package com.teleteh.xplayer2.player

import java.nio.IntBuffer

/** Pixel conversion for the depth readback. Pure, so it can be unit-tested on the JVM. */
internal object ReadbackPixels {

    /**
     * Fills [out] with ARGB ints from `GL_RGBA`/`GL_UNSIGNED_BYTE` pixels.
     *
     * [rgba] must be a LITTLE-ENDIAN int view of the bytes GL wrote (R, G, B, A in memory order), so
     * each int reads as `0xAABBGGRR`. Alpha and green are already in place and only red and blue
     * trade places. One bulk copy and a swap in an array replace four buffer reads per pixel.
     */
    fun rgbaToArgb(rgba: IntBuffer, out: IntArray) {
        rgba.rewind()
        rgba.get(out)
        for (i in out.indices) {
            val v = out[i]
            out[i] = (v and 0xFF00FF00.toInt()) or
                ((v and 0xFF) shl 16) or
                ((v ushr 16) and 0xFF)
        }
    }
}
