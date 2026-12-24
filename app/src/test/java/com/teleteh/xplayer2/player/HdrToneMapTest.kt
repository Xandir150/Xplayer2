package com.teleteh.xplayer2.player

import android.media.MediaFormat
import com.teleteh.xplayer2.player.HdrToneMap.Source
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HdrToneMapTest {
    private fun sdr(source: Source, r: Double, g: Double = r, b: Double = r) =
        DoubleArray(3).also { HdrToneMap.convert(source, r, g, b, it) }

    @Test
    fun `either the decoder or the film can say that it is HDR`() {
        assertEquals(Source.PQ, HdrToneMap.sourceOf(MediaFormat.COLOR_TRANSFER_ST2084, null))
        assertEquals(Source.HLG, HdrToneMap.sourceOf(null, MediaFormat.COLOR_TRANSFER_HLG))
        assertEquals(Source.PQ, HdrToneMap.sourceOf(0, MediaFormat.COLOR_TRANSFER_ST2084))
        assertEquals(Source.SDR, HdrToneMap.sourceOf(MediaFormat.COLOR_TRANSFER_SDR_VIDEO, null))
        assertEquals(Source.SDR, HdrToneMap.sourceOf(null, null))
    }

    @Test
    fun `black stays black and the peak is white`() {
        for (source in listOf(Source.PQ, Source.HLG)) {
            assertArrayEquals(doubleArrayOf(0.0, 0.0, 0.0), sdr(source, 0.0), 1e-3)
            assertArrayEquals(doubleArrayOf(1.0, 1.0, 1.0), sdr(source, 1.0), 2e-3)
        }
    }

    @Test
    fun `white of the film is nearly the white of the screen`() {
        // 203 nits: 0.58 in PQ, 0.75 in HLG (BT.2408).
        assertTrue(sdr(Source.PQ, 0.5807)[0] in 0.8..0.95)
        assertTrue(sdr(Source.HLG, 0.75)[0] in 0.8..0.95)
    }

    @Test
    fun `middle grey keeps its light`() {
        // 26 nits is the 18 percent grey (BT.2408): 0.38 in both.
        val expected = Math.pow(26.0 / 203, 1 / 2.2)
        assertEquals(expected, sdr(Source.PQ, 0.38)[0], 0.02)
        assertEquals(expected, sdr(Source.HLG, 0.38)[0], 0.03)
    }

    @Test
    fun `grey stays grey and never gets darker with more light`() {
        for (source in listOf(Source.PQ, Source.HLG)) {
            var last = -1.0
            for (i in 0..200) {
                val c = sdr(source, i / 200.0)
                assertEquals(c[0], c[1], 2e-3)
                assertEquals(c[0], c[2], 2e-3)
                assertTrue("$source $i", c[0] >= last - 1e-9)
                last = c[0]
            }
        }
    }

    @Test
    fun `a red of the ordinary range comes back saturated`() {
        // BT.709 red at 100 nits, written in BT.2020 PQ.
        val c = sdr(Source.PQ, 0.4622, 0.2592, 0.1431)
        assertTrue("red ${c[0]}", c[0] > 0.65)
        assertTrue("green ${c[1]} blue ${c[2]}", c[1] < 0.12 && c[2] < 0.12)
    }

    /** What `forScreen` of the shader takes from the table: four points of the cell. */
    private fun fromTable(table: IntArray, r: Double, g: Double, b: Double): DoubleArray {
        val n = HdrToneMap.SIZE
        val at = doubleArrayOf(r, g, b).map { it * (n - 1) }
        val corner = IntArray(3) { minOf(at[it].toInt(), n - 2) }
        val part = DoubleArray(3) { at[it] - corner[it] }
        val out = DoubleArray(3)
        fun add(weight: Double) {
            val pixel = table[corner[1] * n * n + corner[2] * n + corner[0]]
            for (c in 0..2) out[c] += weight * (pixel ushr (10 * c) and 1023) / 1023.0
        }
        val order = (0..2).sortedByDescending { part[it] }
        add(1 - part[order[0]])
        for (i in 0..2) {
            corner[order[i]]++
            add(part[order[i]] - if (i < 2) part[order[i + 1]] else 0.0)
        }
        return out
    }

    @Test
    fun `a grey ramp out of the table has no rings`() {
        for (source in listOf(Source.PQ, Source.HLG)) {
            val table = HdrToneMap.table(source)
            var last = 0.0
            // Every code of a 10-bit film.
            for (code in 0..1023) {
                val v = code / 1023.0
                val c = fromTable(table, v, v, v)
                assertEquals("$source $code", sdr(source, v)[0], c[0], 1.0 / 255)
                // The rounded primaries leave a few greys of the table one 10-bit code apart.
                assertEquals(c[0], c[1], 1.5 / 1023)
                assertEquals(c[0], c[2], 1.5 / 1023)
                assertTrue("$source falls at $code", c[0] >= last - 1.0 / 1023)
                last = c[0]
            }
        }
    }

    @Test
    fun `the table holds the colours where the shader looks for them`() {
        val n = HdrToneMap.SIZE
        val table = HdrToneMap.table(Source.PQ)
        assertEquals(n * n * n, table.size)
        val r = 20; val g = 11; val b = 5
        val expected = sdr(Source.PQ, r / 32.0, g / 32.0, b / 32.0)
        val pixel = table[g * n * n + b * n + r]
        assertEquals(expected[0], (pixel and 1023) / 1023.0, 1e-3)
        assertEquals(expected[1], (pixel ushr 10 and 1023) / 1023.0, 1e-3)
        assertEquals(expected[2], (pixel ushr 20 and 1023) / 1023.0, 1e-3)
    }

    @Test
    fun `a copied frame gets the colours of the glasses`() {
        fun packed(r: Double, g: Double, b: Double) =
            listOf(r, g, b).foldIndexed(3 shl 30) { i, all, v -> all or (Math.round(v * 1023).toInt() shl (10 * i)) }
        for (source in listOf(Source.PQ, Source.HLG)) {
            val frame = intArrayOf(packed(0.0, 0.0, 0.0), packed(0.55, 0.4, 0.3), packed(1.0, 1.0, 1.0))
            HdrToneMap.frameToSdr(source, frame)
            assertEquals(0xFF000000.toInt(), frame[0])
            assertEquals(0xFFFFFFFF.toInt(), frame[2])
            val expected = sdr(source, 0.55, 0.4, 0.3)
            for (i in 0..2) assertEquals(expected[i] * 255, ((frame[1] ushr (16 - 8 * i)) and 0xFF).toDouble(), 1.0)
        }
    }
}
