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

    private fun play(input: ShortArray, channels: Int, subwoofer: (Int) -> Boolean = { false }): ShortArray {
        var format = AudioProcessor.AudioFormat(rate, channels, C.ENCODING_PCM_16BIT)
        var at = 0
        val fold = StereoFolddownAudioProcessor({ false }, subwoofer = { subwoofer(at / 2 / rate) })
        val active = filmSound(fold, LoudnessLevelAudioProcessor()).filter {
            val next = it.configure(format)
            it.flush(AudioProcessor.StreamMetadata.DEFAULT)
            if (it.isActive) format = next
            it.isActive
        }
        assertEquals("the glasses take stereo", 2, format.channelCount)
        val out = ShortArray(input.size / channels * 2)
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
    fun `without the subwoofer a loud scene is mixed as before, sample for sample`() {
        for (channels in listOf(6, 8)) {
            // Over full scale in the sum of all speakers, with a rumble that must not be heard.
            val x = ShortArray(rate * channels) { (30000 * sin(2 * PI * (90 + it % channels) * (it / channels) / rate)).toInt().toShort() }
            val p = StereoFolddownAudioProcessor({ false })
            p.configure(AudioProcessor.AudioFormat(rate, channels, C.ENCODING_PCM_16BIT))
            p.flush(AudioProcessor.StreamMetadata.DEFAULT)
            val b = ByteBuffer.allocateDirect(x.size * 2).order(ByteOrder.nativeOrder())
            b.asShortBuffer().put(x)
            p.queueInput(b)
            val got = ArrayList<Short>()
            fun take() = p.output.asShortBuffer().let { while (it.hasRemaining()) got += it.get() }
            take()
            p.queueEndOfStream()
            take()
            assertEquals(rate * 2, got.size)
            var cut = 0
            for (i in 0 until rate) for (ear in 0..1) {
                val at = i * channels
                var v = x[at + ear].toFloat() + x[at + 2].toFloat() * 0.7071f + x[at + 4 + ear].toFloat() * 0.7071f
                if (channels == 8) v += x[at + 6 + ear].toFloat() * 0.7071f
                v *= 0.59f
                if (abs(v) > 32768) cut++
                assertEquals("frame $i of $channels", v.coerceIn(-32768f, 32767f).toInt().toShort(), got[i * 2 + ear])
            }
            assertTrue("the scene was not loud enough to tell", cut > 1000)
        }
    }

    @Test
    fun `the limiter lets go completely after a peak`() {
        for (rate in listOf(48_000, 192_000)) {
            val limiter = PeakLimiter(rate, 1)
            val out = ByteBuffer.allocateDirect(rate * 3 * 2).order(ByteOrder.nativeOrder())
            for (i in 0 until rate * 3) {
                limiter.put(0, if (i < 100) 60_000f else 20_000f)
                limiter.next(out)
            }
            out.flip()
            val s = out.asShortBuffer()
            assertTrue(s.get(200) < 20_000)
            assertEquals(20_000, s.get(s.limit() - 1).toInt())
        }
    }

    /** The way a 5.1 film uses it: a rumble in the subwoofer channel only. */
    private fun rumble(seconds: Int, channels: Int, a: Int = 6000) = ShortArray(seconds * rate * channels).also {
        for (i in 0 until seconds * rate) it[i * channels + 3] = (a * sin(2 * PI * 50 * i / rate)).toInt().toShort()
    }

    @Test
    fun `the subwoofer is left out unless asked for`() {
        assertTrue(play(rumble(1, 6), 6).all { it.toInt() == 0 })
        for (channels in listOf(6, 8)) {
            val out = play(rumble(1, channels), channels) { true }
            for (i in out.indices step 2) assertEquals(out[i], out[i + 1])
            assertEquals(6000 * 0.59, out.maxOf { it.toInt() }.toDouble(), 5.0)
        }
    }

    @Test
    fun `the subwoofer comes in during a film without a click`() {
        val out = play(rumble(3, 6), 6) { second -> second >= 1 }
        assertTrue(out.take(rate).all { it.toInt() == 0 })
        assertTrue(out.drop(rate * 4).any { it > 3000 })
        val step = 6000 * 0.59 * 2 * PI * 50 / rate * 2
        for (i in 0 until out.size - 2 step 2) assertTrue(abs(out[i + 2] - out[i]) < step + 2)
    }

    @Test
    fun `a subwoofer on top of a loud scene is not clipped`() {
        // Front speakers and rumble near full scale, their peaks together: more than fits.
        val x = rumble(6, 6, 32000)
        for (i in 0 until 6 * rate) for (c in 0..2) x[i * 6 + c] = x[i * 6 + 3]
        val out = play(x, 6) { true }
        var run = 0
        var longest = 0
        for (i in out.indices step 2) {
            run = if (abs(out[i].toInt()) >= 32760) run + 1 else 0
            longest = maxOf(longest, run)
        }
        assertTrue("stood at the limit for $longest samples", longest < 25)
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
