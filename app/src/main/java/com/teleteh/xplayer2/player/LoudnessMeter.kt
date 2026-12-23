package com.teleteh.xplayer2.player

import kotlin.math.PI
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.tan

/**
 * How loud a film is as a whole, in LUFS: the measure of ITU-R BS.1770 (K weighting, silence and
 * quiet passages left out). Of 5.1 and 7.1, in Android's channel order, the speakers at the sides
 * count 1.5 dB more and the subwoofer not at all, as the standard says. The past fades, quickly at first, so that a loud logo before a quiet
 * film is soon forgotten.
 */
internal class LoudnessMeter(sampleRate: Int, channels: Int) {

    var channels = channels
        private set

    private var shelf = Biquad.highShelf(sampleRate, channels)
    private var highPass = Biquad.highPass(sampleRate, channels)
    private var stepFrames = sampleRate / STEPS_PER_SECOND
    private val steps = DoubleArray(STEPS_PER_SCENE)
    private val weights = DoubleArray(BINS)
    private var stepCount = 0
    private var stepIndex = 0
    private var framesInStep = 0
    private var energy = 0.0

    /** Seconds of sound that count, silence is not among them. */
    var heardSeconds = 0.0
        private set

    /** One sample of one channel, -1..1. After the last channel call [endFrame]. */
    fun add(channel: Int, sample: Float) {
        val weight = weight(channel)
        if (weight == 0.0) return
        val v = highPass.run(channel, shelf.run(channel, sample.toDouble()))
        energy += v * v * weight
    }

    // 5.1: FL FR FC LFE BL BR (the surrounds at the sides). 7.1: FL FR FC LFE BL BR SL SR.
    private fun weight(channel: Int): Double = when {
        channels < 6 -> 1.0
        channel == 3 -> 0.0
        channels == 6 && channel >= 4 || channel >= 6 -> SIDE_WEIGHT
        else -> 1.0
    }

    /** True when there is a new measurement to read. */
    fun endFrame(): Boolean {
        if (++framesInStep < stepFrames) return false
        // One channel plays from both sides, as loud as two equal ones.
        steps[stepIndex] = energy / stepFrames * (if (channels == 1) 2 else 1)
        stepIndex = (stepIndex + 1) % STEPS_PER_SCENE
        stepCount++
        energy = 0.0
        framesInStep = 0
        if (stepCount < STEPS_PER_BLOCK) return false
        val block = last(STEPS_PER_BLOCK)
        if (block <= SILENCE) return false
        val fade = 0.5.pow(1.0 / (STEPS_PER_SECOND * (heardSeconds / 2).coerceIn(HALF_LIFE_FIRST, HALF_LIFE)))
        for (i in weights.indices) weights[i] *= fade
        weights[((block - SILENCE) / BIN_LU).toInt().coerceIn(0, BINS - 1)] += 1.0
        heardSeconds += 1.0 / STEPS_PER_SECOND
        return true
    }

    /** The last second, or what there is of it. */
    fun sceneLoudness(): Double = last(minOf(stepCount, STEPS_PER_SCENE))

    private fun last(count: Int): Double {
        var sum = 0.0
        for (i in 1..count) sum += steps[(stepIndex - i + STEPS_PER_SCENE) % STEPS_PER_SCENE]
        return loudnessOf(if (count == 0) 0.0 else sum / count)
    }

    /** The film so far, or null before anything was heard. */
    fun loudness(): Double? {
        val all = meanEnergy(0) ?: return null
        val gate = ((loudnessOf(all) - QUIET_GATE_LU - SILENCE) / BIN_LU).toInt().coerceIn(0, BINS - 1)
        return loudnessOf(meanEnergy(gate) ?: all)
    }

    private fun meanEnergy(from: Int): Double? {
        var sum = 0.0
        var weight = 0.0
        for (i in from until BINS) {
            if (weights[i] == 0.0) continue
            sum += weights[i] * BIN_ENERGY[i]
            weight += weights[i]
        }
        return if (weight > 0.0) sum / weight else null
    }

    /** After a jump, or for sound of another shape: what was measured stays, the filters start anew. */
    fun flush(sampleRate: Int, channels: Int) {
        this.channels = channels
        shelf = Biquad.highShelf(sampleRate, channels)
        highPass = Biquad.highPass(sampleRate, channels)
        stepFrames = sampleRate / STEPS_PER_SECOND
        stepCount = 0
        framesInStep = 0
        energy = 0.0
    }

    private companion object {
        const val STEPS_PER_SECOND = 10
        const val SIDE_WEIGHT = 1.41
        const val STEPS_PER_BLOCK = 4
        const val STEPS_PER_SCENE = 10
        const val SILENCE = -70.0
        const val QUIET_GATE_LU = 10.0
        const val BIN_LU = 0.25
        const val BINS = 300

        // Seconds after which half is forgotten: half of what was heard, between these.
        const val HALF_LIFE_FIRST = 15.0
        const val HALF_LIFE = 600.0

        val BIN_ENERGY = DoubleArray(BINS) { 10.0.pow((SILENCE + (it + 0.5) * BIN_LU + 0.691) / 10) }

        fun loudnessOf(energy: Double): Double =
            if (energy <= 0.0) -200.0 else -0.691 + 10 * log10(energy)
    }
}

/** A second-order filter with its own memory for each channel. */
private class Biquad(
    private val b0: Double, private val b1: Double, private val b2: Double,
    private val a1: Double, private val a2: Double,
    channels: Int,
) {
    private val z1 = DoubleArray(channels)
    private val z2 = DoubleArray(channels)

    fun run(channel: Int, x: Double): Double {
        val y = b0 * x + z1[channel]
        z1[channel] = b1 * x - a1 * y + z2[channel]
        z2[channel] = b2 * x - a2 * y
        return y
    }

    companion object {
        // The two filters of BS.1770, worked out for any sample rate.
        fun highShelf(rate: Int, channels: Int): Biquad {
            val k = tan(PI * 1681.974450955533 / rate)
            val q = 0.7071752369554196
            val vh = 10.0.pow(3.999843853973347 / 20)
            val vb = vh.pow(0.4996667741545416)
            val a0 = 1 + k / q + k * k
            return Biquad(
                (vh + vb * k / q + k * k) / a0, 2 * (k * k - vh) / a0, (vh - vb * k / q + k * k) / a0,
                2 * (k * k - 1) / a0, (1 - k / q + k * k) / a0, channels,
            )
        }

        fun highPass(rate: Int, channels: Int): Biquad {
            val k = tan(PI * 38.13547087602444 / rate)
            val q = 0.5003270373238773
            val a0 = 1 + k / q + k * k
            return Biquad(1.0, -2.0, 1.0, 2 * (k * k - 1) / a0, (1 - k / q + k * k) / a0, channels)
        }
    }
}
