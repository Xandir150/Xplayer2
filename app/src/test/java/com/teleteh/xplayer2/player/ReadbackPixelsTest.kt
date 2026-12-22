package com.teleteh.xplayer2.player

import org.junit.Assert.assertArrayEquals
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.random.Random

class ReadbackPixelsTest {

    /** The byte-by-byte conversion this replaced: the output must stay identical to it, rows aside. */
    private fun reference(bytes: ByteArray) = IntArray(bytes.size / 4) { i ->
        val r = bytes[i * 4].toInt() and 0xFF
        val g = bytes[i * 4 + 1].toInt() and 0xFF
        val b = bytes[i * 4 + 2].toInt() and 0xFF
        val a = bytes[i * 4 + 3].toInt() and 0xFF
        (a shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun direct(bytes: ByteArray): ByteBuffer =
        ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.LITTLE_ENDIAN).apply { put(bytes) }

    @Test
    fun `rgba bytes become argb ints`() {
        val bytes = byteArrayOf(0x11, 0x22, 0x33, 0xFF.toByte(), 0xFE.toByte(), 0x80.toByte(), 0x01, 0x00)
        val out = IntArray(2)

        ReadbackPixels.rgbaToArgb(direct(bytes).apply { rewind() }.asIntBuffer(), out, 2)

        assertArrayEquals(intArrayOf(0xFF112233.toInt(), 0x00FE8001), out)
    }

    @Test
    fun `the bottom row GL reads first ends up last`() {
        val bytes = ByteArray(2 * 2 * 4)
        bytes[0] = 1   // red of the first pixel GL wrote: bottom left
        val out = IntArray(4)

        ReadbackPixels.rgbaToArgb(direct(bytes).apply { rewind() }.asIntBuffer(), out, 2)

        assertArrayEquals(intArrayOf(0, 0, 0x00010000, 0), out)
    }

    @Test
    fun `flipping rows turns a map upside down`() {
        assertArrayEquals(
            byteArrayOf(5, 6, 3, 4, 1, 2),
            ReadbackPixels.flipRows(byteArrayOf(1, 2, 3, 4, 5, 6), width = 2, height = 3)
        )
    }

    @Test
    fun `matches the byte-wise conversion and the view can be reused`() {
        val buffer = ByteBuffer.allocateDirect(256 * 4).order(ByteOrder.LITTLE_ENDIAN)
        val ints = buffer.asIntBuffer()
        val out = IntArray(256)
        repeat(3) { round ->
            val bytes = Random(round).nextBytes(256 * 4)
            buffer.rewind()
            buffer.put(bytes)

            ReadbackPixels.rgbaToArgb(ints, out, 16)

            val expected = reference(bytes).toList().chunked(16).reversed().flatten().toIntArray()
            assertArrayEquals(expected, out)
        }
    }
}
