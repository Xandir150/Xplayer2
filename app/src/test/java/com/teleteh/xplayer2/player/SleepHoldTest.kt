package com.teleteh.xplayer2.player

import com.teleteh.xplayer2.player.SleepHold.Companion.PANEL_WAKE_MS
import com.teleteh.xplayer2.player.SleepHold.Companion.SHORT_SLEEP_MS
import com.teleteh.xplayer2.player.SleepHold.Verdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SleepHoldTest {
    private val hold = SleepHold()

    @Test
    fun `glasses taken off with the phone awake are no sleep`() {
        assertEquals(Verdict.NONE, hold.judge(awake = true, panelOn = false, nowMs = 0))
        assertFalse(hold.isHolding)
    }

    @Test
    fun `a film waits for the phone and goes on with the glasses`() {
        assertEquals(Verdict.HOLD, hold.judge(awake = false, panelOn = false, nowMs = 0))
        assertEquals(Verdict.HOLD, hold.judge(awake = false, panelOn = false, nowMs = 60_000))
        assertTrue(hold.isHolding)
        assertEquals(Verdict.WAIT, hold.judge(awake = true, panelOn = false, nowMs = 60_100))
        assertEquals(Verdict.BACK, hold.judge(awake = true, panelOn = true, nowMs = 61_000))
        assertFalse(hold.isHolding)
        assertEquals(Verdict.NONE, hold.judge(awake = true, panelOn = true, nowMs = 61_100))
    }

    @Test
    fun `glasses unplugged in sleep end the film after the phone is awake`() {
        hold.judge(awake = false, panelOn = false, nowMs = 0)
        assertEquals(Verdict.WAIT, hold.judge(awake = true, panelOn = false, nowMs = 5_000))
        assertEquals(Verdict.WAIT, hold.judge(awake = true, panelOn = false, nowMs = 5_000 + PANEL_WAKE_MS - 1))
        assertEquals(Verdict.NONE, hold.judge(awake = true, panelOn = false, nowMs = 5_000 + PANEL_WAKE_MS))
        assertFalse(hold.isHolding)
    }

    @Test
    fun `a second sleep before the glasses are on starts their time anew`() {
        hold.judge(awake = false, panelOn = false, nowMs = 0)
        hold.judge(awake = true, panelOn = false, nowMs = 1_000)
        assertEquals(Verdict.HOLD, hold.judge(awake = false, panelOn = false, nowMs = 2_000))
        assertEquals(Verdict.WAIT, hold.judge(awake = true, panelOn = false, nowMs = 1_000 + PANEL_WAKE_MS))
    }

    @Test
    fun `after a long sleep the film stays paused`() {
        hold.judge(awake = false, panelOn = false, nowMs = 0)
        assertEquals(Verdict.BACK_LATE, hold.judge(awake = true, panelOn = true, nowMs = SHORT_SLEEP_MS + 1))
    }
}
