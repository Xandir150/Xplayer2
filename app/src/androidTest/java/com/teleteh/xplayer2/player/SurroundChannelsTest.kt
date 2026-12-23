package com.teleteh.xplayer2.player

import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Every speaker of a surround film is heard in stereo, on its own side and as loud as it should be,
 * with the decoders this device really uses. The sound files carry a tone of its own for each
 * speaker: FL 400, FR 600, FC 800, LFE 80, SL 1000, SR 1200 Hz; in 7.1 the back pair is 1000 and
 * 1200, the side pair 1400 and 1600. Played at volume zero.
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class SurroundChannelsTest {

    @Test fun ac3() = check("51-ac3.mkv")
    @Test fun eac3() = check("51-eac3.mkv")
    @Test fun dts() = check("51-dts.mkv")
    @Test fun aac() = check("51-aac.mkv")
    @Test fun aac71() = check("71-aac.mkv", listOf(1000, 1400), listOf(1200, 1600))

    private fun check(file: String, left: List<Int> = listOf(1000), right: List<Int> = listOf(1200)) {
        val sound = decode(file)
        assertEquals("decoded to fewer channels, the fold-down had nothing to do", if (file[0] == '7') 8 else 6, sound.channelsIn)
        fun l(hz: Int) = sound.tone(0, hz)
        fun r(hz: Int) = sound.tone(1, hz)
        val front = l(400)
        val heard = (listOf(400, 600, 800) + left + right).joinToString { "$it: %.3f / %.3f".format(l(it), r(it)) }
        android.util.Log.w("SurroundChannels", "$file $heard")
        assertTrue("no sound: $heard", front > 0.005)
        assertEquals("front right: $heard", 1.0, r(600) / front, 0.06)
        // Speech, the same in both ears.
        assertEquals("centre left: $heard", 0.707, l(800) / front, 0.06)
        assertEquals("centre right: $heard", 0.707, r(800) / front, 0.06)
        left.forEach { assertEquals("surround $it: $heard", 0.707, l(it) / front, 0.08) }
        right.forEach { assertEquals("surround $it: $heard", 0.707, r(it) / front, 0.08) }
        // And nothing on the wrong side.
        (listOf(400) + left).forEach { assertTrue("$it on the right: $heard", r(it) / front < 0.03) }
        (listOf(600) + right).forEach { assertTrue("$it on the left: $heard", l(it) / front < 0.03) }
    }

    private class Sound(val rate: Int, val channelsIn: Int, val samples: ShortArray) {
        /** Amplitude of one tone in one ear, over the second in the middle. */
        fun tone(ear: Int, hz: Int): Double {
            var a = 0.0
            var b = 0.0
            for (i in 0 until rate) {
                val v = samples[(rate + i) * 2 + ear] / 32768.0
                a += v * cos(2 * PI * hz * i / rate)
                b += v * sin(2 * PI * hz * i / rate)
            }
            return 2 * sqrt(a * a + b * b) / rate
        }
    }

    private fun decode(name: String): Sound {
        val test = InstrumentationRegistry.getInstrumentation()
        val app = test.targetContext
        val file = File(app.cacheDir, name)
        test.context.assets.open("tones/$name").use { from -> file.outputStream().use { from.copyTo(it) } }
        val out = ArrayList<ShortArray>()
        var rate = 0
        val channelsIn = java.util.concurrent.atomic.AtomicInteger()
        val fold = StereoFolddownAudioProcessor({ false })
        val before = object : androidx.media3.common.audio.BaseAudioProcessor() {
            override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
                channelsIn.set(inputAudioFormat.channelCount)
                return AudioProcessor.AudioFormat.NOT_SET
            }
            override fun queueInput(inputBuffer: ByteBuffer) = Unit
        }
        val tee = TeeAudioProcessor(object : TeeAudioProcessor.AudioBufferSink {
            override fun flush(sampleRateHz: Int, channelCount: Int, encoding: Int) {
                rate = sampleRateHz
            }
            override fun handleBuffer(buffer: ByteBuffer) {
                val s = buffer.duplicate().order(ByteOrder.nativeOrder()).asShortBuffer()
                out += ShortArray(s.remaining()).also { s.get(it) }
            }
        })
        val factory = object : DefaultRenderersFactory(app) {
            override fun buildAudioSink(
                context: Context, enableFloatOutput: Boolean, enableAudioOutputPlaybackParams: Boolean,
            ): AudioSink = DefaultAudioSink.Builder(context).setAudioProcessorChain(
                DefaultAudioSink.DefaultAudioProcessorChain(before, fold, tee)
            ).build()
        }.setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON).setEnableDecoderFallback(true)
        val done = CountDownLatch(1)
        val error = AtomicReference<PlaybackException>()
        val player = AtomicReference<ExoPlayer>()
        test.runOnMainSync {
            player.set(ExoPlayer.Builder(app, factory).build().apply {
                volume = 0f
                addListener(object : Player.Listener {
                    override fun onPlaybackStateChanged(state: Int) {
                        if (state == Player.STATE_ENDED) done.countDown()
                    }
                    override fun onPlayerError(e: PlaybackException) {
                        error.set(e)
                        done.countDown()
                    }
                })
                setMediaItem(MediaItem.fromUri(android.net.Uri.fromFile(file)))
                prepare()
                play()
            })
        }
        val ended = done.await(20, TimeUnit.SECONDS)
        test.runOnMainSync { player.get().release() }
        file.delete()
        assertNull("$name: ${error.get()?.cause}", error.get())
        assertTrue("$name did not end", ended)
        val all = ShortArray(out.sumOf { it.size })
        var at = 0
        out.forEach { it.copyInto(all, at); at += it.size }
        return Sound(rate, channelsIn.get(), all)
    }
}
