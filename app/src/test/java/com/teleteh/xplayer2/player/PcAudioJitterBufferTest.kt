package com.teleteh.xplayer2.player

import com.teleteh.xplayer2.data.network.PcAudioFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The jitter buffer and drift corrector of `audio-design.md` §8, pinned at its exact numbers:
 * 60 ms target, 40 ms prebuffer, ±20 ms band held for 4 s before a one-chunk correction, hard
 * resync above 250 ms, and a pts gap of two chunk durations as a discontinuity.
 *
 * Every test drives the buffer the way the real feeder thread does — one [PcAudioJitterBuffer.pull]
 * per chunk period — so "time" here is playback time and nothing needs a clock. The iOS twin
 * (`PcAudioJitterBufferTests.swift`) runs the same scenarios against the same numbers; a change to
 * one belongs in both.
 */
class PcAudioJitterBufferTest {

    private val format = PcAudioFormat("pcm_s16le", 48_000, 2)

    /** 10 ms at 48 kHz stereo s16 = 480 sample-frames = 1920 bytes. */
    private val chunkBytes = 1920

    private val chunkUs = 10_000L

    /** One chunk, filled with [marker] so a pulled chunk can be traced back to what pushed it. */
    private fun chunk(marker: Int) = ByteArray(chunkBytes) { marker.toByte() }

    private fun markerOf(data: ByteArray): Int = data[0].toInt() and 0xFF

    private fun buffer() = PcAudioJitterBuffer(format)

    /** Pushes [count] contiguous chunks starting at chunk index [from]. */
    private fun PcAudioJitterBuffer.pushRun(from: Int, count: Int) {
        for (i in from until from + count) push(i * chunkUs, chunk(i % 251))
    }

    // --- the shape of the thing ------------------------------------------------------------------

    @Test
    fun `one pull is exactly one chunk of the negotiated format`() {
        val buffer = buffer()
        assertEquals(chunkBytes, buffer.chunkBytes)
        assertEquals(10, buffer.chunkMs)
    }

    @Test
    fun `plays nothing until the prebuffer depth is reached`() {
        val buffer = buffer()
        val out = ByteArray(buffer.chunkBytes)

        // 30 ms is short of the 40 ms prebuffer: silence, and nothing consumed.
        buffer.pushRun(from = 0, count = 3)
        assertEquals(PcAudioPull.PREBUFFER, buffer.pull(out))
        assertEquals(PcAudioPull.PREBUFFER, buffer.pull(out))
        assertEquals(30, buffer.bufferedMs)
        assertFalse(buffer.isPlaying)

        // The fourth chunk reaches 40 ms and playback starts, from the beginning of the stream.
        buffer.pushRun(from = 3, count = 1)
        assertEquals(PcAudioPull.AUDIO, buffer.pull(out))
        assertTrue(buffer.isPlaying)
        assertEquals(0, markerOf(out))
        assertEquals(0, buffer.underruns)
    }

    // --- steady state ----------------------------------------------------------------------------

    @Test
    fun `a steady stream at the target depth plays through untouched`() {
        val buffer = buffer()
        val out = ByteArray(buffer.chunkBytes)

        // Filled to the 60 ms target, then one chunk in per chunk out for 20 s of playback.
        buffer.pushRun(from = 0, count = 6)
        var next = 6
        for (i in 0 until 2000) {
            buffer.pushRun(from = next++, count = 1)
            assertEquals("pull $i", PcAudioPull.AUDIO, buffer.pull(out))
            assertEquals("chunk $i out of order", i % 251, markerOf(out))
        }

        assertEquals(2000, buffer.chunksPlayed)
        assertEquals(0, buffer.underruns)
        assertEquals(0, buffer.driftDrops)
        assertEquals(0, buffer.driftInserts)
        assertEquals(0, buffer.hardResyncs)
        assertEquals(0, buffer.discontinuities)
        // One in, one out holds the fill depth exactly, and 60 ms is the target — dead centre of
        // the band, so no correction ever fires.
        assertEquals(60, buffer.bufferedMs)
    }

    // --- underrun and a late burst -----------------------------------------------------------------

    @Test
    fun `an underrun outputs silence and playback restarts once the burst lands`() {
        val buffer = buffer()
        val out = ByteArray(buffer.chunkBytes)

        buffer.pushRun(from = 0, count = 6)
        repeat(6) { assertEquals(PcAudioPull.AUDIO, buffer.pull(out)) }

        // The link stalls: the sink keeps asking, and keeps getting silence rather than a stall.
        assertEquals(PcAudioPull.UNDERRUN, buffer.pull(out))
        assertTrue(out.all { it.toInt() == 0 })
        repeat(20) { assertEquals(PcAudioPull.PREBUFFER, buffer.pull(out)) }
        assertEquals(1, buffer.underruns)

        // …then everything arrives at once. Under the 250 ms hard-resync ceiling, so it is kept
        // whole, and playback resumes from the first chunk of the burst.
        buffer.pushRun(from = 6, count = 12)
        assertEquals(0, buffer.hardResyncs)
        assertEquals(PcAudioPull.AUDIO, buffer.pull(out))
        assertEquals(6, markerOf(out))
        assertEquals(PcAudioPull.AUDIO, buffer.pull(out))
        assertEquals(7, markerOf(out))
    }

    @Test
    fun `a burst deeper than the hard-resync ceiling collapses to the newest chunk`() {
        val buffer = buffer()
        val out = ByteArray(buffer.chunkBytes)

        // 300 ms in one go: the 26th chunk crosses 250 ms and everything older is thrown away.
        buffer.pushRun(from = 0, count = 30)
        assertEquals(1, buffer.hardResyncs)
        // The five chunks pushed after the resync are all that is left.
        assertEquals(50, buffer.bufferedMs)
        assertEquals(PcAudioPull.AUDIO, buffer.pull(out))
        assertEquals(25, markerOf(out))
    }

    // --- discontinuity ------------------------------------------------------------------------------

    @Test
    fun `a pts gap of two chunks drains the old run and rebuilds the buffer`() {
        val buffer = buffer()
        val out = ByteArray(buffer.chunkBytes)

        buffer.pushRun(from = 0, count = 6)
        repeat(3) { assertEquals(PcAudioPull.AUDIO, buffer.pull(out)) }

        // Half a second of nothing — a mute, a capture restart, a device switch. §3.3 says this
        // is a discontinuity, not something to be interpreted as drift.
        buffer.push(50 * chunkUs, chunk(200))
        assertEquals(1, buffer.discontinuities)
        assertEquals(0, buffer.hardResyncs)

        // What was already queued still plays out…
        assertEquals(PcAudioPull.AUDIO, buffer.pull(out)); assertEquals(3, markerOf(out))
        assertEquals(PcAudioPull.AUDIO, buffer.pull(out)); assertEquals(4, markerOf(out))
        assertEquals(PcAudioPull.AUDIO, buffer.pull(out)); assertEquals(5, markerOf(out))

        // …and the new timeline starts a fresh prebuffer instead of being spliced on.
        assertEquals(PcAudioPull.PREBUFFER, buffer.pull(out))
        assertFalse(buffer.isPlaying)
        assertEquals(10, buffer.bufferedMs)

        buffer.push(51 * chunkUs, chunk(201))
        buffer.push(52 * chunkUs, chunk(202))
        buffer.push(53 * chunkUs, chunk(203))
        assertEquals(PcAudioPull.AUDIO, buffer.pull(out))
        assertEquals(200, markerOf(out))
    }

    @Test
    fun `a short run stranded before a newer one does not hold up playback`() {
        val buffer = buffer()
        val out = ByteArray(buffer.chunkBytes)

        // Two runs under the 40 ms prebuffer, each cut off by the next one, then a full one.
        buffer.pushRun(from = 0, count = 3)
        buffer.pushRun(from = 50, count = 2)
        buffer.pushRun(from = 100, count = 4)

        for (i in 100 until 104) {
            assertEquals(PcAudioPull.AUDIO, buffer.pull(out))
            assertEquals(i, markerOf(out))
        }
        assertEquals(0, buffer.bufferedMs)
    }

    @Test
    fun `the newest run is kept while it is still filling`() {
        val buffer = buffer()
        val out = ByteArray(buffer.chunkBytes)

        buffer.pushRun(from = 0, count = 3)
        buffer.pushRun(from = 50, count = 2)
        assertEquals(PcAudioPull.PREBUFFER, buffer.pull(out))
        assertEquals(20, buffer.bufferedMs)

        buffer.pushRun(from = 52, count = 2)
        assertEquals(PcAudioPull.AUDIO, buffer.pull(out))
        assertEquals(50, markerOf(out))
    }

    @Test
    fun `a head run deep enough to play is not dropped for a newer one`() {
        val buffer = buffer()
        val out = ByteArray(buffer.chunkBytes)

        buffer.pushRun(from = 0, count = 4)
        buffer.pushRun(from = 50, count = 1)
        assertEquals(PcAudioPull.AUDIO, buffer.pull(out))
        assertEquals(0, markerOf(out))
    }

    @Test
    fun `pts running backwards is a discontinuity too`() {
        val buffer = buffer()
        buffer.pushRun(from = 100, count = 4)
        buffer.push(0L, chunk(9))
        assertEquals(1, buffer.discontinuities)
    }

    @Test
    fun `a one-chunk pts wobble is not a discontinuity`() {
        val buffer = buffer()
        buffer.push(0L, chunk(0))
        // 19 999 µs where 10 000 was due: under two chunk durations, so it is drift, not a gap.
        buffer.push(19_999L, chunk(1))
        assertEquals(0, buffer.discontinuities)
    }

    // --- drift ----------------------------------------------------------------------------------

    @Test
    fun `a PC clock running fast drops back to the target`() {
        val buffer = buffer()
        val out = ByteArray(buffer.chunkBytes)

        // Started at the target; then the PC gets 30 ms ahead, and one chunk in per chunk out parks
        // the depth at 90 ms, outside the ±20 ms band.
        buffer.pushRun(from = 0, count = 6)
        var next = 6
        repeat(100) {
            buffer.pushRun(from = next++, count = 1)
            buffer.pull(out)
        }
        buffer.pushRun(from = next, count = 3)
        next += 3
        repeat(100) {
            buffer.pushRun(from = next++, count = 1)
            buffer.pull(out)
        }
        // Nothing yet: the band has to be missed for a full 4 s before anything is corrected.
        assertEquals(0, buffer.driftDrops)

        repeat(900) {
            buffer.pushRun(from = next++, count = 1)
            buffer.pull(out)
        }
        assertTrue("expected a correction, got none", buffer.driftDrops >= 1)
        assertEquals("never insert while running deep", 0, buffer.driftInserts)
        assertEquals(0, buffer.underruns)
        assertTrue(
            "depth should have come back toward 60 ms, was ${buffer.bufferedMs}",
            buffer.bufferedMs in 60..80
        )
    }

    @Test
    fun `a PC clock running slow inserts a chunk rather than starving`() {
        val buffer = buffer()
        val out = ByteArray(buffer.chunkBytes)

        // Filled just enough to start (the fourth chunk arrives with the first pull), so the
        // steady depth is 30 ms — 30 ms below target, outside the band.
        buffer.pushRun(from = 0, count = 3)
        var next = 3
        repeat(100) {
            buffer.pushRun(from = next++, count = 1)
            buffer.pull(out)
        }
        assertEquals(0, buffer.driftInserts)

        var inserts = 0
        repeat(900) {
            buffer.pushRun(from = next++, count = 1)
            if (buffer.pull(out) == PcAudioPull.DRIFT_INSERT) {
                inserts++
            }
        }
        assertTrue("expected an inserted chunk, got none", inserts >= 1)
        assertEquals(inserts.toLong(), buffer.driftInserts)
        assertEquals("never drop while running shallow", 0, buffer.driftDrops)
        assertEquals("inserting is what stops it starving", 0, buffer.underruns)
        assertTrue(
            "depth should have come up toward 60 ms, was ${buffer.bufferedMs}",
            buffer.bufferedMs in 40..60
        )
    }

    // --- corrections nobody hears ------------------------------------------------------------------

    /** [count] chunks of a tone: a cut in it is a big step from one sample to the next. */
    private fun PcAudioJitterBuffer.pushTone(from: Int, count: Int) {
        for (i in from until from + count) {
            val data = ByteArray(chunkBytes)
            for (frame in 0 until 480) {
                val value = tone(i * 480 + frame)
                for (channel in 0..1) {
                    data[frame * 4 + channel * 2] = value.toByte()
                    data[frame * 4 + channel * 2 + 1] = (value shr 8).toByte()
                }
            }
            push(i * chunkUs, data)
        }
    }

    /** 230 Hz does not fit a chunk evenly, so a chunk taken out leaves the wave out of step. */
    private fun tone(frame: Int): Int =
        (10_000 * kotlin.math.sin(2 * Math.PI * 230 * frame / 48_000)).toInt()

    /** The biggest step between two neighbouring samples of the left channel. */
    private class Steps {
        var last: Int? = null
        var biggest = 0
        fun add(data: ByteArray) {
            for (at in data.indices step 4) {
                val value = (data[at].toInt() and 0xFF) or (data[at + 1].toInt() shl 8)
                last?.let { biggest = maxOf(biggest, kotlin.math.abs(value - it)) }
                last = value
            }
        }
    }

    /** Between two samples the tone itself moves by 301 at most; a hard cut moved by thousands. */
    private val smoothStep = 400

    @Test
    fun `sound that piled up goes at once and without a click`() {
        val buffer = buffer()
        val out = ByteArray(buffer.chunkBytes)
        val steps = Steps()
        // What a phone does: its output needs a moment to start, and 160 ms pile up meanwhile.
        buffer.pushTone(from = 0, count = 16)
        var next = 16
        repeat(450) {
            buffer.pushTone(from = next++, count = 1)
            assertEquals(PcAudioPull.AUDIO, buffer.pull(out))
            steps.add(out)
        }
        assertEquals(60, buffer.bufferedMs)
        assertEquals(10, buffer.driftDrops)
        assertTrue("a step of ${steps.biggest}", steps.biggest <= smoothStep)
        repeat(3_000) {
            buffer.pushTone(from = next++, count = 1)
            buffer.pull(out)
            steps.add(out)
        }
        assertEquals("nothing left to correct", 10, buffer.driftDrops)
        assertTrue("a step of ${steps.biggest}", steps.biggest <= smoothStep)
    }

    @Test
    fun `depth that the link lives on is left alone`() {
        val buffer = buffer()
        val out = ByteArray(buffer.chunkBytes)
        // 120 ms in, but the link delivers 80 ms at a time: the depth falls to 50 ms in between.
        buffer.pushRun(from = 0, count = 12)
        var next = 12
        repeat(2_000) { i ->
            buffer.pull(out)
            if (i % 8 == 7) {
                buffer.pushRun(from = next, count = 8)
                next += 8
            }
        }
        // The average is a little high, so one chunk at a time goes, never the dips themselves.
        assertTrue("dropped ${buffer.driftDrops}", buffer.driftDrops <= 2)
        assertEquals(0, buffer.underruns)
    }

    @Test
    fun `a dropped chunk is a blend and not a cut`() {
        val buffer = buffer()
        val out = ByteArray(buffer.chunkBytes)
        val steps = Steps()
        buffer.pushTone(from = 0, count = 6)
        var next = 6
        repeat(1_000) { i ->
            if (i == 100) {
                buffer.pushTone(from = next, count = 3)
                next += 3
            }
            buffer.pushTone(from = next++, count = 1)
            assertEquals(PcAudioPull.AUDIO, buffer.pull(out))
            steps.add(out)
        }
        assertTrue(buffer.driftDrops >= 1)
        assertTrue("a step of ${steps.biggest}", steps.biggest <= smoothStep)
    }

    @Test
    fun `a correction does not run into the next run`() {
        val out = ByteArray(chunkBytes)
        // A buffer that is due for a correction, with the PC pausing at any moment around it and the
        // next sound there exactly when the old one is played out.
        for (extra in listOf(-3, 3)) for (stopAt in 100..500) {
            val buffer = buffer()
            buffer.pushRun(from = 0, count = if (extra > 0) 6 else 3)
            var next = if (extra > 0) 6 else 3
            for (i in 0 until stopAt) {
                if (i == 60 && extra > 0) {
                    buffer.pushRun(from = next, count = extra)
                    next += extra
                }
                buffer.pushRun(from = next++, count = 1)
                buffer.pull(out)
            }
            while (buffer.bufferedMs > 0) buffer.pull(out)
            buffer.pushRun(from = 10_000, count = 8)
            while (buffer.pull(out) != PcAudioPull.AUDIO) Unit
            assertTrue("stopped at $stopAt, $extra", out.contentEquals(chunk(10_000 % 251)))
        }
    }

    @Test
    fun `an inserted chunk is a blend and not a hole`() {
        val buffer = buffer()
        val out = ByteArray(buffer.chunkBytes)
        val steps = Steps()
        buffer.pushTone(from = 0, count = 3)
        var next = 3
        repeat(1_000) {
            buffer.pushTone(from = next++, count = 1)
            buffer.pull(out)
            steps.add(out)
        }
        assertTrue(buffer.driftInserts >= 1)
        assertEquals(0, buffer.underruns)
        assertTrue("a step of ${steps.biggest}", steps.biggest <= smoothStep)
    }

    // --- content validation (§3.3) ---------------------------------------------------------------

    @Test
    fun `chunks that are not whole sample-frames are discarded`() {
        val buffer = buffer()
        assertFalse(buffer.push(0L, ByteArray(1919)))
        assertFalse(buffer.push(0L, ByteArray(0)))
        assertEquals(2, buffer.malformedChunks)
        assertEquals(0, buffer.bufferedMs)
    }

    @Test
    fun `chunks longer than 100 ms are discarded`() {
        val buffer = buffer()
        // 101 ms at 48 kHz stereo.
        assertFalse(buffer.push(0L, ByteArray(101 * 48 * 4)))
        assertEquals(1, buffer.malformedChunks)
        // Exactly 100 ms is legal, and the buffer re-chunks it into 10 ms pulls.
        assertTrue(buffer.push(0L, ByteArray(100 * 48 * 4)))
        assertEquals(100, buffer.bufferedMs)
    }

    @Test
    fun `oversized chunks are re-chunked into playback-sized pulls`() {
        val buffer = buffer()
        val out = ByteArray(buffer.chunkBytes)
        // A server sending 40 ms frames is legal; playback granularity stays 10 ms.
        buffer.push(0L, ByteArray(40 * 48 * 4) { 7 })
        assertEquals(40, buffer.bufferedMs)
        repeat(4) {
            assertEquals(PcAudioPull.AUDIO, buffer.pull(out))
            assertEquals(7, markerOf(out))
        }
        assertEquals(0, buffer.bufferedMs)
    }

    // --- the pts the sink is actually playing -----------------------------------------------------

    @Test
    fun `the played pts tracks the stream for the A-V skew readout`() {
        val buffer = buffer()
        val out = ByteArray(buffer.chunkBytes)
        buffer.pushRun(from = 0, count = 6)

        buffer.pull(out)
        assertEquals(0L, buffer.lastPlayedPtsUs)
        buffer.pull(out)
        assertEquals(chunkUs, buffer.lastPlayedPtsUs)
        buffer.pull(out)
        assertEquals(2 * chunkUs, buffer.lastPlayedPtsUs)
    }

    @Test
    fun `reset drops everything and prebuffers again`() {
        val buffer = buffer()
        val out = ByteArray(buffer.chunkBytes)
        buffer.pushRun(from = 0, count = 6)
        assertEquals(PcAudioPull.AUDIO, buffer.pull(out))

        buffer.reset()
        assertEquals(0, buffer.bufferedMs)
        assertFalse(buffer.isPlaying)
        assertEquals(PcAudioPull.PREBUFFER, buffer.pull(out))

        // A fresh timeline after the reset is not counted as a discontinuity of the old one.
        val before = buffer.discontinuities
        buffer.pushRun(from = 900, count = 4)
        assertEquals(before, buffer.discontinuities)
        assertEquals(PcAudioPull.AUDIO, buffer.pull(out))
    }

    // --- a link that stalls ------------------------------------------------------------------------

    /**
     * Plays [seconds] over a link that stops for a while and then delivers what it held back.
     * [stallMs] gives the length of the stall that starts at a given second-half, 0 for none.
     */
    private fun PcAudioJitterBuffer.playOver(
        seconds: Int, state: LinkState = LinkState(), stallMs: (half: Int) -> Int
    ): LinkState {
        val out = ByteArray(chunkBytes)
        repeat(seconds * 100) {
            if (state.tick % 50 == 0) state.heldUntil = state.tick + stallMs(state.tick / 50) / 10
            state.tick++
            state.due++
            if (state.tick > state.heldUntil) {
                pushRun(from = state.sent, count = state.due - state.sent)
                state.sent = state.due
            }
            pull(out)
        }
        return state
    }

    private class LinkState(var tick: Int = 0, var due: Int = 0, var sent: Int = 0, var heldUntil: Int = 0)

    private fun stalls(from: Int, to: Int, seed: Long = 7): (Int) -> Int {
        val random = java.util.Random(seed)
        return { from + random.nextInt(to - from + 1) }
    }

    /** Dropouts in two minutes, with the buffer as it was and as it is, for ten different links. */
    private fun dropouts(from: Int, to: Int): Pair<Long, Long> {
        var before = 0L
        var now = 0L
        for (seed in 1L..10L) {
            val fixed = PcAudioJitterBuffer(format, maxTargetMs = PcAudioJitterBuffer.DEFAULT_TARGET_MS)
            fixed.playOver(120, stallMs = stalls(from, to, seed))
            before += fixed.underruns
            val buffer = buffer()
            buffer.playOver(120, stallMs = stalls(from, to, seed))
            assertTrue("target ${buffer.currentTargetMs}", buffer.currentTargetMs in 80..120)
            now += buffer.underruns
        }
        println("stalls of $from-$to ms: $before dropouts before, $now now")
        return before to now
    }

    @Test
    fun `a stalling link gets a deeper buffer and stops breaking up`() {
        val (before, now) = dropouts(65, 100)
        assertTrue("$now against $before", now * 3 < before)
    }

    @Test
    fun `stalls longer than the limit break up less often`() {
        val (before, now) = dropouts(65, 150)
        assertTrue("$now against $before", now * 2 < before)
    }

    @Test
    fun `a good link keeps the usual depth`() {
        val buffer = buffer()
        buffer.playOver(300, stallMs = stalls(0, 30))
        assertEquals(60, buffer.currentTargetMs)
        assertEquals(0, buffer.underruns)
    }

    @Test
    fun `a single stall now and then changes nothing`() {
        val buffer = buffer()
        buffer.playOver(300) { half -> if (half % 40 == 39) 150 else 0 }
        assertEquals(60, buffer.currentTargetMs)
    }

    @Test
    fun `the depth comes back when the link is good again`() {
        val buffer = buffer()
        val link = buffer.playOver(20, stallMs = stalls(65, 150))
        assertTrue(buffer.currentTargetMs > 60)
        val before = buffer.underruns
        buffer.playOver(300, link) { 0 }
        assertEquals(60, buffer.currentTargetMs)
        assertEquals(before, buffer.underruns)
        assertTrue("depth ${buffer.bufferedMs}", buffer.bufferedMs <= 80)
    }

    @Test
    fun `sound the PC pauses is not a stall`() {
        val buffer = buffer()
        val out = ByteArray(buffer.chunkBytes)
        for (n in 0 until 10) {
            buffer.pushRun(from = n * 1_000, count = 6)
            repeat(50) { buffer.pull(out) }
        }
        assertEquals(60, buffer.currentTargetMs)
    }

    /** A PC that sends nothing while it is silent: [onMs] of sound, then a pause, [times] over. */
    private fun PcAudioJitterBuffer.playWithPauses(onMs: Int, offMs: Int, times: Int, fromChunk: Int): Int {
        val out = ByteArray(chunkBytes)
        var at = fromChunk
        var played = 0
        repeat(times) {
            repeat((onMs + offMs) / 10) { i ->
                if (i * 10 < onMs) pushRun(from = at + i, count = 1)
                if (pull(out) == PcAudioPull.AUDIO) played++
            }
            at += (onMs + offMs) / 10
        }
        return played
    }

    @Test
    fun `the depth comes back also when the PC pauses the sound`() {
        val buffer = buffer()
        buffer.playOver(20, stallMs = stalls(65, 150))
        assertTrue(buffer.currentTargetMs > 60)
        buffer.playWithPauses(onMs = 5_000, offMs = 2_000, times = 60, fromChunk = 100_000)
        assertEquals(60, buffer.currentTargetMs)
    }

    @Test
    fun `short sounds are played after a bad link`() {
        val buffer = buffer()
        buffer.playOver(60, stallMs = stalls(100, 150))
        assertEquals(120, buffer.currentTargetMs)
        repeat(50) { buffer.pull(ByteArray(chunkBytes)) }
        assertEquals(20 * 8, buffer.playWithPauses(onMs = 80, offMs = 1_920, times = 20, fromChunk = 100_000))
    }

    @Test
    fun `a link that keeps stalling for hours neither loses the depth nor lets it grow`() {
        val buffer = buffer()
        val link = buffer.playOver(300, stallMs = stalls(65, 100))
        val settled = buffer.underruns
        var depth = 0L
        repeat(120) {
            buffer.playOver(60, link, stalls(65, 100))
            depth += buffer.bufferedMs
        }
        println("two hours of 65-100 ms: ${buffer.underruns - settled} dropouts, depth ${depth / 120}")
        assertTrue("${buffer.underruns - settled}", buffer.underruns - settled < 120)
        assertTrue("$depth", depth / 120 < 160)
    }
}
