package com.teleteh.xplayer2.player

import java.nio.IntBuffer

/** Pixel conversion for the depth readback. Pure, so it can be unit-tested on the JVM. */
internal object ReadbackPixels {

    /**
     * Fills [out] with ARGB ints from `GL_RGBA`/`GL_UNSIGNED_BYTE` pixels, top row first. GL reads the
     * bottom row first, and the depth model was trained on upright pictures.
     *
     * [rgba] must be a LITTLE-ENDIAN int view of the bytes GL wrote (R, G, B, A in memory order), so
     * each int reads as `0xAABBGGRR`. Alpha and green are already in place and only red and blue
     * trade places. One bulk copy and a swap in an array replace four buffer reads per pixel.
     */
    fun rgbaToArgb(rgba: IntBuffer, out: IntArray, width: Int) {
        rgba.rewind()
        var row = out.size - width
        while (row >= 0) {
            rgba.get(out, row, width)
            row -= width
        }
        for (i in out.indices) {
            val v = out[i]
            out[i] = (v and 0xFF00FF00.toInt()) or
                ((v and 0xFF) shl 16) or
                ((v ushr 16) and 0xFF)
        }
    }

    /** [map] with its rows in reverse order: a top-first depth map as a GL texture wants it. */
    fun flipRows(map: ByteArray, width: Int, height: Int): ByteArray {
        val out = ByteArray(width * height)
        for (y in 0 until height) map.copyInto(out, (height - 1 - y) * width, y * width, (y + 1) * width)
        return out
    }
}
