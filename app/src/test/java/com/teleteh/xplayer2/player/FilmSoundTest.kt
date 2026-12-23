package com.teleteh.xplayer2.player

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The whole way of a film's sound, as the player builds it. Guards what the owner approved by ear:
 * a quiet 5.1 film is about as loud as a loud stereo one, peaks are not clipped, no speaker is lost.
 */
class FilmSoundTest {

    private val rate = 48_000

    /** Level of one speaker at a time, in a film with slow swells the way speech and scenes have. */
    private fun film(seconds: Int, db: Double, channels: Int, speakers: List<Int>): ShortArray {
        val a = 32767 * 10.0.pow(db / 20)
        val out = ShortArray(seconds * rate * channels)
        for (i in 0 until seconds * rate) {
            val swell = 0.55 + 0.45 * sin(2 * PI * i / rate / 7)
            for (c in speakers) {
                out[i * channels + c] = (a * swell * sin(2 * PI * (440 + 110 * c) * i / rate)).toInt().toShort()
            }
        }
        return out
    }

    private fun play(input: ShortArray, channels: Int): ShortArray {
        var format = AudioProcessor.AudioFormat(rate, channels, C.ENCODING_PCM_16BIT)
        val active = filmSound(StereoFolddownAudioProcessor({ false }), LoudnessLevelAudioProcessor()).filter {
            val next = it.configure(format)
            it.flush(AudioProcessor.StreamMetadata.DEFAULT)
            if (it.isActive) format = next
            it.isActive
        }
        assertEquals("the glasses take stereo", 2, format.channelCount)
        val out = ShortArray(input.size / channels * 2)
        var at = 0
        val piece = 1536 * channels
        for (from in input.indices step piece) {
            val n = minOf(piece, input.size - from)
            var b = ByteBuffer.allocateDirect(n * 2).order(ByteOrder.nativeOrder())
            b.asShortBuffer().put(input, from, n)
            for (p in active) {
                p.queueInput(b)
                b = p.output
            }
            val s = b.asShortBuffer()
            val got = s.remaining()
            s.get(out, at, got)
            at += got
        }
        return out.copyOf(at)
    }

    private fun loudness(x: ShortArray, fromSecond: Int): Double {
        val m = LoudnessMeter(rate, 2)
        for (i in fromSecond * rate * 2 until x.size - 1 step 2) {
            m.add(0, x[i] / 32768f)
            m.add(1, x[i + 1] / 32768f)
            m.endFrame()
        }
        return m.loudness()!!
    }

    @Test
    fun `a quiet surround film is about as loud as a loud stereo one`() {
        // As measured on two real films: about -30 and -14 LUFS once both are stereo.
        val quiet = play(film(60, -19.0, 6, listOf(0, 1, 2, 4, 5)), 6)
        val loud = play(film(60, -11.0, 2, listOf(0, 1)), 2)
        val a = loudness(quiet, 40)
        val b = loudness(loud, 40)
        assertTrue("quiet $a, loud $b", abs(a - b) < 4)
    }

    @Test
    fun `peaks of a raised film are not clipped`() {
        val x = film(40, -22.0, 6, listOf(0, 1, 2, 4, 5))
        for (i in 35 * rate until 38 * rate) for (c in listOf(0, 1, 2, 4, 5)) {
            x[i * 6 + c] = (30000 * sin(2 * PI * 200 * i / rate)).toInt().toShort()
        }
        // All speakers in one phase: at a third of full scale the fold has room, the raise does not.
        val out = play(x.map { (it * 0.35).toInt().toShort() }.toShortArray(), 6)
        var run = 0
        var longest = 0
        for (i in out.indices step 2) {
            run = if (abs(out[i].toInt()) >= 32760) run + 1 else 0
            longest = maxOf(longest, run)
        }
        assertTrue("stood at the limit for $longest samples", longest < 12)
    }

    @Test
    fun `every speaker is heard on its side`() {
        for ((channels, left, right) in listOf(
            Triple(6, listOf(0, 4), listOf(1, 5)), Triple(8, listOf(0, 4, 6), listOf(1, 5, 7)),
        )) for (c in listOf(2) + left + right) {
            val out = play(film(2, -20.0, channels, listOf(c)), channels)
            fun ear(e: Int): Double {
                var s = 0.0
                for (i in e until out.size step 2) s += out[i].toDouble() * out[i]
                return sqrt(s / (out.size / 2))
            }
            val l = ear(0)
            val r = ear(1)
            when (c) {
                2 -> assertEquals("speech is the same in both ears", l, r, l * 0.001)
                in left -> assertTrue("$c of $channels: $l $r", l > 100 && r == 0.0)
                else -> assertTrue("$c of $channels: $l $r", r > 100 && l == 0.0)
            }
            assertTrue("$c of $channels is lost", maxOf(l, r) > 100)
        }
    }
}
