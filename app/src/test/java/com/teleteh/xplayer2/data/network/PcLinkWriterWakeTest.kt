package com.teleteh.xplayer2.data.network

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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.BufferedReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * An idle control writer sleeps for 200 ms at a time, and everything it has to say must wake it.
 *
 * Each test does [ROUNDS] request/answer rounds one after another against a scripted PC. Without
 * the wake every round waits out a tick, about two seconds in all, so [LIMIT_MS] tells the two apart
 * with plenty of room for a slow machine.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PcLinkWriterWakeTest {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val loopback = InetAddress.getLoopbackAddress()
    private val controlServer = ServerSocket(0, 1, loopback)
    private val videoServer = ServerSocket(0, 1, loopback)
    private val sockets = ArrayList<Socket>()

    private lateinit var client: PcLinkClient
    private lateinit var control: Socket
    private lateinit var fromClient: BufferedReader

    @Before
    fun connect() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        controlServer.soTimeout = 15_000
        videoServer.soTimeout = 15_000
        val streaming = CountDownLatch(1)
        client = PcLinkClient(
            context = null,
            host = "127.0.0.1",
            controlPort = controlServer.localPort,
            videoPort = videoServer.localPort,
            listener = object : PcLinkClient.Listener {
                override fun onState(state: PcLinkState) {
                    if (state is PcLinkState.Streaming) streaming.countDown()
                }

                override fun onConfig(config: PcLinkStreamConfig) = Unit
                override fun onVideoFrame(frame: PcVideoFrame) = Unit
            },
            clientName = "Pixel 9 Pro",
            codecs = listOf(PcCodecCapability("video/hevc", 3840, 1080, 60)),
            audioCapability = PcAudioCapability(listOf("pcm_s16le"), listOf(48_000), 2),
            nowMs = { System.nanoTime() / 1_000_000 },
            authProvider = { null }
        )
        client.connect(scope)

        control = controlServer.accept().also { sockets += it }
        control.soTimeout = 15_000
        fromClient = control.getInputStream().bufferedReader(Charsets.UTF_8)
        awaitLine("hello")
        send(
            """{"type":"config","mime":"video/hevc","width":3840,"height":1080,"fps":60,""" +
                """"stereo":"mono","videoToken":"${"ab".repeat(32)}"}"""
        )
        sockets += videoServer.accept()
        assertTrue("never streamed", streaming.await(15, TimeUnit.SECONDS))
    }

    @After
    fun tearDown() {
        client.close()
        scope.cancel()
        sockets.forEach { runCatching { it.close() } }
        controlServer.close()
        videoServer.close()
        Dispatchers.resetMain()
    }

    @Test
    fun `a ping is answered without waiting for the tick`() = assertQuick {
        send("""{"type":"ping","t_us":$it}""")
        awaitLine("pong")
    }

    @Test
    fun `an idr request goes out without waiting for the tick`() = assertQuick {
        client.requestIdr()
        awaitLine("idr")
    }

    @Test
    fun `a glasses mode change goes out without waiting for the tick`() = assertQuick {
        client.reportGlasses(is3d = it % 2 == 0)
        awaitLine("glasses")
    }

    @Test
    fun `a mute goes out without waiting for the tick`() = assertQuick {
        client.setAudioEnabled(it % 2 != 0)
        awaitLine("set_audio")
    }

    @Test
    fun `an audio re-offer goes out without waiting for the tick`() = assertQuick {
        client.reofferAudio()
        awaitLine("set_audio")
    }

    private fun assertQuick(round: (Int) -> Unit) {
        val start = System.nanoTime()
        repeat(ROUNDS) { round(it) }
        val tookMs = (System.nanoTime() - start) / 1_000_000
        assertTrue("$ROUNDS rounds took $tookMs ms", tookMs < LIMIT_MS)
    }

    private fun send(line: String) {
        control.getOutputStream().apply {
            write((line + "\n").toByteArray(Charsets.UTF_8))
            flush()
        }
    }

    /** Reads until a line of [type] arrives, skipping the client's own pings. */
    private fun awaitLine(type: String) {
        while (true) {
            val line = fromClient.readLine() ?: throw AssertionError("closed before $type")
            if (JSONObject(line).optString("type") == type) return
        }
    }

    private companion object {
        const val ROUNDS = 10
        const val LIMIT_MS = 1_000L
    }
}
