package com.teleteh.xplayer2.data.glasses

import android.view.Display
import com.teleteh.xplayer2.data.glasses.GlassesPresence.Output
import com.teleteh.xplayer2.data.glasses.GlassesPresence.OwnScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The rule PC Link refuses to start without.
 *
 * Two things have gone wrong here before and both are pinned below: assuming a pair of glasses is
 * recognisable by its USB id (plenty are not — a newer model, a plain DisplayPort dongle), and
 * assuming the glasses' panel is the ultra-wide one (in 2D it is an ordinary 1920x1080 display,
 * which is exactly the shape of the bug that kept reaching users).
 */
class GlassesPresenceTest {

    private fun panel(
        displayId: Int = 1,
        flags: Int = 0,
        state: Int = Display.STATE_ON
    ) = GlassesPresence.Panel(displayId, flags, state)

    @Test
    fun `a known pair over USB is enough on its own`() {
        // No external display yet: DisplayPort can take a moment to come up after the HID device
        // enumerates, and the answer must not be "no glasses" in that window.
        assertTrue(GlassesPresence.present(hidAttached = true, panels = emptyList()))
    }

    @Test
    fun `an external panel is enough on its own`() {
        // The case the HID list cannot cover: a vendor or model that is not on it, or a plain
        // USB-C DisplayPort dongle.
        assertTrue(GlassesPresence.present(hidAttached = false, panels = listOf(panel())))
    }

    @Test
    fun `an ordinary 1080p panel counts — glasses in 2D are exactly that`() {
        // Nothing in the rule looks at shape. A pair of glasses in 2D mode presents a plain
        // 1920x1080 external display, and the ultra-wide test used elsewhere would reject it.
        assertTrue(GlassesPresence.present(hidAttached = false, panels = listOf(panel(displayId = 7))))
    }

    @Test
    fun `the phone's own screen is not a second screen`() {
        assertFalse(
            GlassesPresence.present(
                hidAttached = false,
                panels = listOf(panel(displayId = Display.DEFAULT_DISPLAY))
            )
        )
    }

    @Test
    fun `a panel that has powered down is not a panel`() {
        // Glasses on a table with the proximity sensor tripped: the display is still enumerated,
        // but there is nobody it can show anything to.
        assertFalse(
            GlassesPresence.present(
                hidAttached = false,
                panels = listOf(panel(state = Display.STATE_OFF))
            )
        )
    }

    @Test
    fun `a private virtual display is not a screen in the room`() {
        // A screen recorder's surface, or a test harness's virtual display. Nobody is wearing it.
        assertFalse(
            GlassesPresence.present(
                hidAttached = false,
                panels = listOf(panel(flags = Display.FLAG_PRIVATE))
            )
        )
    }

    @Test
    fun `one real panel among unusable ones is still a yes`() {
        assertTrue(
            GlassesPresence.present(
                hidAttached = false,
                panels = listOf(
                    panel(displayId = Display.DEFAULT_DISPLAY),
                    panel(displayId = 3, state = Display.STATE_OFF),
                    panel(displayId = 4, flags = Display.FLAG_PRIVATE),
                    panel(displayId = 5)
                )
            )
        )
    }

    @Test
    fun `nothing attached is a no`() {
        assertFalse(GlassesPresence.present(hidAttached = false, panels = emptyList()))
        assertFalse(
            GlassesPresence.present(
                hidAttached = false,
                panels = listOf(panel(displayId = Display.DEFAULT_DISPLAY))
            )
        )
    }

    private val main = panel(displayId = Display.DEFAULT_DISPLAY)

    private fun output(
        own: OwnScreen, television: Boolean = false, confirmed: Boolean = false,
        hid: Boolean = false, panels: List<GlassesPresence.Panel> = listOf(main)
    ) = GlassesPresence.pcLinkOutput(hid, panels, television, own, confirmed)

    @Test
    fun `a TV with no HID can use a live primary screen automatically only in SBS`() {
        assertEquals(Output.PRIMARY, output(OwnScreen.ULTRA_WIDE, television = true))
        for (own in listOf(OwnScreen.LYING, OwnScreen.UPRIGHT)) {
            assertEquals(Output.ASK_PRIMARY, output(own, television = true))
            assertEquals(Output.PRIMARY, output(own, television = true, confirmed = true))
        }
        assertEquals(Output.HID, output(OwnScreen.LYING, television = true, hid = true))
        assertEquals(Output.EXTERNAL, output(OwnScreen.ULTRA_WIDE, television = true, hid = true, panels = listOf(main, panel())))
    }

    @Test
    fun `glasses as the only screen of a device that is no TV are accepted in 3D and offered in 2D`() {
        assertEquals(Output.PRIMARY, output(OwnScreen.ULTRA_WIDE))
        assertEquals(Output.OFFER_PRIMARY, output(OwnScreen.LYING))
        assertEquals(Output.PRIMARY, output(OwnScreen.LYING, confirmed = true))
    }

    @Test
    fun `the offer is not made while there is another screen, even one that sleeps`() {
        val asleep = panel(state = Display.STATE_OFF)
        assertEquals(Output.NONE, output(OwnScreen.LYING, panels = listOf(main, asleep)))
        assertEquals("a recorder's is no screen", Output.OFFER_PRIMARY,
            output(OwnScreen.LYING, panels = listOf(main, panel(flags = Display.FLAG_PRIVATE))))
    }

    @Test
    fun `an ordinary phone is never offered its own screen`() {
        assertEquals(Output.NONE, output(OwnScreen.UPRIGHT))
        assertEquals("nor by an old answer", Output.NONE, output(OwnScreen.UPRIGHT, confirmed = true))
        assertEquals("the test phone", OwnScreen.UPRIGHT, GlassesPresence.ownScreen(1440, 3088))
        assertEquals("a tall one", OwnScreen.UPRIGHT, GlassesPresence.ownScreen(1080, 2520))
        assertEquals("unfolded", OwnScreen.UPRIGHT, GlassesPresence.ownScreen(2208, 1840))
        assertEquals("unfolded twice", OwnScreen.UPRIGHT, GlassesPresence.ownScreen(2160, 1584))
        assertEquals("unknown", OwnScreen.UPRIGHT, GlassesPresence.ownScreen(0, 0))
    }

    @Test
    fun `what glasses report as a main screen`() {
        assertEquals(OwnScreen.LYING, GlassesPresence.ownScreen(1920, 1080))
        assertEquals(OwnScreen.LYING, GlassesPresence.ownScreen(1920, 1200))
        assertEquals(OwnScreen.ULTRA_WIDE, GlassesPresence.ownScreen(3840, 1080))
        assertEquals(OwnScreen.ULTRA_WIDE, GlassesPresence.ownScreen(3840, 1200))
    }

    @Test
    fun `an inactive main screen is no output`() {
        for (screens in listOf(
            emptyList(),
            listOf(main.copy(state = Display.STATE_OFF)),
            listOf(main.copy(flags = Display.FLAG_PRIVATE))
        )) {
            assertEquals(Output.NONE, output(OwnScreen.ULTRA_WIDE, television = true, confirmed = true, panels = screens))
        }
    }

    @Test
    fun `a second screen of the phone itself is no pair of glasses`() {
        val rear = panel().copy(builtIn = true)
        assertFalse(GlassesPresence.present(hidAttached = false, panels = listOf(main, rear)))
        assertEquals(Output.NONE, output(OwnScreen.UPRIGHT, panels = listOf(main, rear)))
        assertEquals(Output.EXTERNAL, output(OwnScreen.UPRIGHT, panels = listOf(main, rear, panel(displayId = 3))))
    }
}
