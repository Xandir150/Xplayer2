package com.teleteh.xplayer2.player

import android.app.ActivityManager
import android.app.Instrumentation
import android.content.Intent
import android.os.SystemClock
import android.view.Display
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import androidx.core.view.children
import androidx.media3.common.util.UnstableApi
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.media3.ui.PlayerView
import com.teleteh.xplayer2.R
import com.teleteh.xplayer2.data.network.PcLinkPairingStore
import com.teleteh.xplayer2.data.network.PcLinkProtocol
import com.teleteh.xplayer2.ui.network.PcConnectActivity
import com.teleteh.xplayer2.ui.pclink.PcLinkRemoteActivity
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A whole PC Link cast against a scripted PC on loopback, with a simulated second screen in place of
 * the glasses. It looks only at what the rest of the app and the PC can see, so it holds wherever the
 * session's code lives.
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class PcLinkCastTest {

    @get:Rule val bench = GlassesBench()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = bench.context
    private val pc = FakePc(instrumentation.context.assets.open("pc-desktop.h265").use { it.readBytes() })

    @After fun cleanUp() {
        onMain { PcLinkSession.end() }
        pc.close()
        PcLinkPairingStore(context).forget(SERVER_ID)
    }

    @Test fun startsOnTheGlassesWithItsOwnRemote() {
        start()
        val stats = stats()!!
        assertEquals("Test PC", stats.serverName)
        assertEquals("hevc", stats.codec)
        assertEquals(1920 to 1080, stats.width to stats.height)
        assertEquals("mono", stats.stereo)
        assertTrue(stats.audioAvailable)
        assertTrue(stats.audioToGlasses)
        assertEquals(48_000 to 2, stats.audioRateHz to stats.audioChannels)
        await("the remote") { resumed(PcLinkRemoteActivity.currentInstance) }
        assertEquals("2d", pc.last("glasses")?.optString("mode"))
        assertEquals("[1920,1080]", pc.last("hello")?.optJSONArray("eye")?.toString())
        assertEquals(GlassesStage.Use.PC_LINK, onMain { player()!!.glassesUse })
        awaitPicture()
    }

    @Test fun thePcIsToldHowManyPixelsAnEyeSees() {
        panel("2560x1440/240")
        start()
        assertEquals("[2560,1440]", pc.last("hello")?.optJSONArray("eye")?.toString())
    }

    @Test fun aCastWhoseGlassesNeverComeUpEndsAfterItsGrace() {
        panel(null)
        val launched = SystemClock.elapsedRealtime()
        launch(null)
        await("streaming") { stats()?.link == PcLinkSession.Link.STREAMING }
        val player = player()!!
        await("the end of the cast") { player.isFinishing }
        val lasted = SystemClock.elapsedRealtime() - launched
        assertTrue("the glasses had only $lasted ms", lasted >= ExternalPanelPolicy.ENTRY_GRACE_MS)
        await("the goodbye") { pc.last("set_audio")?.optBoolean("enabled", true) == false }
        await("no session") { stats() == null }
    }

    @Test fun aCastWithoutGlassesRestsInTheBackgroundAndKeepsItsMute() {
        panel(null)
        val launched = SystemClock.elapsedRealtime()
        fun graceLeft() = launched + ExternalPanelPolicy.ENTRY_GRACE_MS - SystemClock.elapsedRealtime()
        launch(null)
        await("streaming") { stats()?.link == PcLinkSession.Link.STREAMING }
        val session = stats()!!.sessionId
        onMain { PcLinkSession.setAudioToGlasses(false) }
        await("set_audio false") { pc.last("set_audio", 1)?.optBoolean("enabled", true) == false }
        weak(true)
        await("the sign over the desktop") { onMain { ownCorner()?.isShown == true } }
        shell("input keyevent KEYCODE_HOME")
        await("the link at rest") { pc.openControls == 0 }
        // Without glasses the cast ends by itself soon: a slow machine has nothing left to look at.
        assumeTrue("too slow for the grace of a cast", graceLeft() > 0)
        context.getSystemService(ActivityManager::class.java).appTasks.first().moveToFront()
        assumeTrue("too slow for the grace of a cast", graceLeft() > 2_500)
        await("streaming again") { pc.sessions == 2 && stats()?.link == PcLinkSession.Link.STREAMING }
        assertEquals(session, stats()!!.sessionId)
        await("the mute told again") { pc.last("set_audio", 2)?.optBoolean("enabled", true) == false }
        assertFalse("the PC has not said it again", onMain { cast().lowSignal || ownCorner()!!.isShown })
    }

    @Test fun aFilmOpenedDuringACastTakesItsPlace() {
        start()
        bench.openFilm("Film after a cast")
        await("the goodbye") { pc.last("set_audio")?.optBoolean("enabled", true) == false }
        await("no session") { stats() == null }
        await("the film") { onMain { player()?.let { it.getDuration() > 0 && it.isPlaying() } == true } }
        onMain {
            assertEquals(android.view.View.VISIBLE, player()!!.findViewById<PlayerView>(R.id.playerView).visibility)
        }
        assertEquals(1, pc.sessions)
    }

    @Test fun aBrokenLinkComesBackAsTheSameSession() {
        start()
        val before = stats()!!.sessionId
        pc.drop()
        await("a second connection") { pc.sessions >= 2 }
        await("streaming again") { stats()?.link == PcLinkSession.Link.STREAMING }
        assertEquals(before, stats()!!.sessionId)
        assertTrue(stats()!!.audioAvailable)
        awaitPicture()
    }

    @Test fun aMuteReachesThePcAndSurvivesABreak() {
        start()
        onMain { PcLinkSession.setAudioToGlasses(false) }
        await("set_audio false") { pc.last("set_audio")?.optBoolean("enabled", true) == false }
        assertFalse(stats()!!.audioToGlasses)
        await("the PC's sound withdrawn") { stats()?.audioRateHz == 0 }
        assertTrue("the switch must stay to undo the mute", stats()!!.audioAvailable)
        pc.drop()
        await("a second connection") { pc.sessions >= 2 }
        await("streaming again") { stats()?.link == PcLinkSession.Link.STREAMING }
        assertFalse(stats()!!.audioToGlasses)
        await("the mute told again") { pc.last("set_audio", 2)?.optBoolean("enabled", true) == false }
        await("the PC's sound withdrawn again") { stats()?.audioRateHz == 0 }
        onMain { PcLinkSession.setAudioToGlasses(true) }
        await("set_audio true") { pc.last("set_audio")?.optBoolean("enabled", false) == true }
        await("sound again") { stats()?.audioRateHz == 48_000 }
    }

    @Test fun disconnectHandsThePcItsSpeakersBack() {
        start()
        await("the remote") { resumed(PcLinkRemoteActivity.currentInstance) }
        val player = player()!!
        val remote = PcLinkRemoteActivity.currentInstance!!
        onMain { PcLinkSession.end() }
        await("the goodbye") { pc.last("set_audio")?.optBoolean("enabled", true) == false }
        await("the socket closed") { pc.openControls == 0 }
        await("no session") { stats() == null }
        assertTrue(player.isFinishing)
        assertTrue("the remote must go with its session", remote.isFinishing)
        SystemClock.sleep(1_500)
        assertEquals("nothing may connect again", 1, pc.sessions)
    }

    @Test fun aWeakLinkShowsInTheCornerWhileThePictureRuns() {
        start()
        assertFalse(lowSignal())
        weak(true)
        assertTrue(lowSignal())
        val before = onMain { corner().alpha }
        await("the blinking") { onMain { corner().alpha } != before }

        panel("3840x1080/240")
        awaitPicture()
        await("the sign on the new screen") { onMain { corner().run { isShown && rootView.width == 3840 } } }
        val place = onMain { IntArray(2).also(corner()::getLocationInWindow)[0] + corner().width }
        assertTrue("drawn for one eye, the mirror adds the other: $place", place in 1700..1920)

        weak(false)
        assertFalse(lowSignal())
    }

    @Test fun aLinkThatBreaksTakesTheWeakSignAway() {
        start()
        weak(true)
        val before = pc.sessions
        pc.drop()
        await("the break") { !lowSignal() }
        await("a new connection") { pc.sessions > before }
        await("streaming") { stats()?.link == PcLinkSession.Link.STREAMING }
        awaitPicture()
        assertFalse("the PC has not said it again", lowSignal())
    }

    @Test fun glassesTakenOffEndTheCast() {
        start()
        val player = player()!!
        panel(null)
        await("the end of the cast") { player.isFinishing }
        await("no session") { stats() == null }
        await("the goodbye") { pc.last("set_audio")?.optBoolean("enabled", true) == false }
        SystemClock.sleep(1_500)
        assertEquals(1, pc.sessions)
    }

    @Test fun glassesBackIn3dAreToldToThePc() {
        start()
        val session = stats()!!.sessionId
        panel("3840x1080/240")
        await("3d told to the PC") { pc.last("glasses")?.optString("mode") == "3d" }
        assertEquals(session, stats()?.sessionId)
        awaitPicture()
        panel("1920x1080/240")
        await("2d told to the PC") { pc.last("glasses")?.optString("mode") == "2d" }
        assertEquals(session, stats()?.sessionId)
        awaitPicture()
        // A client that connects again waits half a second first.
        SystemClock.sleep(1_500)
        assertEquals("the eye is the same, so the session goes on", 1, pc.sessions)
        assertEquals(listOf("2d", "3d", "2d"), pc.all("glasses").map { it.optString("mode") })
    }

    @Test fun aPcThatForgotThePhoneLeadsToPairingAgain() {
        pair()
        pc.forgotPhone = true
        val monitor = instrumentation.addMonitor(PcConnectActivity::class.java.name, null, false)
        launch(SERVER_ID)
        val connect = awaitPairingScreen(monitor)
        assertTrue(connect.getBooleanExtra(PcConnectActivity.EXTRA_PCLINK_REPAIR, false))
        assertEquals("127.0.0.1", connect.getStringExtra(PcConnectActivity.EXTRA_PCLINK_HOST))
        assertEquals(SERVER_ID, connect.getStringExtra(PcConnectActivity.EXTRA_PCLINK_SERVER_ID))
        await("no session") { stats() == null }
        SystemClock.sleep(1_500)
        assertEquals("a refusal is not retried", 1, pc.sessions)
    }

    @Test fun aPairingThatIsGoneIsNotReplacedByAnOpenSession() {
        // Never paired is the open flow; see the other tests. Forgotten in the middle is not.
        pair()
        pc.dropAtChallenge = true
        val monitor = instrumentation.addMonitor(PcConnectActivity::class.java.name, null, false)
        launch(SERVER_ID)
        await("the first challenge") { pc.last("auth_challenge") != null }
        PcLinkPairingStore(context).forget(SERVER_ID)
        // From here on the PC would give its picture to anyone who only says hello.
        pc.dropAtChallenge = false
        val connect = awaitPairingScreen(monitor)
        assertTrue(connect.getBooleanExtra(PcConnectActivity.EXTRA_PCLINK_REPAIR, false))
        assertEquals("no picture without a pairing", 0, pc.videoConnections)
    }

    // --- harness ---------------------------------------------------------------------------------

    /** What the PC will say of the link; there is no message for it yet. */
    private fun weak(low: Boolean) = onMain { cast().lowSignal = low }

    private fun cast(): PcLinkCast = PlayerActivity::class.java.getDeclaredField("pcLink")
        .apply { isAccessible = true }.get(player()!!) as PcLinkCast

    /** The sign in the glasses' own window. */
    private fun corner(): LowSignalView = WindowInspector.getGlobalWindowViews()
        .filter { it.display?.displayId != Display.DEFAULT_DISPLAY }
        .firstNotNullOf { it.findViewById(R.id.presentationLowSignal) }

    /** The one in the player's own window, for a device whose only screen is the glasses. */
    private fun ownCorner(): LowSignalView? {
        fun find(view: View): LowSignalView? = view as? LowSignalView
            ?: (view as? ViewGroup)?.children?.firstNotNullOfOrNull(::find)
        return player()?.window?.decorView?.let(::find)
    }

    private fun lowSignal(): Boolean = onMain { corner().isShown }

    /** Waits for the screen that offers to pair again, and closes it whatever the test then finds. */
    private fun awaitPairingScreen(monitor: Instrumentation.ActivityMonitor): Intent {
        val connect = instrumentation.waitForMonitorWithTimeout(monitor, 20_000)
        instrumentation.removeMonitor(monitor)
        assertNotNull("the pairing screen", connect)
        onMain { connect.finish() }
        return connect.intent
    }

    private fun pair() {
        PcLinkPairingStore(context).addOrUpdate(SERVER_ID, "Test PC", ByteArray(32) { it.toByte() }, host = "127.0.0.1")
    }

    private fun start() {
        launch(null)
        await("streaming") { stats()?.link == PcLinkSession.Link.STREAMING }
        await("the picture on the glasses") { onMain { player()?.holdsPanel == true } }
        // `config` lands on the main thread just before the state does; the sound follows it.
        await("the sound") { stats()?.audioRateHz == 48_000 }
    }

    /** New frames are drawn on the glasses, not only handed to some surface. */
    private fun awaitPicture() {
        await("the picture on the glasses") { onMain { player()?.holdsPanel == true } }
        val before = drawn()
        await("a moving picture on the glasses") { drawn() >= before + 5 }
    }

    /** How many pictures the view that is live now has drawn. */
    private fun drawn(): Long =
        Regex("""^pc shown=(\d+)""", RegexOption.MULTILINE).find(bench.dump())?.groupValues?.get(1)?.toLong() ?: 0L

    private fun launch(serverId: String?) {
        context.startActivity(InternalLaunch.mark(Intent(context, PlayerActivity::class.java)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra(PcConnectActivity.EXTRA_PCLINK_HOST, "127.0.0.1")
            putExtra(PcConnectActivity.EXTRA_PCLINK_CONTROL_PORT, pc.controlPort)
            putExtra(PcConnectActivity.EXTRA_PCLINK_VIDEO_PORT, pc.videoPort)
            putExtra(PcConnectActivity.EXTRA_PCLINK_NAME, "Test PC")
            serverId?.let { putExtra(PcConnectActivity.EXTRA_PCLINK_SERVER_ID, it) }
        })
    }

    private fun stats(): PcLinkSession.Stats? = onMain { PcLinkSession.stats() }

    private fun player(): PlayerActivity? = bench.player()
    private fun resumed(activity: PcLinkRemoteActivity?): Boolean = bench.resumed(activity)
    private fun panel(spec: String?) = bench.panel(spec)
    private fun shell(command: String) = bench.shell(command)
    private fun <T> onMain(block: () -> T): T = bench.onMain(block)
    private fun await(what: String, condition: () -> Boolean) = bench.await(what, condition)

    /**
     * The PC's side of protocol.md, as far as a cast needs it. [pictures] is H.265: whole
     * pictures, each with its parameter sets. (The emulator's own H.264 decoder gives no picture back.)
     */
    private class FakePc(pictures: ByteArray) {
        private val frames: List<ByteArray> = pictures.indices
            .filter { i -> i + 4 < pictures.size && PARAMETER_SET.indices.all { pictures[i + it] == PARAMETER_SET[it] } }
            .let { starts -> starts.zip(starts.drop(1) + pictures.size) { from, to -> pictures.copyOfRange(from, to) } }
        private val loopback = InetAddress.getByName("127.0.0.1")
        private val control = ServerSocket(0, 4, loopback)
        private val video = ServerSocket(0, 4, loopback)
        private val controls = CopyOnWriteArrayList<Socket>()
        private val videos = CopyOnWriteArrayList<Socket>()
        /** What the phone said, with the number of the connection it came on. */
        private val heard = CopyOnWriteArrayList<Pair<Int, JSONObject>>()

        @Volatile var forgotPhone = false
        @Volatile var dropAtChallenge = false
        @Volatile var sessions = 0
        @Volatile var videoConnections = 0

        val controlPort: Int get() = control.localPort
        val videoPort: Int get() = video.localPort
        val openControls: Int get() = controls.size

        init {
            thread(isDaemon = true) {
                while (true) {
                    val socket = runCatching { control.accept() }.getOrNull() ?: break
                    controls += socket
                    val session = ++sessions
                    thread(isDaemon = true) { runCatching { serve(socket, session) }; controls -= socket }
                }
            }
            thread(isDaemon = true) {
                while (true) {
                    val socket = runCatching { video.accept() }.getOrNull() ?: break
                    videos += socket
                    videoConnections++
                    // The preamble is not checked: the client's own tests do that.
                    thread(isDaemon = true) { runCatching { show(socket) } }
                }
            }
        }

        fun all(type: String, session: Int? = null): List<JSONObject> =
            heard.filter { (from, said) -> said.optString("type") == type && (session == null || from == session) }
                .map { it.second }

        fun last(type: String, session: Int? = null): JSONObject? = all(type, session).lastOrNull()

        /** Both connections at once, as when the network goes. */
        fun drop() = (controls + videos).forEach { runCatching { it.close() } }

        fun close() {
            control.close()
            video.close()
            drop()
        }

        private fun show(socket: Socket) {
            var next = 0
            while (true) {
                val ptsUs = SystemClock.elapsedRealtimeNanos() / 1_000
                val flags = PcLinkProtocol.FLAG_IDR or PcLinkProtocol.FLAG_CODEC_CONFIG
                socket.getOutputStream().write(PcLinkProtocol.encodeFrame(flags, ptsUs, frames[next++ % frames.size]))
                Thread.sleep(100)
            }
        }

        private fun serve(socket: Socket, session: Int) {
            val lines = socket.getInputStream().bufferedReader()
            while (true) {
                val message = JSONObject(lines.readLine() ?: return)
                heard += session to message
                when (message.optString("type")) {
                    "hello" -> if (!forgotPhone && !dropAtChallenge) socket.say(config(audio = true))
                    "auth_challenge" ->
                        if (dropAtChallenge) return socket.close()
                        else socket.say(JSONObject().put("type", "auth_fail").put("reason", "unknown_client"))
                    "set_audio" -> socket.say(config(audio = message.optBoolean("enabled")))
                    "ping" -> socket.say(JSONObject().put("type", "pong").put("t_us", message.optLong("t_us")))
                }
            }
        }

        private fun config(audio: Boolean) = JSONObject()
            .put("type", "config").put("mime", "video/hevc").put("width", 1920).put("height", 1080)
            .put("fps", 60).put("stereo", "mono").put("videoToken", "5a".repeat(32))
            .apply {
                if (audio) put("audio", JSONObject().put("codec", "pcm_s16le").put("rate", 48_000).put("channels", 2))
            }

        private fun Socket.say(message: JSONObject) = synchronized(this) {
            getOutputStream().write((message.toString() + "\n").toByteArray())
        }
    }

    private companion object {
        val SERVER_ID = "ab".repeat(16)

        /** Where a picture begins in the H.265 file. */
        val PARAMETER_SET = byteArrayOf(0, 0, 0, 1, 0x40)
    }
}
