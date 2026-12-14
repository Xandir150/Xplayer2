package com.teleteh.xplayer2.player

import android.view.SurfaceView
import android.view.View
import androidx.media3.common.util.UnstableApi
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@UnstableApi
@RunWith(AndroidJUnit4::class)
class DirectPictureTest {
    @Test fun directSurfaceChangesSizeWithoutShrinkingThePlayer() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val player = VideoPlayerView(instrumentation.targetContext, null)
            val surface = requireNotNull(player.videoSurfaceView)
            assertTrue(surface is SurfaceView)
            for ((mode, width) in listOf(2 to 1440, 5 to 1080, 0 to 1920)) {
                player.pictureMode = mode
                player.measure(
                    View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                )
                assertEquals(width, surface.measuredWidth)
                assertEquals(1080, surface.measuredHeight)
                assertEquals(1920, player.measuredWidth)
            }
        }
    }
}
