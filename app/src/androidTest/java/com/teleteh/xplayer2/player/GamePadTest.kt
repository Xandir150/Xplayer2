package com.teleteh.xplayer2.player

import android.content.Intent
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.InputDevice
import android.view.View
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import androidx.viewpager2.widget.ViewPager2
import com.teleteh.xplayer2.MainActivity
import com.teleteh.xplayer2.R
import com.teleteh.xplayer2.ui.util.GamePad
import java.io.OutputStream
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A game controller in the library and in a film. The controller is one of Linux' own making, so its
 * buttons take the whole way, with the arrows and the Back that Android makes out of them.
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
class GamePadTest {
    @get:Rule val bench = GlassesBench(null)
    private lateinit var pad: OutputStream
    private lateinit var answers: ParcelFileDescriptor

    @Before fun plugIn() {
        val (out, into) = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommandRw("uinput -")
        answers = out
        pad = ParcelFileDescriptor.AutoCloseOutputStream(into)
        val axes = listOf(0, 1, 2, 3, 4, 5).joinToString { """{"code":$it,"info":{"value":128,"minimum":0,"maximum":255,"fuzz":0,"flat":15,"resolution":0}}""" } +
            listOf(16, 17).joinToString("") { """,{"code":$it,"info":{"value":0,"minimum":-1,"maximum":1,"fuzz":0,"flat":0,"resolution":0}}""" }
        say(
            """{"id":1,"command":"register","name":"Test controller","vid":1356,"pid":2508,"bus":"usb","configuration":[
            {"type":100,"data":[1,3]},{"type":101,"data":[${BUTTONS.joinToString()}]},
            {"type":103,"data":[0,1,2,3,4,5,16,17]}],"abs_info":[$axes]}"""
        )
        bench.await("the controller") { InputDevice.getDeviceIds().any { InputDevice.getDevice(it)?.let(GamePad::isPad) == true } }
        SystemClock.sleep(500)
    }

    @After fun unplug() {
        pad.close()
        answers.close()
    }

    @Test fun aFilmOnThePhoneListens() = worksTheFilm(film())

    @Test fun aFilmOnTheGlassesListensToo() {
        bench.panel(GlassesBench.FLAT)
        val player = film()
        bench.await("the remote") { bench.resumed(remote()) }
        worksTheFilm(player)
    }

    /** A plays, the sides and L1 and R1 wind, B leaves. All the rest does nothing. */
    private fun worksTheFilm(player: PlayerActivity) {
        fun at(place: Long, how: String) = bench.await(how) { bench.onMain { player.getCurrentPosition() } == place }
        for (code in OTHERS) button(code)
        for (way in listOf(1, -1)) hat(17, way)
        SystemClock.sleep(500)
        assertUntouched(player)

        button(L1)
        at(0, "L1 back")
        bench.onMain { player.seekTo(AT) }
        at(AT, "the place again")
        // Both ends in one event, as on a busy phone.
        bench.onMain {
            events(3, 16, -1)
            events(3, 16, 0)
            SystemClock.sleep(200)
        }
        at(0, "the cross back")
        bench.onMain { player.seekTo(AT) }
        at(AT, "the place again")
        events(3, 0, 0)
        SystemClock.sleep(100)
        events(3, 0, 128)
        at(0, "the stick back")
        button(R1)
        bench.await("R1 forward") { bench.onMain { player.getCurrentPosition() } >= 9_000 }

        bench.onMain { player.seekTo(0) }
        at(0, "the beginning")
        button(A)
        bench.await("the film") { bench.onMain { player.isPlaying() } }
        button(A)
        bench.await("a pause") { bench.onMain { !player.isPlaying() } }
        button(B)
        bench.await("the film left") { bench.onMain { player.isFinishing } }
    }

    /** Held it winds on, also while a stick trembles, and a controller that is gone holds nothing. */
    @Test fun aHeldButtonWindsUntilItIsLetGo() {
        val player = film()
        val steps = mutableListOf<Long>()
        fun watch(ms: Long): Int {
            steps.clear()
            val end = SystemClock.elapsedRealtime() + ms
            while (SystemClock.elapsedRealtime() < end) {
                // Back to the end each time: every step leaves a trace.
                bench.onMain { if (player.getCurrentPosition() == 0L) { steps += 0L; player.seekTo(AT) } }
                SystemClock.sleep(30)
            }
            return steps.size
        }
        events(1, L1, 1)
        events(3, 1, 134)
        val held = watch(2_500)
        assertTrue("a held L1 wound $held times", held >= 4)
        events(1, L1, 0)
        SystemClock.sleep(500)
        watch(100)
        assertEquals("let go", 0, watch(1_000))

        // The cross this time: its last place comes along when the controller goes.
        events(3, 16, -1)
        SystemClock.sleep(200)
        pad.close()
        bench.await("the controller gone") { InputDevice.getDeviceIds().none { InputDevice.getDevice(it)?.let(GamePad::isPad) == true } }
        SystemClock.sleep(1_000)
        watch(100)
        assertEquals("after the controller has gone", 0, watch(1_000))
    }

    @Test fun theOpenMenuOfAFilmListens() {
        val player = film()
        val menu = bench.onMain { player.findViewById<View>(R.id.playerActions) }
        bench.onMain {
            controls(player).showController()
            player.findViewById<View>(R.id.btnMore).performClick()
        }
        bench.await("the menu") { bench.onMain { menu.isShown } }
        for (code in listOf(A, Y)) button(code)
        bench.await("a row in focus") { bench.onMain { menu.hasFocus() } }
        assertTrue("the menu is still open", bench.onMain { menu.isShown })
        button(B)
        bench.await("the menu closed") { bench.onMain { !menu.isShown } }
        assertUntouched(player)
    }

    @Test fun aRemoteStillSeeks() {
        val player = film()
        hideControls(player)
        bench.shell("input keyevent KEYCODE_DPAD_LEFT")
        bench.await("ten seconds back") { bench.onMain { player.getCurrentPosition() } == 0L }
    }

    @Test fun everySectionOfTheLibraryListens() = library(touched = false)

    @Test fun theLibraryListensAfterATouchToo() = library(touched = true)

    private fun library(touched: Boolean) {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(touched)
        ActivityScenario.launch<MainActivity>(Intent(bench.context, MainActivity::class.java)).use { library ->
            fun <T> ask(block: (MainActivity) -> T): T {
                var answer: Result<T>? = null
                library.onActivity { answer = runCatching { block(it) } }
                return answer!!.getOrThrow()
            }
            fun pager(it: MainActivity) = it.findViewById<ViewPager2>(R.id.viewPager)
            val last = ask { pager(it).adapter!!.itemCount } - 1
            for (section in listOf(0) + (1..last) + last) {
                if (section > 0) button(R1)
                bench.await("section $section") { ask { pager(it).currentItem } == section }
                if (section == 0 && touched) {
                    bench.await("the window") { ask { it.hasWindowFocus() } }
                    hat(17, 1)
                }
                bench.await("something chosen in section $section") {
                    ask { pager(it).hasFocus() && !pager(it).isInTouchMode }
                }
                assertEquals(section, ask { pager(it).currentItem })
            }
            for (section in (last - 1 downTo 0) + 0) {
                button(L1)
                bench.await("back in section $section") { ask { pager(it).currentItem } == section }
            }
            repeat(3) { button(B) }
            SystemClock.sleep(500)
            assertFalse("B left the app", ask { it.isFinishing })
        }
    }

    private fun film(): PlayerActivity {
        bench.openFilm("Film with a controller")
        bench.await("the film") { bench.onMain { bench.player()?.isPlaying() == true } }
        val player = bench.player()!!
        bench.onMain {
            player.togglePlayPause()
            player.seekTo(AT)
        }
        bench.await("the pause at its place") { bench.onMain { !player.isPlaying() && player.getCurrentPosition() == AT } }
        SystemClock.sleep(1_000)
        return player
    }

    private fun controls(player: PlayerActivity): PlayerView = player.findViewById(R.id.playerView)

    private fun hideControls(player: PlayerActivity) {
        bench.onMain { controls(player).hideController() }
        bench.await("no controls") { bench.onMain { !controls(player).isControllerFullyVisible } }
        SystemClock.sleep(500)
    }

    private fun remote(): RemoteControlActivity? = PlayerLink.remote as RemoteControlActivity?

    private fun assertUntouched(player: PlayerActivity) {
        SystemClock.sleep(500)
        assertFalse("the film was closed", bench.onMain { player.isFinishing })
        assertFalse("the film plays", bench.onMain { player.isPlaying() })
        assertEquals("the place in the film", AT, bench.onMain { player.getCurrentPosition() })
    }

    private fun button(code: Int) {
        events(1, code, 1)
        SystemClock.sleep(60)
        events(1, code, 0)
        SystemClock.sleep(150)
    }

    private fun hat(axis: Int, way: Int) {
        events(3, axis, way)
        SystemClock.sleep(60)
        events(3, axis, 0)
        SystemClock.sleep(250)
    }

    private fun events(type: Int, code: Int, value: Int) =
        say("""{"id":1,"command":"inject","events":[$type,$code,$value,0,0,0]}""")

    private fun say(line: String) {
        pad.write((line.replace("\n", " ") + "\n").toByteArray())
        pad.flush()
    }

    private companion object {
        const val AT = 8_000L

        /** As Android's own layout for this controller has them. */
        const val A = 305
        const val B = 306
        const val Y = 307
        const val L1 = 308
        const val R1 = 309

        /** X, Y, both triggers, Select, Start, both sticks and the touchpad. */
        val OTHERS = listOf(304, Y) + (310..315) + 317
        val BUTTONS = (304..318).toList()
    }
}
