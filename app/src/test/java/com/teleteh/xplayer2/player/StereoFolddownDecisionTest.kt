package com.teleteh.xplayer2.player

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Who gets the surround channels, and who has to be protected from them.
 *
 * The fold-down exists because a stereo sink handed six channels sounds wrong on several OEM
 * builds — dialogue attenuated or dropped outright. Standing it down is therefore not a free
 * action, and these pin the exact circumstances under which it is allowed to.
 */
class StereoFolddownDecisionTest {

    private fun pcm(channels: Int, rate: Int = 48_000) =
        AudioProcessor.AudioFormat(rate, channels, C.ENCODING_PCM_16BIT)

    private fun configure(channels: Int, multichannelSink: Boolean = false): AudioProcessor.AudioFormat =
        StereoFolddownAudioProcessor({ multichannelSink }).configure(pcm(channels))

    @Test
    fun `a stereo sink gets a fold-down`() {
        // The default, and the case the processor was written for.
        assertEquals(2, configure(channels = 6).channelCount)
        assertEquals(2, configure(channels = 8).channelCount)
    }

    @Test
    fun `a real surround sink is left alone`() {
        assertEquals(AudioProcessor.AudioFormat.NOT_SET, configure(channels = 6, multichannelSink = true))
    }

    @Test
    fun `the sample rate stays`() {
        assertEquals(44_100, StereoFolddownAudioProcessor({ false }).configure(pcm(6, 44_100)).sampleRate)
    }

    @Test
    fun `layouts this processor does not fold are never claimed`() {
        // The mixing matrix only knows 5_1 and 7_1 by position.
        for (channels in intArrayOf(1, 2, 3, 4, 5, 7)) {
            assertEquals(
                "$channels channels should be left to the platform",
                AudioProcessor.AudioFormat.NOT_SET,
                configure(channels = channels)
            )
        }
    }

    @Test
    fun `the decision is taken again for every configure`() {
        // Routes change under a running clip, and a processor that cached its first answer would
        // keep folding for the rest of the film.
        var receiver = false
        val processor = StereoFolddownAudioProcessor({ receiver })
        assertEquals(2, processor.configure(pcm(6)).channelCount)
        receiver = true
        assertEquals(AudioProcessor.AudioFormat.NOT_SET, processor.configure(pcm(6)))
        receiver = false
        assertEquals(2, processor.configure(pcm(6)).channelCount)
    }

    @Test
    fun `the film's surround is remembered while the sink is set up anew`() {
        val p = StereoFolddownAudioProcessor({ false })
        p.configure(pcm(8))
        p.reset()
        assertEquals(8, p.filmSurroundChannels)
        p.configure(pcm(2))
        assertEquals(0, p.filmSurroundChannels)
    }

    @Test
    fun `non-PCM input is not this processor's business`() {
        val format = StereoFolddownAudioProcessor({ false })
            .configure(AudioProcessor.AudioFormat(48_000, 6, C.ENCODING_PCM_FLOAT))
        assertEquals(AudioProcessor.AudioFormat.NOT_SET, format)
    }
}
