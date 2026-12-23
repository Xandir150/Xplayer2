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
import kotlin.math.log10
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

    // --- Surround that goes on to the platform's spatialiser ---

    /** The film's sound the way the player sets it up; a switch during a film is a new [setUp]. */
    private class Sound(private val rate: Int, private val receiver: Boolean = false) {
        var spatial = true
        var boost = 0.0
            set(value) {
                field = value
                level.surroundBoostDb = value
            }
        private val fold = StereoFolddownAudioProcessor({ receiver }, { _, _ -> spatial })
        private val level = LoudnessLevelAudioProcessor()
        private val chain = filmSound(fold, level)
        private var active = emptyList<AudioProcessor>()
        var channelsOut = 0
            private set

        fun setUp(channels: Int) {
            var format = AudioProcessor.AudioFormat(rate, channels, C.ENCODING_PCM_16BIT)
            active = chain.filter {
                val next = it.configure(format)
                it.flush(AudioProcessor.StreamMetadata.DEFAULT)
                if (it.isActive) format = next
                it.isActive
            }
            channelsOut = format.channelCount
        }

        fun play(input: ShortArray, channels: Int): ShortArray {
            val out = ShortArray(input.size / channels * channelsOut)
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
    }

    private fun rms(x: ShortArray, channel: Int, channels: Int, fromSecond: Int, toSecond: Int): Double {
        var e = 0.0
        for (i in fromSecond * rate until toSecond * rate) {
            val v = x[i * channels + channel].toDouble()
            e += v * v
        }
        return sqrt(e / ((toSecond - fromSecond) * rate))
    }

    private fun loudnessOfAll(x: ShortArray, channels: Int, fromSecond: Int): Double {
        val m = LoudnessMeter(rate, channels)
        for (i in fromSecond * rate * channels until x.size - channels + 1 step channels) {
            for (c in 0 until channels) m.add(c, x[i + c] / 32768f)
            m.endFrame()
        }
        return m.loudness()!!
    }

    private val every = (0..7).toList()

    @Test
    fun `surround for the spatialiser is raised, every speaker by the same amount`() {
        for (channels in listOf(6, 8)) {
            val sound = Sound(rate).apply { setUp(channels) }
            assertEquals(channels, sound.channelsOut)
            val x = film(60, -28.0, channels, every.take(channels))
            val y = sound.play(x, channels)
            val gains = every.take(channels).map { rms(y, it, channels, 40, 55) / rms(x, it, channels, 40, 55) }
            assertTrue("not raised: $gains", gains.min() > 2.0)
            assertTrue("speakers moved against each other: $gains", gains.max() / gains.min() < 1.01)
        }
    }

    @Test
    fun `quiet and loud surround films come together for the spatialiser too`() {
        val quiet = Sound(rate).apply { setUp(6) }.play(film(60, -28.0, 6, listOf(0, 1, 2, 4, 5)), 6)
        val loud = Sound(rate).apply { setUp(6) }.play(film(60, -21.0, 6, listOf(0, 1, 2, 4, 5)), 6)
        val a = loudnessOfAll(quiet, 6, 40)
        val b = loudnessOfAll(loud, 6, 40)
        assertTrue("quiet $a, loud $b", abs(a - b) < 4)
    }

    @Test
    fun `raised surround is not clipped`() {
        val x = film(40, -28.0, 6, every.take(6))
        for (i in 35 * rate until 38 * rate) x[i * 6 + 2] = (30000 * sin(2 * PI * 200 * i / rate)).toInt().toShort()
        val y = Sound(rate).apply { setUp(6) }.play(x, 6)
        var run = 0
        var longest = 0
        for (i in 2 until y.size step 6) {
            run = if (abs(y[i].toInt()) >= 32760) run + 1 else 0
            longest = maxOf(longest, run)
        }
        assertTrue("stood at the limit for $longest samples", longest < 12)
    }

    @Test
    fun `spatial sound switched twice at once leaves the level as it was`() {
        val x = film(60, -24.0, 6, listOf(0, 1, 2, 4, 5))
        val sound = Sound(rate).apply { spatial = false; setUp(6) }
        val before = rms(sound.play(x, 6), 0, 2, 50, 59) / rms(x, 0, 6, 50, 59)

        // Off and on again in the quick settings, with the film paused.
        sound.spatial = true
        sound.setUp(6)
        sound.spatial = false
        sound.setUp(6)
        val back = sound.play(x, 6)
        assertEquals(before, rms(back, 0, 2, 0, 1) / rms(x, 0, 6, 0, 1), before * 0.05)
    }

    @Test
    fun `a quiet passage right after a switch does not move the level`() {
        val speakers = listOf(0, 1, 2, 4, 5)
        val sound = Sound(rate).apply { spatial = false; setUp(6) }
        sound.play(film(60, -24.0, 6, speakers), 6)
        sound.spatial = true
        sound.setUp(6)
        val quiet = film(20, -40.0, 6, speakers)
        val out = sound.play(quiet, 6)
        val first = rms(out, 0, 6, 0, 1) / rms(quiet, 0, 6, 0, 1)
        assertEquals(first, rms(out, 0, 6, 10, 19) / rms(quiet, 0, 6, 10, 19), first * 0.05)
    }

    @Test
    fun `a film too quiet for the full raise does not jump after a switch`() {
        val x = film(60, -32.0, 6, listOf(0, 1, 2, 4, 5))
        val sound = Sound(rate).apply { spatial = false; setUp(6) }
        val before = rms(sound.play(x, 6), 0, 2, 50, 59) / rms(x, 0, 6, 50, 59)
        // In the left ear of the mix are the front, the centre and the surround speaker.
        val each = before / (0.59 * sqrt(2.0)) * 0.59
        sound.spatial = true
        sound.setUp(6)
        val out = sound.play(x, 6)
        assertEquals(each, rms(out, 0, 6, 10, 19) / rms(x, 0, 6, 10, 19), each * 0.05)
        // Nor later, when the new measurement has its say.
        assertEquals(each, rms(out, 0, 6, 50, 59) / rms(x, 0, 6, 50, 59), each * 0.05)
    }

    @Test
    fun `a film is raised alike whether it starts mixed here or spatialised`() {
        // Too quiet for the full raise, in between, and loud enough to be left as it is.
        for (db in listOf(-32.0, -24.0, -17.0, -8.0)) {
            val x = film(60, db, 6, listOf(0, 1, 2, 4, 5))
            fun raise(spatial: Boolean): Double {
                val sound = Sound(rate).apply { this.spatial = spatial; setUp(6) }
                return rms(sound.play(x, 6), 0, sound.channelsOut, 50, 59) / rms(x, 0, 6, 50, 59)
            }
            // The mix takes 4.6 dB off every speaker, and in one ear of it are three of them.
            val mixed = raise(false) / sqrt(2.0)
            // The loudness of a mix and of its speakers differ by what is in them: 2 dB at most.
            val spatial = raise(true)
            assertTrue("at $db dB: mixed $mixed, spatialised $spatial", abs(20 * log10(spatial / mixed)) < 2.0)
        }
    }

    @Test
    fun `the boost reaches every speaker on the way to the spatialiser`() {
        for (channels in listOf(6, 8)) {
            val x = film(20, -34.0, channels, every.take(channels))
            fun play(boost: Double) = Sound(rate).apply { this.boost = boost; setUp(channels) }.play(x, channels)
            val plain = play(0.0)
            val boosted = play(6.0)
            for (c in 0 until channels) {
                val more = 20 * log10(rms(boosted, c, channels, 5, 15) / rms(plain, c, channels, 5, 15))
                assertEquals("speaker $c of $channels", 6.0, more, 0.1)
            }
        }
    }

    @Test
    fun `the boost changed during a film is heard, and our mix is not boosted twice`() {
        val x = film(20, -34.0, 6, every.take(6))
        // The raise of the film grows by itself: compared with the same film without the boost.
        val sound = Sound(rate).apply { setUp(6) }
        val plain = Sound(rate).apply { setUp(6) }
        sound.play(x, 6)
        plain.play(x, 6)
        sound.boost = 6.0
        val more = 20 * log10(rms(sound.play(x, 6), 0, 6, 5, 15) / rms(plain.play(x, 6), 0, 6, 5, 15))
        assertEquals(6.0, more, 0.1)

        fun mixed(boost: Double) = Sound(rate).apply { this.boost = boost; spatial = false; setUp(6) }.play(x, 6)
        assertTrue(mixed(0.0).contentEquals(mixed(6.0)))
    }

    @Test
    fun `the way the sound goes is told when it changes`() {
        var spatial = false
        var told = 0
        val fold = StereoFolddownAudioProcessor({ false }, { _, _ -> spatial })
        fold.onHandOverChanged = { told++ }
        val surround = AudioProcessor.AudioFormat(rate, 6, C.ENCODING_PCM_16BIT)
        fold.configure(surround)
        assertEquals(0, told)
        spatial = true
        fold.configure(surround)
        fold.configure(surround)
        assertEquals(1, told)
        // The sink is set up anew: nothing has changed until it says so.
        fold.reset()
        assertEquals(1, told)
        assertTrue(fold.handsToSpatializer)
        fold.configure(AudioProcessor.AudioFormat(rate, 2, C.ENCODING_PCM_16BIT))
        assertEquals(2, told)
        assertTrue(!fold.handsToSpatializer)
    }

    @Test
    fun `a film raised a little comes back from two switches as it was`() {
        val x = film(60, -17.0, 6, listOf(0, 1, 2, 4, 5))
        val sound = Sound(rate).apply { spatial = false; setUp(6) }
        val before = rms(sound.play(x, 6), 0, 2, 50, 59) / rms(x, 0, 6, 50, 59)
        sound.spatial = true
        sound.setUp(6)
        sound.spatial = false
        sound.setUp(6)
        assertEquals(before, rms(sound.play(x, 6), 0, 2, 0, 1) / rms(x, 0, 6, 0, 1), before * 0.05)
    }

    @Test
    fun `a hit in the subwoofer channel does not turn the talk down`() {
        fun talk(hit: Boolean): Double {
            val x = film(40, -28.0, 6, every.take(6).filter { it != 3 })
            if (hit) {
                for (i in 35 * rate until 38 * rate) x[i * 6 + 3] = (30000 * sin(2 * PI * 50 * i / rate)).toInt().toShort()
            }
            val y = Sound(rate).apply { setUp(6) }.play(x, 6)
            return rms(y, 2, 6, 35, 38)
        }
        assertEquals(talk(false), talk(true), 1.0)
    }

    @Test
    fun `surround for a receiver is not touched`() {
        val x = film(20, -28.0, 6, every.take(6))
        val sound = Sound(rate, receiver = true).apply { setUp(6) }
        assertEquals(6, sound.channelsOut)
        assertTrue(sound.play(x, 6).contentEquals(x))
    }

    @Test
    fun `spatial sound switched during a film keeps the level it had`() {
        val x = film(60, -24.0, 6, listOf(0, 1, 2, 4, 5))
        val sound = Sound(rate).apply { spatial = false; setUp(6) }
        val mixed = sound.play(x, 6)
        val before = rms(mixed, 0, 2, 50, 59) / rms(x, 0, 6, 50, 59)

        sound.spatial = true
        sound.setUp(6)
        val surround = sound.play(x, 6)
        // In the left ear of the mix are the front, the centre and the surround speaker.
        val raise = before / (0.59 * sqrt(2.0))
        // Right after the switch each speaker is raised by that, less what the mix takes off all:
        // no burst of sound.
        assertEquals(raise * 0.59, rms(surround, 0, 6, 0, 1) / rms(x, 0, 6, 0, 1), raise * 0.59 * 0.05)

        sound.spatial = false
        sound.setUp(6)
        val back = sound.play(x, 6)
        // Nor a hole on the way back.
        assertTrue(rms(back, 0, 2, 0, 1) / rms(x, 0, 6, 0, 1) > before * 0.7)
        assertEquals(before, rms(back, 0, 2, 50, 59) / rms(x, 0, 6, 50, 59), before * 0.1)
    }

    // --- How loud a film comes out, on each way it can go ---

    /** Our stereo mix alone, before anything is raised. */
    private fun folded(input: ShortArray, channels: Int): ShortArray {
        val sound = StereoFolddownAudioProcessor({ false })
        sound.configure(AudioProcessor.AudioFormat(rate, channels, C.ENCODING_PCM_16BIT))
        sound.flush(AudioProcessor.StreamMetadata.DEFAULT)
        val b = ByteBuffer.allocateDirect(input.size * 2).order(ByteOrder.nativeOrder())
        b.asShortBuffer().put(input)
        sound.queueInput(b)
        val s = sound.output.asShortBuffer()
        return ShortArray(s.remaining()).also { s.get(it) }
    }

    private fun longestAtFullScale(x: ShortArray, channels: Int): Int {
        var longest = 0
        for (c in 0 until channels) {
            var run = 0
            for (i in c until x.size step channels) {
                run = if (abs(x[i].toInt()) >= 32760) run + 1 else 0
                longest = maxOf(longest, run)
            }
        }
        return longest
    }

    /** A network film gets this much boost unless the user chose another. */
    private val onlineBoostDb = PlayerActivity.DEFAULT_ONLINE_BOOST_MB / 100.0

    @Test
    fun `films come out at the common loudness, or as near as the raise allows, on every way`() {
        val target = LoudnessLevelAudioProcessor.TARGET_LUFS
        // Written out: a lower limit would leave quiet films quiet.
        val most = 15.0
        // What the mix takes off every speaker, and surround for the spatialiser gets less.
        val mixDown = 4.6
        val reached = mutableSetOf<String>()
        for (channels in listOf(2, 6, 8)) {
            // Far too quiet, quiet, and loud.
            for (db in listOf(-38.0, -22.0, -7.0)) {
                val speakers = if (channels == 2) listOf(0, 1) else every.take(channels).filter { it != 3 }
                val x = film(50, db, channels, speakers)
                for (spatial in if (channels == 2) listOf(false) else listOf(false, true)) {
                    for (boost in listOf(0.0, onlineBoostDb)) {
                        val sound = Sound(rate).apply { this.spatial = spatial; this.boost = boost; setUp(channels) }
                        val out = sound.play(x, channels)
                        val plain = if (spatial || channels == 2) x else folded(x, channels)
                        val before = loudnessOfAll(plain, sound.channelsOut, 35)
                        val down = if (spatial) mixDown else 0.0
                        // Raised to the target, within what may be raised; a loud film is left alone.
                        val expected = minOf(maxOf(target, before - down), before - down + most) +
                            // Ours to add only for surround that goes on; else the system's effect does.
                            if (spatial) boost else 0.0
                        val got = loudnessOfAll(out, sound.channelsOut, 35)
                        val case = "$channels ch, film at $db dB, spatial $spatial, boost $boost"
                        assertEquals(case, expected, got, 1.0)
                        assertTrue("clipped: $case", longestAtFullScale(out, sound.channelsOut) < 4)
                        if (abs(got - target - (if (spatial) boost else 0.0)) < 1.0) reached += "$channels $spatial"
                    }
                }
            }
        }
        // The quiet film of each shape did reach the target, not only its limit.
        assertEquals(setOf("2 false", "6 false", "6 true", "8 false", "8 true"), reached)
    }

    @Test
    fun `a loud scene in a raised network film is not clipped on any way`() {
        for (channels in listOf(2, 6, 8)) {
            val speakers = if (channels == 2) listOf(0, 1) else every.take(channels).filter { it != 3 }
            val x = film(40, -30.0, channels, speakers)
            for (spatial in if (channels == 2) listOf(false) else listOf(false, true)) {
                // A loud scene after half a minute of quiet, when the raise is at its largest. In the
                // mix the speakers add up, and all of them in one phase at full scale do not fit
                // before any raise (the mix cuts them, as it always did), so there they are quieter.
                val peak = if (!spatial && channels > 2) 12000 else 32000
                for (i in 35 * rate until 38 * rate) for (c in speakers) {
                    x[i * channels + c] = (peak * sin(2 * PI * 200 * i / rate)).toInt().toShort()
                }
                val sound = Sound(rate).apply { this.spatial = spatial; boost = onlineBoostDb; setUp(channels) }
                val out = sound.play(x, channels)
                // It was raised: several times louder than it came, or than our mix of it.
                val plain = if (spatial || channels == 2) x else folded(x, channels)
                val quiet = rms(out, 0, sound.channelsOut, 25, 34) / rms(plain, 0, sound.channelsOut, 25, 34)
                assertTrue("$channels ch, spatial $spatial: raised $quiet times only", quiet > 3.0)
                val longest = longestAtFullScale(out, sound.channelsOut)
                assertTrue("$channels ch, spatial $spatial: at the limit for $longest samples", longest < 4)
            }
        }
    }
}
