package com.teleteh.xplayer2.player

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import androidx.lifecycle.Lifecycle
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.teleteh.xplayer2.R
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@UnstableApi
@RunWith(AndroidJUnit4::class)
class PlayerLifecycleTest {
    @get:Rule val noGlasses = GlassesBench(null)

    private fun launch(): ActivityScenario<PlayerActivity> {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val file = File(context.cacheDir, "player-regression.mp4")
        instrumentation.context.assets.open("player-regression.mp4").use { input ->
            file.outputStream().use { input.copyTo(it) }
        }
        return ActivityScenario.launch<PlayerActivity>(Intent(context, PlayerActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            setDataAndType(Uri.fromFile(file), "video/mp4")
            putExtra(PlayerActivity.EXTRA_TITLE, "Lifecycle regression")
            putExtra(PlayerActivity.EXTRA_START_POSITION_MS, 0L)
        }).also { awaitReady(it) }
    }

    private fun awaitReady(scenario: ActivityScenario<PlayerActivity>) {
        val deadline = SystemClock.elapsedRealtime() + 15_000
        var ready = false
        while (!ready && SystemClock.elapsedRealtime() < deadline) {
            scenario.onActivity { ready = it.findViewById<PlayerView>(R.id.playerView).player?.playbackState == Player.STATE_READY }
            if (!ready) SystemClock.sleep(100)
        }
        assertTrue("Fixture must reach STATE_READY", ready)
    }

    private fun pauseAndSeek(scenario: ActivityScenario<PlayerActivity>) {
        scenario.onActivity {
            it.findViewById<PlayerView>(R.id.playerView).player!!.pause()
            it.seekTo(8_000)
        }
        awaitReady(scenario)
    }

    private fun assertPausedAtSeek(scenario: ActivityScenario<PlayerActivity>) {
        scenario.onActivity {
            assertFalse(it.findViewById<PlayerView>(R.id.playerView).player!!.playWhenReady)
            assertEquals(8_000L, it.getCurrentPosition())
        }
    }

    @Test fun pausedPlaybackSurvivesStopAndStart() {
        launch().use { scenario ->
            pauseAndSeek(scenario)
            scenario.moveToState(Lifecycle.State.CREATED)
            scenario.moveToState(Lifecycle.State.RESUMED)
            awaitReady(scenario)
            assertPausedAtSeek(scenario)
        }
    }

    @Test fun pausedPlaybackSurvivesRecreation() {
        launch().use { scenario ->
            pauseAndSeek(scenario)
            scenario.recreate()
            awaitReady(scenario)
            assertPausedAtSeek(scenario)
        }
    }

    @Test fun notificationReopensSamePlayerWithoutChangingPauseOrSource() {
        launch().use { scenario ->
            pauseAndSeek(scenario)
            var original: Player? = null
            scenario.onActivity {
                original = it.findViewById<PlayerView>(R.id.playerView).player
                it.startActivity(Intent(it, PlayerActivity::class.java).apply {
                    action = PlaybackService.ACTION_REOPEN
                    addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                })
            }
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            scenario.onActivity {
                assertSame(original, it.findViewById<PlayerView>(R.id.playerView).player)
                assertEquals("Lifecycle regression", it.getCurrentTitle())
            }
            assertPausedAtSeek(scenario)
        }
    }

    /** Glasses taken off in the moment the player leaves the screen: Android killed the app for it. */
    @Test fun theNotificationMayBeEndedBeforeItIsThere() {
        launch().use { scenario ->
            scenario.onActivity {
                PlaybackService.start(it)
                PlaybackService.stop(it)
                // And with the next film right behind.
                PlaybackService.start(it)
                PlaybackService.stop(it)
            }
            // The system's complaint comes a moment after the service is gone.
            SystemClock.sleep(2_000)
            scenario.onActivity { assertFalse("the service is still there", serviceRuns(it)) }

            scenario.onActivity {
                PlaybackService.start(it)
                PlaybackService.stop(it)
                PlaybackService.start(it)
            }
            SystemClock.sleep(2_000)
            scenario.onActivity {
                assertTrue("the last start counts", serviceRuns(it))
                PlaybackService.stop(it)
            }
            SystemClock.sleep(500)
            scenario.onActivity { assertFalse("the service is still there", serviceRuns(it)) }
        }
    }

    @Suppress("DEPRECATION") // It still answers for the app's own services.
    private fun serviceRuns(context: Context): Boolean =
        context.getSystemService(ActivityManager::class.java).getRunningServices(Int.MAX_VALUE)
            .any { it.service.className == PlaybackService::class.java.name }

    @Test fun arrowsStayInTheOpenMenu() {
        launch().use { scenario ->
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            instrumentation.setInTouchMode(false)
            // Until its controls are fully there, the player takes an arrow for a wish to see them.
            var shown = false
            val deadline = SystemClock.elapsedRealtime() + 5_000
            while (!shown && SystemClock.elapsedRealtime() < deadline) {
                scenario.onActivity {
                    val view = it.findViewById<PlayerView>(R.id.playerView)
                    view.showController()
                    shown = view.isControllerFullyVisible
                }
                SystemClock.sleep(50)
            }
            assertTrue("no controls", shown)
            scenario.onActivity { it.findViewById<View>(R.id.btnMore).performClick() }
            instrumentation.waitForIdleSync()
            val keys = List(8) { KeyEvent.KEYCODE_DPAD_DOWN } + KeyEvent.KEYCODE_DPAD_LEFT +
                KeyEvent.KEYCODE_DPAD_RIGHT + List(8) { KeyEvent.KEYCODE_DPAD_UP }
            for (key in keys) {
                instrumentation.sendKeyDownUpSync(key)
                scenario.onActivity {
                    val menu = it.findViewById<View>(R.id.playerActions)
                    assertTrue("${KeyEvent.keyCodeToString(key)} led to ${it.currentFocus}", menu.hasFocus())
                }
            }
            // A row that goes takes the focus with it.
            scenario.onActivity {
                it.findViewById<View>(R.id.btnAudio).run { requestFocus(); visibility = View.GONE }
                it.findViewById<View>(R.id.btnBack).requestFocus()
            }
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN)
            scenario.onActivity { assertTrue(it.findViewById<View>(R.id.playerActions).hasFocus()) }
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
            scenario.onActivity {
                assertEquals(View.GONE, it.findViewById<View>(R.id.playerActions).visibility)
                assertTrue(it.findViewById<View>(R.id.btnMore).hasFocus())
            }
        }
    }
}
