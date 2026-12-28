package com.teleteh.xplayer2.ui.util

import com.teleteh.xplayer2.ui.util.DisplayUtils.Candidate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Which external display the film goes to ([DisplayUtils.pickExternal]). */
class DisplayPickTest {

    @Test
    fun `a switched-off back screen does not take the film from glasses in 2D`() {
        // Xiaomi 18 Pro with XREAL Air 2 Pro in 2D: the rear screen is listed first, and is off.
        val picked = DisplayUtils.pickExternal(
            listOf(Candidate(1, 912, 596, on = false), Candidate(2, 1920, 1080, on = true))
        )
        assertEquals(2, picked)
    }

    @Test
    fun `glasses in 3D win over anything else`() {
        val picked = DisplayUtils.pickExternal(
            listOf(Candidate(1, 2560, 1440, on = true), Candidate(2, 3840, 1080, on = true))
        )
        assertEquals(2, picked)
    }

    @Test
    fun `with two ordinary screens on, the larger one is chosen`() {
        val picked = DisplayUtils.pickExternal(
            listOf(Candidate(1, 912, 596, on = true), Candidate(2, 1920, 1080, on = true))
        )
        assertEquals(2, picked)
    }

    @Test
    fun `nothing usable means no external display`() {
        assertNull(DisplayUtils.pickExternal(listOf(Candidate(1, 912, 596, on = false))))
        assertNull(DisplayUtils.pickExternal(emptyList()))
    }

    @Test
    fun `a lit back screen with no glasses attached is not somewhere to send the film`() {
        // Xiaomi 18 Pro, nothing plugged in, rear screen showing its clock.
        assertNull(DisplayUtils.pickExternal(listOf(Candidate(1, 912, 596, on = true, builtIn = true))))
    }

    @Test
    fun `glasses still win when the back screen is lit too`() {
        val picked = DisplayUtils.pickExternal(
            listOf(Candidate(1, 912, 596, on = true, builtIn = true), Candidate(2, 1920, 1080, on = true))
        )
        assertEquals(2, picked)
    }

    @Test
    fun `a built-in panel is known by the system's name for one`() {
        assertEquals(true, DisplayUtils.isBuiltInName("Built-in Screen", null))
        assertEquals(true, DisplayUtils.isBuiltInName("Dahili Ekran", "Dahili Ekran"))
        assertEquals(true, DisplayUtils.isBuiltInName("built-in screen", "Dahili Ekran"))
        assertEquals(false, DisplayUtils.isBuiltInName("Air 2 Pro", "Dahili Ekran"))
        assertEquals(false, DisplayUtils.isBuiltInName("UNIGRAF TE", null))
        assertEquals(false, DisplayUtils.isBuiltInName(null, null))
    }

    private val television = Candidate(1, 3840, 2160, on = true)
    private val wideMonitor = Candidate(1, 5120, 1440, on = true)
    private val flatGlasses = Candidate(2, 1920, 1080, on = true)

    @Test
    fun `glasses plugged in beside a larger screen take the film`() {
        assertEquals(1, DisplayUtils.pickExternal(listOf(television)))
        assertEquals(2, DisplayUtils.pickExternal(listOf(television, flatGlasses.copy(glasses = true))))
        assertEquals(2, DisplayUtils.pickExternal(listOf(wideMonitor, flatGlasses.copy(glasses = true))))
        // Dark glasses take nothing.
        assertEquals(1, DisplayUtils.pickExternal(listOf(television, flatGlasses.copy(glasses = true, on = false))))
    }

    @Test
    fun `glasses are known by their name or their maker`() {
        assertEquals(true, DisplayUtils.isGlassesName("Air 2 Pro", "MRG"))
        assertEquals(true, DisplayUtils.isGlassesName("nreal air", null))
        assertEquals(true, DisplayUtils.isGlassesName("VITURE Pro", "XYZ"))
        assertEquals("RayNeo GT and GT Max", true, DisplayUtils.isGlassesName("SmartGlasses", null))
        assertEquals(false, DisplayUtils.isGlassesName("SAMSUNG", "SAM"))
        assertEquals(false, DisplayUtils.isGlassesName(null, null))
    }

    @Test
    fun `nameless glasses on USB are the one screen of their size`() {
        val found = DisplayUtils.withGlassesFound(listOf(television, flatGlasses), glassesOnUsb = true)
        assertEquals(2, DisplayUtils.pickExternal(found))
        val without = DisplayUtils.withGlassesFound(listOf(television, flatGlasses), glassesOnUsb = false)
        assertEquals(1, DisplayUtils.pickExternal(without))
        val two = listOf(flatGlasses, Candidate(3, 1920, 1080, on = true))
        assertEquals(two, DisplayUtils.withGlassesFound(two, glassesOnUsb = true))
    }

    @Test
    fun `glasses whose EDID address says built in are still glasses`() {
        // Galaxy S20 FE with RayNeo: Android reports "built in" for an HDMI address 0.x.x.x.
        assertEquals(false, DisplayUtils.isBuiltInBySigns(sinkBuiltIn = true, nameBuiltIn = false, looksLikeGlasses = true))
    }

    @Test
    fun `a rear screen that says built in stays built in`() {
        assertEquals(true, DisplayUtils.isBuiltInBySigns(sinkBuiltIn = true, nameBuiltIn = false, looksLikeGlasses = false))
    }

    @Test
    fun `the system's name for a built-in panel settles it whatever the size`() {
        assertEquals(true, DisplayUtils.isBuiltInBySigns(sinkBuiltIn = false, nameBuiltIn = true, looksLikeGlasses = true))
        assertEquals(false, DisplayUtils.isBuiltInBySigns(sinkBuiltIn = false, nameBuiltIn = false, looksLikeGlasses = false))
    }

    @Test
    fun `glasses sizes are wide, in 2D and in 3D`() {
        assertEquals(true, DisplayUtils.hasGlassesSize(1920, 1080))
        assertEquals(true, DisplayUtils.hasGlassesSize(3840, 1080))
        assertEquals(true, DisplayUtils.hasGlassesSize(1920, 1200))
        assertEquals(false, DisplayUtils.hasGlassesSize(1080, 1920))
        assertEquals(false, DisplayUtils.hasGlassesSize(1080, 2400))
        assertEquals(false, DisplayUtils.hasGlassesSize(0, 0))
    }
}
