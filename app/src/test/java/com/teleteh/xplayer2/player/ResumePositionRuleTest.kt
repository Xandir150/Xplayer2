package com.teleteh.xplayer2.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ResumePositionRuleTest {
    @Test
    fun `autosaved progress beats an older saved state`() {
        val newer = ResumePositionRule.recentIsNewer(savedAtMs = 1_000, recentAtMs = 2_000)
        assertTrue(newer)
        assertEquals(7_200_000L, ResumePositionRule.pick(60_000, -1, 7_200_000, newer))
    }

    @Test
    fun `saved state beats an older Recent entry`() {
        val newer = ResumePositionRule.recentIsNewer(savedAtMs = 2_000, recentAtMs = 1_000)
        assertFalse(newer)
        assertEquals(60_000L, ResumePositionRule.pick(60_000, -1, 5_000, newer))
    }

    @Test
    fun `a position measured by this instance is never overruled`() {
        assertFalse(ResumePositionRule.recentIsNewer(savedAtMs = null, recentAtMs = Long.MAX_VALUE))
    }

    @Test
    fun `a film finished after the save starts over`() {
        assertEquals(0L, ResumePositionRule.pick(60_000, -1, 0, recentIsNewer = true))
    }

    @Test
    fun `without a restored position the intent wins over Recent`() {
        assertEquals(0L, ResumePositionRule.pick(null, 0, 5_000, recentIsNewer = false))
        assertEquals(5_000L, ResumePositionRule.pick(null, -1, 5_000, recentIsNewer = false))
        assertEquals(0L, ResumePositionRule.pick(null, -1, null, recentIsNewer = false))
    }
}
