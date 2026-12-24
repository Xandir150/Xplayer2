package com.teleteh.xplayer2.data.network

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PcLinkPadsTest {
    private val pads = PcLinkPads()
    private val on = PcPadOffer(4, rumble = true)
    private val pressedA = PcPadState(buttons = PcPadState.A)

    private fun sent(now: Long = 0): List<String> =
        pads.drain(now).orEmpty().map { event -> StringBuilder().also(event::appendTo).toString() }

    private fun g(i: Int, b: Int = 0, lx: Int = 0, rt: Int = 0) =
        """{"t":"g","i":$i,"b":$b,"lt":0,"rt":$rt,"lx":$lx,"ly":0,"rx":0,"ry":0}"""

    private fun ga(i: Int, kind: String) = """{"t":"ga","i":$i,"kind":"$kind"}"""

    @Test
    fun `spelled as the server spells it`() {
        val state = PcPadState(buttons = 4096, rightTrigger = 255, leftY = 32767, rightX = -1200)
        assertEquals(
            """{"type":"input","ev":[{"t":"ga","i":0,"kind":"dualsense"},""" +
                """{"t":"g","i":0,"b":4096,"lt":0,"rt":255,"lx":0,"ly":32767,"rx":-1200,"ry":0},{"t":"gx","i":0}]}""",
            PcLinkInputProtocol.inputLine(
                listOf(PcInputEvent.PadKind(0, "dualsense"), PcInputEvent.Pad(0, state), PcInputEvent.PadGone(0))
            ).trim()
        )
    }

    @Test
    fun `every config is answered with every controller`() {
        pads.connected(mapOf(7 to "xbox", 9 to "generic"))
        assertEquals(emptyList<String>(), sent())
        pads.onConfig(on)
        val all = listOf(ga(0, "xbox"), g(0), ga(1, "generic"), g(1))
        assertEquals(all, sent())
        pads.onConfig(on)
        assertEquals(all, sent())
    }

    @Test
    fun `connecting and leaving are told at once, and a number is used again`() {
        pads.onConfig(on)
        pads.connected(mapOf(7 to "xbox", 9 to "generic"))
        sent()
        pads.connected(mapOf(9 to "generic"))
        pads.connected(mapOf(9 to "generic", 11 to "steam"))
        assertEquals(listOf("""{"t":"gx","i":0}""", ga(0, "steam"), g(0)), sent())
        assertFalse(pads.state(7, pressedA))
        assertTrue(pads.state(9, pressedA))
        assertEquals(listOf(g(1, b = 4096)), sent())
    }

    @Test
    fun `movement is thinned out, a press never is`() {
        pads.onConfig(on)
        pads.connected(mapOf(7 to "xbox"))
        sent()
        pads.state(7, PcPadState(leftX = 1))
        pads.state(7, PcPadState(leftX = 2))
        pads.state(7, PcPadState(leftX = 2, buttons = PcPadState.A))
        pads.state(7, PcPadState(leftX = 3))
        pads.state(7, PcPadState(leftX = 3, rightTrigger = 127))
        pads.state(7, PcPadState(leftX = 3, rightTrigger = 128))
        assertEquals(
            listOf(g(0, lx = 2), g(0, lx = 2, b = 4096), g(0, lx = 3, rt = 127), g(0, lx = 3, rt = 128)), sent()
        )
    }

    @Test
    fun `what is held is repeated until it is let go`() {
        pads.onConfig(on)
        pads.connected(mapOf(7 to "xbox"))
        sent()
        assertNull(pads.dueInMs(0))
        pads.state(7, pressedA)
        assertEquals(1, sent(1000).size)
        assertEquals(250L, pads.dueInMs(1000))
        assertEquals(emptyList<String>(), sent(1249))
        assertEquals(listOf(g(0, b = 4096)), sent(1250))
        pads.rest()
        assertEquals(listOf(g(0)), sent(1260))
        assertNull(pads.dueInMs(1260))
        assertEquals(emptyList<String>(), sent(5000))
    }

    @Test
    fun `a PC that cannot make one is only told what there is`() {
        pads.connected(mapOf(7 to "xbox"))
        pads.onConfig(PcPadOffer(0, rumble = false))
        assertEquals(listOf(ga(0, "xbox")), sent())
        assertFalse(pads.state(7, pressedA))
        pads.connected(emptyMap())
        assertEquals(listOf("""{"t":"gx","i":0}"""), sent())
    }

    @Test
    fun `nothing stays pressed when the PC stops taking them, nor comes back with the next offer`() {
        pads.onConfig(on)
        pads.connected(mapOf(7 to "xbox"))
        pads.state(7, pressedA)
        sent()
        pads.onConfig(null)
        assertEquals(listOf(g(0)), sent())
        assertFalse(pads.state(7, pressedA))
        pads.onConfig(on)
        assertEquals(listOf(ga(0, "xbox"), g(0)), sent())
    }

    @Test
    fun `a release not yet sent is not lost with the offer`() {
        pads.onConfig(on)
        pads.connected(mapOf(7 to "xbox"))
        pads.state(7, pressedA)
        sent()
        pads.state(7, PcPadState.REST)
        pads.onConfig(null)
        assertEquals(listOf(g(0)), sent())
    }

    @Test
    fun `one that left just before a new offer is still reported`() {
        pads.onConfig(on)
        pads.connected(mapOf(7 to "xbox"))
        sent()
        pads.connected(emptyMap())
        pads.onConfig(PcPadOffer(2, rumble = true))
        assertEquals(listOf("""{"t":"gx","i":0}"""), sent())
    }

    @Test
    fun `a new session starts from nothing`() {
        pads.onConfig(on)
        pads.connected(mapOf(7 to "xbox"))
        pads.state(7, pressedA)
        pads.discard()
        assertEquals(emptyList<String>(), sent(5000))
        assertNull(pads.dueInMs(5000))
        pads.onConfig(on)
        assertEquals(listOf(ga(0, "xbox"), g(0, b = 4096)), sent())
    }

    /** Or B would be Back, and end the cast that is about to return. */
    @Test
    fun `while the link is restored the controller stays the game's`() {
        pads.connected(mapOf(7 to "xbox"))
        assertFalse(pads.state(7, pressedA))
        pads.onConfig(on)
        pads.discard()
        sent()
        assertTrue(pads.state(7, pressedA))
        assertTrue(pads.state(7, PcPadState.REST))
        assertEquals(emptyList<String>(), sent())
    }

    @Test
    fun `only as many as the PC takes`() {
        pads.connected(mapOf(7 to "xbox", 9 to "generic"))
        pads.onConfig(PcPadOffer(1, rumble = false))
        assertEquals(listOf(ga(0, "xbox"), g(0)), sent())
        assertFalse(pads.state(9, pressedA))
    }

    @Test
    fun `a stalled link keeps the newest state of each`() {
        pads.onConfig(on)
        pads.connected(mapOf(7 to "xbox", 9 to "generic"))
        pads.state(9, pressedA)
        repeat(1000) { pads.state(7, PcPadState(buttons = 1 + it % 2)) }
        val out = sent()
        assertTrue(out.size <= 260)
        assertEquals(g(0, b = 2), out.last())
        assertTrue(g(1, b = 4096) in out)
    }

    @Test
    fun `motors go to the device behind the number`() {
        val heard = ArrayList<List<Int>>()
        pads.onRumble = { device, low, high -> heard += listOf(device, low, high) }
        pads.connected(mapOf(7 to "xbox", 9 to "generic"))
        pads.rumble(1, 0, 255)
        pads.rumble(3, 9, 9)
        assertEquals(listOf(listOf(9, 0, 255)), heard)
    }

    @Test
    fun `offers and rumble of another shape are nothing`() {
        fun offer(json: String) = PcPadOffer.parse(JSONObject("""{"pads":$json}""").opt("pads"))
        assertEquals(on, offer("""{"max":4,"rumble":true}"""))
        assertEquals(PcPadOffer(0, false), offer("""{"max":0}"""))
        for (junk in listOf("null", "true", "4", """{"max":"4"}""", """{"rumble":true}""", """{"max":-1}""")) {
            assertNull(junk, offer(junk))
        }
        assertEquals(
            PcControlMessage.PadRumble(0, 0, 255),
            PcLinkProtocol.parseControlLine("""{"type":"pad_rumble","i":0,"lo":0,"hi":255}""")
        )
        assertEquals(
            PcControlMessage.Unknown,
            PcLinkProtocol.parseControlLine("""{"type":"pad_rumble","i":0,"lo":0,"hi":256}""")
        )
    }

    @Test
    fun `full deflection reaches both ends`() {
        assertEquals(listOf(-32768, 0, 32767), listOf(-1f, 0f, 1f).map(PcPadState::stick))
        assertEquals(listOf(0, 128, 255), listOf(0f, .5f, 1f).map(PcPadState::trigger))
    }

    @Test
    fun `kinds by maker and model`() {
        assertEquals("xbox360", PcPadKind.of(0x045e, 0x028e))
        assertEquals("xbox", PcPadKind.of(0x045e, 0x0b13))
        assertEquals("dualsense", PcPadKind.of(0x054c, 0x0ce6))
        assertEquals("generic", PcPadKind.of(0x2dc8, 0x6101))
    }
}
