package com.teleteh.xplayer2.player

import android.media.MediaFormat
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * HDR colours for an ordinary screen. The decoder hands our GL path the film's own code values (PQ or
 * HLG, BT.2020), and shown as they are they look grey and washed out. Glasses take an SDR signal, so
 * the renderer converts them with the table made here: one lookup costs the same on any GPU, where
 * the formulas would cost dozens of powers for each pixel.
 */
object HdrToneMap {
    enum class Source { SDR, PQ, HLG }

    /**
     * What the decoder says of its frame, or else what the film says, as `MediaFormat.COLOR_TRANSFER_*` (the
     * values of Media3 are the same).
     */
    fun sourceOf(decoder: Int?, film: Int?): Source = of(decoder) ?: of(film) ?: Source.SDR

    private fun of(transfer: Int?) = when (transfer) {
        MediaFormat.COLOR_TRANSFER_ST2084 -> Source.PQ
        MediaFormat.COLOR_TRANSFER_HLG -> Source.HLG
        else -> null
    }

    /** Points of the table along each colour. */
    const val SIZE = 33

    /** Diffuse white of HDR video (BT.2408): the level that is the white of an SDR screen. */
    private const val WHITE_NITS = 203.0
    /** What most films are graded for. Brighter spots are as bright as this one. */
    private const val PEAK_NITS = 1000.0

    /**
     * The table as RGB10_A2 pixels: [SIZE] squares side by side, one for each blue level, with red to
     * the right and green downwards.
     */
    fun table(source: Source): IntArray {
        val out = IntArray(SIZE * SIZE * SIZE)
        val rgb = DoubleArray(3)
        val top = (SIZE - 1).toDouble()
        for (g in 0 until SIZE) for (b in 0 until SIZE) for (r in 0 until SIZE) {
            convert(source, r / top, g / top, b / top, rgb)
            out[g * SIZE * SIZE + b * SIZE + r] =
                ten(rgb[0]) or (ten(rgb[1]) shl 10) or (ten(rgb[2]) shl 20) or (3 shl 30)
        }
        return out
    }

    private fun ten(v: Double) = (v * 1023).roundToInt()

    /** A whole frame in place: the film's code values as RGB10_A2 in, opaque ARGB for an SDR screen out. */
    fun frameToSdr(source: Source, pixels: IntArray) {
        val rgb = DoubleArray(3)
        for (i in pixels.indices) {
            val p = pixels[i]
            convert(source, (p and 1023) / 1023.0, (p ushr 10 and 1023) / 1023.0, (p ushr 20 and 1023) / 1023.0, rgb)
            pixels[i] = (0xFF shl 24) or (eight(rgb[0]) shl 16) or (eight(rgb[1]) shl 8) or eight(rgb[2])
        }
    }

    private fun eight(v: Double) = (v * 255).roundToInt()

    /** One colour: code values 0..1 of the film in, code values 0..1 of an SDR screen in [out]. */
    fun convert(source: Source, r: Double, g: Double, b: Double, out: DoubleArray) {
        if (source == Source.SDR) {
            out[0] = r; out[1] = g; out[2] = b
            return
        }
        var lr: Double
        var lg: Double
        var lb: Double
        if (source == Source.PQ) {
            lr = pqToNits(r); lg = pqToNits(g); lb = pqToNits(b)
        } else {
            lr = hlgToScene(r); lg = hlgToScene(g); lb = hlgToScene(b)
            // The system gamma of a 1000 nit display (BT.2100).
            val y = 0.2627 * lr + 0.6780 * lg + 0.0593 * lb
            val gain = if (y > 0) PEAK_NITS * y.pow(0.2) else 0.0
            lr *= gain; lg *= gain; lb *= gain
        }
        // BT.2020 to BT.709 primaries.
        val sr = max(0.0, 1.6605 * lr - 0.5876 * lg - 0.0728 * lb)
        val sg = max(0.0, -0.1246 * lr + 1.1329 * lg - 0.0083 * lb)
        val sb = max(0.0, -0.0182 * lr - 0.1006 * lg + 1.1187 * lb)
        // All three by one factor, so that a bright colour keeps its hue.
        val brightest = max(sr, max(sg, sb))
        val gain = if (brightest > 0) rollOff(brightest) / brightest / WHITE_NITS else 0.0
        out[0] = encode(sr * gain); out[1] = encode(sg * gain); out[2] = encode(sb * gain)
    }

    private fun encode(v: Double) = min(1.0, v).pow(1 / 2.2)

    /** The curve of BT.2390: dark and middle tones stay, the highlights bend to fit below white. */
    private fun rollOff(nits: Double): Double {
        val peak = nitsToPq(PEAK_NITS)
        val limit = nitsToPq(WHITE_NITS) / peak
        val knee = 1.5 * limit - 0.5
        val e = min(1.0, nitsToPq(nits) / peak)
        if (e <= knee) return nits
        val t = (e - knee) / (1 - knee)
        val t2 = t * t
        val t3 = t2 * t
        val bent = (2 * t3 - 3 * t2 + 1) * knee + (t3 - 2 * t2 + t) * (1 - knee) + (3 * t2 - 2 * t3) * limit
        return pqToNits(bent * peak)
    }

    private const val M1 = 2610.0 / 16384
    private const val M2 = 2523.0 / 32
    private const val C1 = 3424.0 / 4096
    private const val C2 = 2413.0 / 128
    private const val C3 = 2392.0 / 128

    private fun pqToNits(code: Double): Double {
        val p = code.pow(1 / M2)
        return 10000 * (max(0.0, p - C1) / (C2 - C3 * p)).pow(1 / M1)
    }

    private fun nitsToPq(nits: Double): Double {
        val p = (nits / 10000).pow(M1)
        return ((C1 + C2 * p) / (1 + C3 * p)).pow(M2)
    }

    private const val HLG_A = 0.17883277
    private val hlgB = 1 - 4 * HLG_A
    private val hlgC = 0.5 - HLG_A * ln(4 * HLG_A)

    private fun hlgToScene(code: Double) =
        if (code <= 0.5) code * code / 3 else (exp((code - hlgC) / HLG_A) + hlgB) / 12
}
