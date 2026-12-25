package com.teleteh.xplayer2.player

import android.os.SystemClock
import android.view.View
import android.widget.TextView
import androidx.lifecycle.Lifecycle
import androidx.media3.common.util.UnstableApi
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.teleteh.xplayer2.MainActivity
import com.teleteh.xplayer2.R
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A film on the glasses and the phone as its remote: what the two do to each other, and what becomes
 * of the film when the glasses' screen changes or goes.
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class FilmOnGlassesTest {

    @get:Rule val bench = GlassesBench()

    @Test fun theRemoteDrivesTheFilm() {
        val player = start()
        assertEquals("Film on glasses", text(R.id.tvTitle))
        click(R.id.btnPlayPause)
        await("a pause") { onMain { !player.isPlaying() } }
        onMain { player.seekTo(0) }
        click(R.id.btnForward)
        await("ten seconds on") { onMain { player.getCurrentPosition() } == 10_000L }
        click(R.id.btnRewind)
        await("ten seconds back") { onMain { player.getCurrentPosition() } == 0L }
        click(R.id.btnPlayPause)
        await("the film again") { onMain { player.isPlaying() } }
        assertTrue(onMain { player.holdsPanel })
    }

    @Test fun theRemoteShowsWhatThePlayerDecides() {
        val player = start()
        val before = text(R.id.btnFormat)
        for (choice in listOf(StereoChoice.Ou, StereoChoice.Auto)) {
            onMain { player.chooseStereo(player, choice.ordinal) }
            val changed = choice != StereoChoice.Auto
            await("$choice on the remote") { (text(R.id.btnFormat) != before) == changed }
            assertEquals(choice.ordinal, onMain { player.selectedStereoChoice() })
        }
        val label = text(R.id.btnHeadLock)
        val mode = onMain { player.headLockMode() }
        try {
            click(R.id.btnHeadLock)
            assertNotEquals(mode, onMain { player.headLockMode() })
            assertNotEquals(label, text(R.id.btnHeadLock))
        } finally {
            onMain { while (player.headLockMode() != mode) player.cycleHeadLockMode() }
        }
    }

    @Test fun stopEndsTheFilmAndTheRemote() {
        val player = start()
        val remote = remote()!!
        click(R.id.btnStop)
        await("the end") { player.isFinishing && remote.isFinishing }
        await("a free screen") { onMain { !player.holdsPanel } }
    }

    @Test fun backLeadsToTheLibraryAndEndsTheFilm() {
        val player = start()
        val monitor = InstrumentationRegistry.getInstrumentation()
            .addMonitor(MainActivity::class.java.name, null, false)
        onMain { remote()!!.onBackPressedDispatcher.onBackPressed() }
        val library = monitor.waitForActivityWithTimeout(20_000)
        InstrumentationRegistry.getInstrumentation().removeMonitor(monitor)
        assertNotNull("the library", library)
        await("the end of the film") { player.isFinishing || player.isDestroyed }
        await("a free screen") { onMain { !player.holdsPanel } }
        onMain { library.finish() }
    }

    @Test fun glassesTakenOffStopTheFilm() {
        val player = start()
        bench.panel(null)
        await("silence") { onMain { !isSounding(player) } }
        SystemClock.sleep(PAST_A_MODE_CHANGE_MS)
        assertFalse("the film must not go on", onMain { isSounding(player) })
        assertTrue(player.isFinishing)
        assertNull("no remote without its film", remote())
    }

    /** The power button turns the glasses off with the phone. That is not taking them off. */
    @Test fun thePowerButtonHoldsTheFilmUntilThePhoneIsAwake() {
        val player = start()
        try {
            bench.shell("input keyevent KEYCODE_SLEEP")
            SystemClock.sleep(PAST_A_MODE_CHANGE_MS)
            assertFalse("the film waits", player.isFinishing || player.isDestroyed)
            val at = onMain { player.getCurrentPosition() }
            // A button on headphones must not start a film that nobody sees.
            bench.shell("cmd media_session dispatch play")
            SystemClock.sleep(1_500)
            assertTrue("silent and dark", onMain { player.getCurrentPosition() } < at + 200)
            bench.shell("input keyevent KEYCODE_WAKEUP")
            if (bench.locked()) {
                SystemClock.sleep(PAST_A_MODE_CHANGE_MS)
                assertTrue("silent behind the lock screen", onMain { player.getCurrentPosition() } < at + 200)
            }
            bench.shell("wm dismiss-keyguard")
            await("the film going on") { onMain { player.getCurrentPosition() } > at }
            assertTrue("from the same place", onMain { player.getCurrentPosition() } in at..at + 5_000)
            assertSame(player, bench.player())
            assertTrue(onMain { player.holdsPanel })
            await("the remote in front") { bench.resumed(remote()) }
        } finally {
            bench.shell("input keyevent KEYCODE_WAKEUP")
            bench.shell("wm dismiss-keyguard")
        }
    }

    @Test fun glassesUnpluggedInSleepEndTheFilmOnceThePhoneIsAwake() {
        val player = start()
        try {
            bench.shell("input keyevent KEYCODE_SLEEP")
            SystemClock.sleep(3_000)
            bench.panel(null)
            SystemClock.sleep(PAST_A_MODE_CHANGE_MS)
            assertFalse("the film waits", player.isFinishing || player.isDestroyed)
            bench.shell("input keyevent KEYCODE_WAKEUP")
            bench.shell("wm dismiss-keyguard")
            await("the end of the film") { player.isFinishing }
            assertFalse(onMain { isSounding(player) })
        } finally {
            bench.shell("input keyevent KEYCODE_WAKEUP")
            bench.shell("wm dismiss-keyguard")
        }
    }

    @Test fun anotherFilmOpenedRightAfterSleepWaitsForTheGlasses() {
        val player = start()
        try {
            bench.shell("input keyevent KEYCODE_SLEEP")
            SystemClock.sleep(3_000)
            bench.panel(null)
            SystemClock.sleep(PAST_A_MODE_CHANGE_MS)
            bench.shell("input keyevent KEYCODE_WAKEUP")
            bench.shell("wm dismiss-keyguard")
            bench.openFilm("Another film")
            SystemClock.sleep(2_500)
            assertFalse("it waits", player.isFinishing || player.isDestroyed)
            bench.panel(GlassesBench.FLAT)
            await("the other film on the glasses") { onMain { bench.player()?.let { it.holdsPanel && isSounding(it) } == true } }
        } finally {
            bench.shell("input keyevent KEYCODE_WAKEUP")
            bench.shell("wm dismiss-keyguard")
        }
    }

    @Test fun aTelevisionDoesNotTakeTheFilmFromTheGlasses() = bench.withOtherScreen {
        val player = start()
        assertEquals("1920x1080", bench.filmOnPanel()?.second)
        bench.panel(null)
        await("silence") { onMain { !isSounding(player) } }
        await("the end of the film") { player.isFinishing }
        assertNull(bench.filmOnPanel())
    }

    @Test fun glassesThatAreBackBeforeTheirOldDisplayIsGoneKeepTheFilm() {
        val player = start()
        val added = SystemClock.elapsedRealtime()
        bench.withOtherScreen {
            // Past the wait for a burst of display events: the player has seen both screens.
            SystemClock.sleep(ExternalPanelPolicy.RECONCILE_DEBOUNCE_MS + 300)
            bench.panel(null)
            assumeTrue("too slow for a change of mode", SystemClock.elapsedRealtime() - added < 2_800)
            await("the film on the other screen") { bench.filmOnPanel()?.second == "1280x720" }
            await("the film going on") { onMain { isSounding(player) } }
        }
    }

    @Test fun aChangeTo3dAndBackKeepsTheFilmAndTheRemote() {
        val player = start()
        for (panel in listOf(GlassesBench.STEREO, GlassesBench.FLAT)) {
            bench.panel(panel)
            await("the picture on $panel") { bench.filmOnPanel()?.second == panel.substringBefore('/') }
            // A flat film is shown to both eyes in 3D, and once in 2D.
            await("the layout for $panel") { shownTwice(bench.filmOnPanel()!!.first) == (panel == GlassesBench.STEREO) }
            await("the film on $panel") { onMain { isSounding(player) } }
            val at = onMain { player.getCurrentPosition() }
            await("the film going on") { onMain { player.getCurrentPosition() } != at }
            assertSame(player, bench.player())
            await("the remote in front") { bench.resumed(remote()) }
        }
    }

    @Test fun turningThePhoneChangesNothingOnTheGlasses() {
        val player = start()
        val locked = bench.shell("settings get system accelerometer_rotation").trim() == "0"
        val before = bench.shell("settings get system user_rotation").trim()
        try {
            for (turn in listOf("1", "0")) {
                bench.shell("cmd window user-rotation lock $turn")
                SystemClock.sleep(1_500)
                assertSame(player, bench.player())
                assertTrue(onMain { player.holdsPanel })
                assertTrue(onMain { isSounding(player) })
                await("the remote in front") { bench.resumed(remote()) }
            }
        } finally {
            bench.shell("cmd window user-rotation " + if (locked) "lock $before" else "free")
        }
    }

    // --- harness ---------------------------------------------------------------------------------

    private fun start(): PlayerActivity {
        bench.openFilm("Film on glasses")
        await("the film on the glasses") { onMain { bench.player()?.let { it.holdsPanel && it.isPlaying() } == true } }
        await("the remote") { bench.resumed(remote()) }
        return bench.player()!!
    }

    private fun remote(): RemoteControlActivity? = PlayerLink.remote as RemoteControlActivity?

    private fun shownTwice(view: OuToSbsGlView): Boolean {
        val renderer = OuToSbsGlView::class.java.getDeclaredField("renderer").apply { isAccessible = true }.get(view)!!
        val twice = renderer.javaClass.getDeclaredField("duplicateMonoToSbs").apply { isAccessible = true }.get(renderer)
        return (twice as AtomicBoolean).get()
    }

    private fun isSounding(player: PlayerActivity): Boolean =
        player.lifecycle.currentState != Lifecycle.State.DESTROYED && player.isPlaying()

    private fun click(id: Int) = onMain { assertTrue(remote()!!.findViewById<View>(id).performClick()) }

    private fun text(id: Int): String = onMain { remote()!!.findViewById<TextView>(id).text.toString() }

    private fun <T> onMain(block: () -> T): T = bench.onMain(block)
    private fun await(what: String, condition: () -> Boolean) = bench.await(what, condition)

    private companion object {
        const val PAST_A_MODE_CHANGE_MS = 6_000L
    }
}
