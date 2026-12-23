package com.teleteh.xplayer2.player

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Quiet films come up to the others, loud ones stay as they are, and nothing is clipped. */
class LoudnessLevelTest {

    private val rate = 48_000

    private fun tone(seconds: Double, db: Double, channels: Int = 2, hz: Double = 997.0): ShortArray {
        val a = 32767 * 10.0.pow(db / 20)
        return ShortArray((seconds * rate).toInt() * channels) { i ->
            (a * sin(2 * PI * hz * (i / channels) / rate)).toInt().toShort()
        }
    }

    private fun processor(channels: Int = 2) = LoudnessLevelAudioProcessor().apply {
        configure(AudioProcessor.AudioFormat(rate, channels, C.ENCODING_PCM_16BIT))
        flush()
    }

    /** In pieces of an odd size, the way a decoder hands them over. */
    private fun LoudnessLevelAudioProcessor.play(input: ShortArray, channels: Int = 2): ShortArray {
        val out = ShortArray(input.size)
        var at = 0
        val piece = 1537 * channels
        for (from in input.indices step piece) {
            val n = minOf(piece, input.size - from)
            val b = ByteBuffer.allocateDirect(n * 2).order(ByteOrder.nativeOrder())
            b.asShortBuffer().put(input, from, n)
            queueInput(b)
            assertEquals(0, b.remaining())
            val o = output.asShortBuffer()
            val got = o.remaining()
            o.get(out, at, got)
            at += got
        }
        // The pipeline says so on every pass.
        queueEndOfStream()
        queueEndOfStream()
        output.asShortBuffer().let { val n = it.remaining(); it.get(out, at, n); at += n }
        assertTrue(isEnded)
        flush()
        assertEquals("as much comes out as went in", input.size, at)
        return out
    }

    private fun rmsDb(x: ShortArray, fromSeconds: Double, seconds: Double, channels: Int = 2): Double {
        val a = (fromSeconds * rate).toInt() * channels
        val b = a + (seconds * rate).toInt() * channels
        var e = 0.0
        for (i in a until b) e += x[i].toDouble() * x[i]
        return 20 * log10(sqrt(e / (b - a)) / 32768)
    }

    private fun meter(x: ShortArray, channels: Int = 2) = LoudnessMeter(rate, channels).apply {
        for (i in x.indices step channels) {
            for (c in 0 until channels) add(c, x[i + c] / 32768f)
            endFrame()
        }
    }

    @Test
    fun `the meter reads the reference tones of the standard`() {
        // EBU Tech 3341: a stereo sine of 1 kHz at -23 dBFS reads -23 LUFS.
        assertEquals(-23.0, meter(tone(20.0, -23.0)).loudness()!!, 0.15)
        assertEquals(-33.0, meter(tone(20.0, -33.0)).loudness()!!, 0.15)
        // Quiet passages are left out.
        val mixed = tone(10.0, -36.0) + tone(60.0, -23.0) + tone(10.0, -36.0)
        assertEquals(-23.0, meter(mixed).loudness()!!, 0.2)
        // One channel is heard from both sides.
        assertEquals(-23.0, meter(tone(20.0, -23.0, channels = 1), channels = 1).loudness()!!, 0.15)
    }

    @Test
    fun `a quiet film reaches the common level within seconds`() {
        val x = tone(40.0, -28.0)
        val out = processor().play(x)
        assertEquals(9.0, rmsDb(out, 5.0, 4.0) - rmsDb(x, 5.0, 4.0), 0.3)
        assertEquals(12.0, rmsDb(out, 30.0, 8.0) - rmsDb(x, 30.0, 8.0), 0.3)
    }

    @Test
    fun `a film that is loud enough is not touched`() {
        val x = tone(10.0, -13.0)
        val out = processor().play(x)
        assertArrayEquals(x, out)
    }

    @Test
    fun `there is a limit to the raise and silence is not raised`() {
        val x = tone(50.0, -45.0)
        assertEquals(15.0, rmsDb(processor().play(x), 42.0, 7.0) - rmsDb(x, 42.0, 7.0), 0.2)
        val p = processor()
        p.play(ShortArray(rate * 2 * 20))
        val first = p.play(tone(1.0, -28.0))
        assertEquals(-31.0, rmsDb(first, 0.1, 0.8), 0.3)
    }

    @Test
    fun `a sudden loud scene is turned down, not clipped`() {
        val out = processor().play(tone(12.0, -30.0) + tone(3.0, -3.0, hz = 100.0))
        // A clipped sine stands at full scale for long runs, a limited one only touches it.
        var run = 0
        var longest = 0
        for (i in out.indices step 2) {
            run = if (abs(out[i].toInt()) >= 32760) run + 1 else 0
            longest = maxOf(longest, run)
        }
        assertTrue("stood at the limit for $longest samples", longest < 12)
        // And the step from sample to sample stays that of a sine.
        val from = (12.5 * rate).toInt() * 2
        for (i in from until out.size - 2 step 2) {
            assertTrue(abs(out[i + 2] - out[i]) < 32768 * 2 * PI * 100 / rate * 1.3)
        }
    }

    @Test
    fun `a jump keeps the level, another sound track is measured anew`() {
        val p = processor()
        p.play(tone(40.0, -28.0))
        p.flush()
        assertEquals(-19.0, rmsDb(p.play(tone(1.0, -28.0)), 0.1, 0.8), 0.4)
        p.startOver()
        val loud = p.play(tone(10.0, -14.0))
        assertEquals(-17.0, rmsDb(loud, 8.0, 2.0), 0.2)
    }

    @Test
    fun `surround on its way to a receiver is left alone`() {
        val f = AudioProcessor.AudioFormat(rate, 6, C.ENCODING_PCM_16BIT)
        assertEquals(AudioProcessor.AudioFormat.NOT_SET, LoudnessLevelAudioProcessor().configure(f))
    }

    @Test
    fun `a loud scene after a long quiet opening comes down within a second`() {
        val x = tone(120.0, -35.0) + tone(5.0, -14.0)
        val out = processor().play(x)
        assertTrue(rmsDb(out, 100.0, 10.0) - rmsDb(x, 100.0, 10.0) > 14)
        assertTrue(rmsDb(out, 121.5, 1.0) - rmsDb(x, 121.5, 1.0) < 5)
    }

    @Test
    fun `talk after a shot is soon as loud as before`() {
        val x = tone(300.0, -28.0) + tone(1.5, -12.0) + tone(20.0, -28.0)
        val out = processor().play(x)
        fun raise(at: Double, s: Double) = rmsDb(out, at, s) - rmsDb(x, at, s)
        assertEquals(12.0, raise(295.0, 4.0), 0.3)
        assertTrue(raise(301.0, 0.4) < 6)
        assertTrue("only ${raise(305.0, 1.0)}", raise(305.0, 1.0) > 10)
    }

    @Test
    fun `a loud logo does not keep a quiet film down for long`() {
        val x = tone(20.0, -16.0) + tone(100.0, -35.0)
        assertTrue(rmsDb(processor().play(x), 100.0, 10.0) - rmsDb(x, 100.0, 10.0) > 10)
    }

    @Test
    fun `another output keeps what is known about the film`() {
        val p = processor()
        p.play(tone(40.0, -28.0))
        p.reset()
        p.configure(AudioProcessor.AudioFormat(rate, 6, C.ENCODING_PCM_16BIT))
        p.flush()
        p.reset()
        p.configure(AudioProcessor.AudioFormat(rate, 2, C.ENCODING_PCM_16BIT))
        p.flush()
        assertEquals(-19.0, rmsDb(p.play(tone(1.0, -28.0)), 0.1, 0.8), 0.4)
    }

    @Test
    fun `sound shorter than the look ahead comes out whole`() {
        val x = tone(0.002, -10.0)
        assertArrayEquals(x, processor().play(x))
    }

    @Test
    fun `an old strong boost is not put on top of the raise`() {
        assertEquals(600, com.teleteh.xplayer2.data.RecentStore.savedBoost(-1, 1800))
        assertEquals(0, com.teleteh.xplayer2.data.RecentStore.savedBoost(-1, 0))
        assertEquals(1800, com.teleteh.xplayer2.data.RecentStore.savedBoost(1800, 0))
    }

    @Test
    fun `in surround the sides count more and the subwoofer not at all`() {
        fun only(channel: Int, channels: Int): Double? {
            val mono = tone(20.0, -23.0, 1)
            val x = ShortArray(mono.size * channels)
            for (i in mono.indices) x[i * channels + channel] = mono[i]
            return meter(x, channels).loudness()
        }
        for (channels in listOf(6, 8)) {
            val front = only(0, channels)!!
            assertEquals(front, only(2, channels)!!, 0.01)
            assertEquals(null, only(3, channels))
            val sides = if (channels == 6) listOf(4, 5) else listOf(6, 7)
            for (c in sides) assertEquals(front + 1.5, only(c, channels)!!, 0.05)
        }
        // The back pair of 7.1 counts as a front speaker.
        assertEquals(only(0, 8)!!, only(4, 8)!!, 0.01)
    }
}
