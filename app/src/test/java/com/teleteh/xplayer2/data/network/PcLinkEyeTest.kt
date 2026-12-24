package com.teleteh.xplayer2.data.network

import com.teleteh.xplayer2.player.StereoPanel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException

/**
 * `hello.eye` (protocol.md §2.1): the size the PC makes its extra screen by.
 * `pclink_eye_vectors.json` is a verbatim copy of the server's `eye_vectors.json`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PcLinkEyeTest {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val loopback = InetAddress.getLoopbackAddress()
    private val controlServer = ServerSocket(0, 4, loopback).apply { soTimeout = 15_000 }
    private val videoServer = ServerSocket(0, 4, loopback)
    private val sockets = ArrayList<Socket>()
    private val client = PcLinkClient(
        context = null,
        host = "127.0.0.1",
        controlPort = controlServer.localPort,
        videoPort = videoServer.localPort,
        listener = object : PcLinkClient.Listener {
            override fun onState(state: PcLinkState) = Unit
            override fun onConfig(config: PcLinkStreamConfig) = Unit
            override fun onVideoFrame(frame: PcVideoFrame) = Unit
        },
        clientName = "Pixel 9 Pro",
        codecs = listOf(PcCodecCapability("video/hevc", 3840, 1080, 60)),
        audioCapability = null,
        nowMs = { System.nanoTime() / 1_000_000 },
        authProvider = { null }
    )

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() {
        client.close()
        scope.cancel()
        sockets.forEach { runCatching { it.close() } }
        controlServer.close()
        videoServer.close()
        Dispatchers.resetMain()
    }

    private val vectors = JSONObject(
        javaClass.classLoader!!.getResourceAsStream("pclink_eye_vectors.json")!!.reader().readText()
    )

    @Test
    fun `hello says it the way the server's vectors do`() {
        val wire = vectors.getJSONArray("wire")
        assertTrue(wire.length() > 0)
        for (i in 0 until wire.length()) {
            val case = wire.getJSONObject(i)
            val message = case.getJSONObject("message")
            val eye = message.optJSONArray("eye")?.let { it.getInt(0) to it.getInt(1) }
            val line = PcLinkProtocol.helloLine(
                message.getString("clientName"),
                listOf(PcCodecCapability("video/hevc", 3840, 2160, 60)),
                input = null,
                depth = message.optBoolean("depth"),
                stats = message.optBoolean("stats"),
                link = message.optBoolean("link"),
                udp = message.has("udp"),
                eye = eye
            )
            assertEquals(case.getString("name"), fields(case.getString("line")), fields(line))
        }
    }

    @Test
    fun `an eye is the same in 2D and 3D, and nothing the PC would refuse is sent`() {
        fun eye(w: Int, h: Int) = StereoPanel.eye(StereoPanel.Size(w, h), null)?.let { it.widthPx to it.heightPx }
        assertEquals(1920 to 1080, eye(3840, 1080))
        assertEquals(1920 to 1080, eye(1920, 1080))
        assertEquals(1920 to 1200, eye(3840, 1200))
        assertEquals(1920 to 1200, eye(1920, 1200))
        assertEquals(null, eye(1080, 1920))
        assertEquals(null, eye(320, 200))
        assertEquals(null, eye(0, 0))
        assertEquals(null, StereoPanel.eye(null, null))
        assertEquals(StereoPanel.Size(1920, 1080), StereoPanel.eye(null, StereoPanel.Size(1920, 1080)))
        // The server's own cases: whatever we do send, its screen is of that size.
        val cases = vectors.getJSONArray("decode")
        for (i in 0 until cases.length()) {
            val case = cases.getJSONObject(i)
            val sent = case.optJSONArray("keeps") ?: continue
            val screen = case.getJSONArray("screen")
            val ours = eye(sent.getInt(0), sent.getInt(1)) ?: continue
            if (ours.first != sent.getInt(0)) continue   // halved before it is sent
            assertEquals(case.getString("name"), screen.getInt(0) to screen.getInt(1), ours.first / 2 * 2 to ours.second / 2 * 2)
        }
    }

    @Test
    fun `other glasses start the session again, the same ones do not`() {
        client.reportEye(1920, 1200)
        client.connect(scope)
        assertEquals("[1920,1200]", nextEye())

        client.reportEye(1920, 1200)
        assertNoNewSession()

        client.reportEye(1920, 1080)
        assertEquals("[1920,1080]", nextEye())
    }

    @Test
    fun `glasses plugged in later matter only if the PC took another size`() {
        client.connect(scope)
        assertEquals("", nextEye())

        // What the PC made its screen by without being told.
        client.reportEye(1920, 1080)
        assertNoNewSession()

        client.reportEye(1920, 1200)
        assertEquals("[1920,1200]", nextEye())
    }

    private fun fields(line: String): Map<String, String> =
        JSONObject(line).let { o -> o.keys().asSequence().associateWith { o.get(it).toString() } }

    private fun nextEye(): String {
        val control = controlServer.accept().also { sockets += it }
        control.soTimeout = 15_000
        val hello = JSONObject(control.getInputStream().bufferedReader().readLine())
        assertEquals("hello", hello.getString("type"))
        return hello.optJSONArray("eye")?.toString().orEmpty()
    }

    private fun assertNoNewSession() {
        controlServer.soTimeout = 1_500
        val again = try {
            sockets += controlServer.accept()
            true
        } catch (_: SocketTimeoutException) {
            false
        }
        controlServer.soTimeout = 15_000
        assertFalse("the session was started again", again)
    }
}
