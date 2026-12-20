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
}
