package com.teleteh.xplayer2.ui.pclink

import com.teleteh.xplayer2.data.network.PcInputEvent
import com.teleteh.xplayer2.data.network.PcLinkInputProtocol
import com.teleteh.xplayer2.data.network.PcLinkInputSender
import com.teleteh.xplayer2.data.network.PcPadState
import com.teleteh.xplayer2.data.network.PcPadTouch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PcPadMouseTest {
    private var now = 0L
    private val due = ArrayList<Pair<Long, () -> Unit>>()
    private val game = ArrayList<Any>()
    private val modes = ArrayList<Boolean>()
    private val sender = PcLinkInputSender(PcLinkInputProtocol.CLIENT_OFFER) {}
    private val mouse = PcPadMouse(
        object : PcPadMouse.Game {
            private val mice = HashSet<Int>()
            override fun isMouse(device: Int) = device in mice
            override fun setMouse(device: Int, isMouse: Boolean) { if (isMouse) mice += device else mice -= device }
            override fun state(device: Int, state: PcPadState) { game += state }
            override fun touch(device: Int, touch: PcPadTouch) { game += touch }
        }, { modes += it }, { now }, { delay, action -> due += (now + delay) to action }
    ).also { it.setPointer(sender, 1920, 1080, isOnly = false) }

    private val start = PcPadState(buttons = PcPadState.START)
    private val a = PcPadState(buttons = PcPadState.A)

    private fun pass(ms: Long) {
        val until = now + ms
        while (true) {
            val next = due.filter { it.first <= until }.minByOrNull { it.first } ?: break
            due.remove(next)
            now = next.first
            next.second()
        }
        now = until
    }

    private fun toGame(): List<Any> = game.toList().also { game.clear() }
    private fun toPc(): List<PcInputEvent> = sender.drain().orEmpty()

    private fun hold() {
        mouse.update(1, start)
        pass(1000)
        mouse.update(1, PcPadState.REST)
        toGame()
        toPc()
    }

    @Test
    fun `a short press of Options reaches the game when it ends`() {
        mouse.update(1, start)
        pass(300)
        assertEquals(listOf<Any>(PcPadState.REST), toGame())
        mouse.update(1, PcPadState.REST)
        assertEquals(listOf<Any>(start, PcPadState.REST), toGame())
        pass(2000)
        assertEquals(emptyList<Boolean>(), modes)
    }

    @Test
    fun `with another button Options is the game's`() {
        val both = PcPadState(buttons = PcPadState.START or PcPadState.A)
        mouse.update(1, start)
        mouse.update(1, both)
        assertEquals(both, toGame().last())
        pass(2000)
        assertEquals(emptyList<Boolean>(), modes)
    }

    @Test
    fun `held for a second it changes the mode, and holding on does nothing more`() {
        mouse.update(1, start)
        pass(5000)
        assertEquals(listOf(true), modes)
        assertTrue(mouse.isMouse(1))
        mouse.update(1, PcPadState.REST)
        assertFalse(start in toGame())
        mouse.update(1, start)
        pass(1000)
        mouse.update(1, PcPadState.REST)
        assertEquals(listOf(true, false), modes)
        assertFalse(start in toGame())
        mouse.update(1, a)
        assertEquals(listOf<Any>(a), toGame())
    }

    @Test
    fun `buttons are those of a mouse, and the game hears none`() {
        hold()
        mouse.update(1, a)
        mouse.update(1, PcPadState(buttons = PcPadState.A or PcPadState.TOUCHPAD))
        mouse.update(1, PcPadState(buttons = PcPadState.TOUCHPAD or PcPadState.B))
        mouse.update(1, PcPadState(buttons = PcPadState.UP))
        assertEquals(
            listOf(
                PcInputEvent.Button(0, true), PcInputEvent.Button(1, true), PcInputEvent.Button(0, false),
                PcInputEvent.Button(1, false), PcInputEvent.Key(0x52, true)
            ), toPc()
        )
        assertEquals(emptyList<Any>(), toGame())
        mouse.rest(1)
        assertEquals(listOf(PcInputEvent.Key(0x52, false)), toPc())
        assertTrue(mouse.isMouse(1))
    }

    @Test
    fun `the triggers click, once for each pull`() {
        hold()
        for (pull in listOf(60, 99, 100, 50, 99, 200, 49, 99)) mouse.update(1, PcPadState(rightTrigger = pull))
        assertEquals(listOf(PcInputEvent.Button(0, true), PcInputEvent.Button(0, false)), toPc())
        mouse.update(1, PcPadState(leftTrigger = 255))
        // Both ways to click at once are one press.
        mouse.update(1, PcPadState(leftTrigger = 255, buttons = PcPadState.B))
        mouse.update(1, PcPadState(buttons = PcPadState.B))
        assertEquals(listOf(PcInputEvent.Button(1, true)), toPc())
        mouse.rest(1)
        assertEquals(listOf(PcInputEvent.Button(1, false)), toPc())
        assertEquals(emptyList<Any>(), toGame().filter { it is PcPadState && it != PcPadState.REST })
    }

    @Test
    fun `a trigger held while the PC gets its controller is not the game's`() {
        mouse.setPointer(sender, 1920, 1080, isOnly = true)
        mouse.update(1, PcPadState(rightTrigger = 255))
        toGame()
        mouse.setPointer(sender, 1920, 1080, isOnly = false)
        mouse.update(1, PcPadState(rightTrigger = 200, leftX = 9))
        assertEquals(listOf(PcPadState.REST, PcPadState(leftX = 9)), toGame().filterIsInstance<PcPadState>())
        mouse.update(1, PcPadState.REST)
        mouse.update(1, PcPadState(rightTrigger = 200))
        assertEquals(PcPadState(rightTrigger = 200), toGame().last())
    }

    @Test
    fun `with a pulled trigger Options is the game's`() {
        mouse.update(1, PcPadState(rightTrigger = 255))
        toGame()
        val both = PcPadState(buttons = PcPadState.START, rightTrigger = 255)
        mouse.update(1, both)
        pass(1500)
        assertEquals(listOf<Any>(both), toGame())
        assertEquals(emptyList<Boolean>(), modes)
    }

    @Test
    fun `Options left over from a press of two buttons is no long press`() {
        hold()
        mouse.update(1, PcPadState(buttons = PcPadState.A or PcPadState.START))
        mouse.update(1, start)
        pass(3000)
        assertEquals(listOf(true), modes)
    }

    @Test
    fun `a finger that lay there before the switch is not the game's`() {
        hold()
        mouse.touch(1, PcPadTouch(PcPadTouch.Finger(100, 100)))
        mouse.update(1, start)
        pass(1000)
        toGame()
        mouse.touch(1, PcPadTouch(PcPadTouch.Finger(200, 100)))
        assertEquals(emptyList<Any>(), toGame())
        mouse.touch(1, PcPadTouch.NONE)
        val new = PcPadTouch(PcPadTouch.Finger(5, 5))
        mouse.touch(1, new)
        assertEquals(new, toGame().last())
    }

    @Test
    fun `the stick moves the pointer evenly and up is up`() {
        hold()
        mouse.update(1, PcPadState(leftX = 32767))
        pass(1000)
        val right = toPc().filterIsInstance<PcInputEvent.Move>()
        assertEquals(.8 * 65536, right.sumOf { it.dx }.toDouble(), 1000.0)
        assertEquals(0, right.sumOf { it.dy })
        mouse.update(1, PcPadState(leftY = 32767))
        pass(500)
        assertEquals(-.4 * 65536 * 16 / 9, toPc().filterIsInstance<PcInputEvent.Move>().sumOf { it.dy }.toDouble(), 1500.0)
        mouse.update(1, PcPadState(leftX = 3000))   // in the dead zone
        pass(1000)
        toPc()
        assertEquals(0, due.size)
    }

    @Test
    fun `the right stick is the wheel`() {
        hold()
        mouse.update(1, PcPadState(rightY = 32767))
        pass(1000)
        assertEquals(14.0 * 120, toPc().filterIsInstance<PcInputEvent.Wheel>().sumOf { it.dy }.toDouble(), 30.0)
    }

    @Test
    fun `a finger moves the pointer, a new one does not make it jump`() {
        hold()
        mouse.touch(1, PcPadTouch(PcPadTouch.Finger(0, 0)))
        mouse.touch(1, PcPadTouch(PcPadTouch.Finger(6554, 0)))
        mouse.touch(1, PcPadTouch.NONE)
        mouse.touch(1, PcPadTouch(PcPadTouch.Finger(60000, 60000)))
        assertEquals(3932.0, toPc().filterIsInstance<PcInputEvent.Move>().sumOf { it.dx }.toDouble(), 2.0)
    }

    @Test
    fun `without a controller on the PC it is a mouse by itself`() {
        mouse.setPointer(sender, 1920, 1080, isOnly = true)
        mouse.update(1, a)
        assertTrue(mouse.isMouse(1))
        assertEquals(listOf(PcInputEvent.Button(0, true)), toPc())
        mouse.setPointer(sender, 1920, 1080, isOnly = false)
        assertEquals(listOf(PcInputEvent.Button(0, false)), toPc())
        assertFalse(mouse.isMouse(1))
        toGame()
        mouse.update(1, a)
        assertEquals(listOf<Any>(PcPadState.REST), toGame())
    }

    @Test
    fun `when the link goes, Options is a held button again`() {
        mouse.update(1, start)
        mouse.setPointer(null, 0, 0, isOnly = false)
        toGame()
        pass(1000)
        assertEquals(listOf<Any>(start), toGame())
        assertEquals(emptyList<Boolean>(), modes)
    }

    @Test
    fun `fingers keep their places`() {
        val fingers = PadFingers()
        val one = PcPadTouch.Finger(1, 1)
        val two = PcPadTouch.Finger(2, 2)
        assertEquals(PcPadTouch(one), fingers.read(mapOf(4 to one)))
        assertEquals(PcPadTouch(one, two), fingers.read(mapOf(4 to one, 5 to two)))
        assertEquals(PcPadTouch(null, two), fingers.read(mapOf(5 to two)))
        assertEquals(PcPadTouch(one, two), fingers.read(mapOf(5 to two, 6 to one)))
        assertEquals(listOf(0, 65535, 32768), listOf(0f, 1919f, 959.5f).map { PadFingers.place(it, 0f, 1919f) })
    }

    @Test
    fun `a weak rumble is lifted`() {
        assertEquals(listOf(0, 115, 255), listOf(0, 1, 255).map(PcLinkGamepads::amplitude))
    }
}
