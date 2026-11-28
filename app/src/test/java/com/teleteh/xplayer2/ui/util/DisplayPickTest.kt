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
}
