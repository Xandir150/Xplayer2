package com.teleteh.xplayer2.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class XbxGuideTest {

    private fun show(
        selfManaged: Boolean = true,
        connected: Boolean = true,
        hidden: Boolean = false,
        device: String? = "/dev/bus/usb/001/005",
        shownFor: String? = null,
    ) = XbxGuide.shouldShowOnConnect(selfManaged, connected, hidden, device, shownFor)

    @Test
    fun `shows for self-managed glasses that just came in`() {
        assertTrue(show())
    }

    @Test
    fun `shows once per plug-in`() {
        assertFalse(show(shownFor = "/dev/bus/usb/001/005"))
        // A replug gets a new USB path: the guide comes up again.
        assertTrue(show(device = "/dev/bus/usb/001/006", shownFor = "/dev/bus/usb/001/005"))
    }

    @Test
    fun `never for other glasses, when hidden, or with nothing attached`() {
        assertFalse(show(selfManaged = false))
        assertFalse(show(connected = false))
        assertFalse(show(hidden = true))
        assertFalse(show(device = null))
    }
}
