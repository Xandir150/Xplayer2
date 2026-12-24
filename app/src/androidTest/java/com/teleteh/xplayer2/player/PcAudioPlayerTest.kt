package com.teleteh.xplayer2.player

import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.teleteh.xplayer2.data.network.PcAudioFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The PC's sound through a real [android.media.AudioTrack]: what a unit test cannot tell is how much
 * piles up while the output starts or stops for a moment.
 */
@RunWith(AndroidJUnit4::class)
class PcAudioPlayerTest {

    @Test
    fun whatPilesUpIsGoneSoon() {
        val format = PcAudioFormat("pcm_s16le", 48_000, 2)
        val failure = StringBuilder()
        val player = PcAudioPlayer(format) { failure.append(it) }
        try {
            assertTrue(player.start())
            val chunk = ByteArray(format.bytesForMs(10))
            val start = SystemClock.elapsedRealtime()
            var sent = 0
            var deepSince = -1
            var longestDeepMs = 0
            // Fifteen seconds, one chunk every 10 ms, as a PC sends them.
            while (sent < 1_500) {
                while (sent * 10 <= SystemClock.elapsedRealtime() - start) {
                    player.submit(sent * 10_000L, chunk)
                    sent++
                }
                if (player.buffer.bufferedMs <= 100) deepSince = -1
                else if (deepSince < 0) deepSince = sent
                if (deepSince >= 0) longestDeepMs = maxOf(longestDeepMs, (sent - deepSince) * 10)
                SystemClock.sleep(2)
            }
            assertEquals("", failure.toString())
            Log.i("XPlayer2", "too deep for $longestDeepMs ms, dropped ${player.buffer.driftDrops}")
            assertTrue("too deep for $longestDeepMs ms", longestDeepMs < 7_000)
        } finally {
            player.release()
        }
    }
}
