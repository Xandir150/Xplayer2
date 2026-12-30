package com.teleteh.xplayer2.player

import android.graphics.Color
import androidx.media3.common.util.UnstableApi
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.teleteh.xplayer2.data.depth.DepthFrameWorker
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Exercise the real selection reset, metadata, SurfaceTexture and GL readback without a model. */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class DepthPlaybackTest {
    @get:Rule val bench = GlassesBench(GlassesBench.STEREO)

    @Test fun pausedSeeksAndWearResumeOnlyUseNewlyReleasedPictures() = runBlocking {
        bench.openFilm("Depth playback", "depth-seek-colors.mp4")
        bench.await("video on the glasses") {
            bench.onMain { bench.player()?.isPlaying() == true } && bench.filmOnPanel() != null
        }
        val player = bench.onMain { requireNotNull(bench.player()).also { it.togglePlayPause() } }
        val view = requireNotNull(bench.filmOnPanel()).first
        // Publish only the first readback after each worker reset. A later correct picture
        // must never hide a stale first one. Carry its RGB in the first three depth samples.
        var first = true
        val worker = DepthFrameWorker(
            initialize = { true }, release = {}, log = { _, _ -> },
            restart = { first = true },
            infer = infer@{ pixels, width, height ->
                if (!first) return@infer null
                first = false
                val pixel = pixels[(height / 2) * width + width / 2]
                FloatArray(16) { 0.75f }.apply {
                    this[0] = Color.red(pixel) / 255f
                    this[1] = Color.green(pixel) / 255f
                    this[2] = Color.blue(pixel) / 255f
                }
            },
        )
        try {
            assertTrue(worker.start())
            val gate = bench.onMain {
                player.depthTimeline.bind(worker, view::requestRender).also { view.setDepthRenderer(it) }
            }
            // The stamp of the picture on the screen is the renderer's own.
            fun field(owner: Any, name: String) =
                owner.javaClass.getDeclaredField(name).apply { isAccessible = true }
            val renderer = requireNotNull(field(view, "renderer").get(view))
            fun canDraw(): Boolean {
                val query = FutureTask<Boolean> { gate.canDraw(field(renderer, "latchedStamp").getLong(renderer)) }
                view.queueEvent(query)
                return query.get(5, TimeUnit.SECONDS)
            }
            fun checkAndUpload(channel: Int) {
                // Not at once: no map goes on the screen just after a seek.
                var taken: DepthFrameWorker.Result? = null
                bench.await("the map is handed over") {
                    taken = bench.onMain { gate.takeForUpload() }
                    taken != null
                }
                val map = requireNotNull(taken)
                assertSame(worker.generation, map.generation)
                val rgb = map.depth.take(3)
                assertTrue("expected dominant ${"RGB"[channel]}, got $rgb",
                    rgb.indices.all { it == channel || rgb[channel] > rgb[it] + 0.25f })
                // The previous texture is still allocated. No new map has reached GL yet.
                assertFalse(canDraw())
                val bytes = ByteArray(map.depth.size) { (map.depth[it] * 255f).toInt().toByte() }
                bench.onMain { view.setDepthMap(bytes, 4, map) }
                bench.await("the new depth texture on GL") { canDraw() }
                assertSame(worker.generation, map.generation)
            }
            bench.await("the paused picture") { worker.latest != null }
            checkAndUpload(0)
            for ((position, channel) in listOf(12_000L to 2, 7_000L to 1, 0L to 0)) {
                val previous = worker.generation
                bench.onMain { player.seekTo(position) }
                bench.await("depth after seeking to $position ms") {
                    val map = worker.latest
                    map != null && map.generation !== previous && map.generation === worker.generation
                }
                checkAndUpload(channel)
                assertFalse(bench.onMain { player.isPlaying() })
                assertEquals(position, bench.onMain { player.getCurrentPosition() })
            }

            // Exercise the new wearable Screen-off/on callback without pretending this is real HID.
            // Resume rewinds five seconds, crossing blue -> green, through the real player seek path.
            val beforeBlue = worker.generation
            bench.onMain { player.seekTo(12_000L) }
            bench.await("blue picture before taking glasses off") {
                worker.latest?.let { it.generation !== beforeBlue && it.generation === worker.generation } == true
            }
            checkAndUpload(2)
            val screen = PlayerActivity::class.java.getDeclaredField("glasses")
                .apply { isAccessible = true }.get(player) as GlassesScreen
            val report = GlassesScreen::class.java.getDeclaredMethod("onGlassesScreen", Boolean::class.javaPrimitiveType)
                .apply { isAccessible = true }
            bench.onMain { player.togglePlayPause() }
            bench.await("wear playback running") { bench.onMain { player.isPlaying() } }
            bench.onMain { report.invoke(screen, false) }
            bench.await("screen-off pauses playback") { bench.onMain { !player.isPlaying() } }
            val stopped = bench.onMain { player.getCurrentPosition() }
            assertTrue(stopped in 12_000L until 15_000L)
            val beforeRewind = worker.generation
            val rewindPosition = bench.onMain {
                report.invoke(screen, true)
                player.getCurrentPosition()
            }
            assertTrue("wear resume rewinds five seconds",
                kotlin.math.abs(rewindPosition - (stopped - WearPause.STEP_BACK_MS)) < 250L)
            bench.await("first new depth after wear rewind") {
                worker.latest?.let { it.generation !== beforeRewind && it.generation === worker.generation } == true
            }
            checkAndUpload(1)
            bench.await("screen-on resumes playback") { bench.onMain { player.isPlaying() } }
        } finally {
            bench.onMain {
                player.depthTimeline.detach()
                view.setDepthRenderer(null)
            }
            assertTrue(worker.stop())
        }
    }
}
