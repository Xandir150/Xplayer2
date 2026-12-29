package com.teleteh.xplayer2.player

import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.teleteh.xplayer2.data.RecentStore
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Kinds of stream the app is not built with: media3 throws when it is handed one. */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class UnsupportedStreamTest {
    @get:Rule val noGlasses = GlassesBench(null)

    @Test fun anRtspLinkSaysTheFormatIsNotPlayed() = assertFormatFailure("rtsp://127.0.0.1:9/live")

    @Test fun aSmoothStreamingLinkSaysTheFormatIsNotPlayed() =
        assertFormatFailure("http://127.0.0.1:9/film.ism/Manifest")

    private fun assertFormatFailure(link: String) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val intent = Intent(context, PlayerActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            data = Uri.parse(link)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            ActivityScenario.launch<PlayerActivity>(intent).use { scenario ->
                var cause: PlaybackFailure? = null
                val deadline = SystemClock.uptimeMillis() + 10_000
                while (cause == null && SystemClock.uptimeMillis() < deadline) {
                    scenario.onActivity { cause = it.playbackFailure?.cause }
                    if (cause == null) SystemClock.sleep(50)
                }
                assertEquals(PlaybackFailure.FORMAT, cause)
            }
        } finally {
            RecentStore(context).delete(link)
        }
    }
}
