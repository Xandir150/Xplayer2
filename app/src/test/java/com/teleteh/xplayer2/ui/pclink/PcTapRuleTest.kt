package com.teleteh.xplayer2.ui.pclink

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PcTapRuleTest {

    private val rule = PcTapRule(longPressTimeoutMs = 400)

    @Test
    fun `any release before the long press is a tap`() {
        rule.down()
        assertTrue(rule.isTap(maxPointers = 1, heldMs = 40))
        // The gap this rule closes: past the tap timeout, short of the long press.
        assertTrue(rule.isTap(maxPointers = 1, heldMs = 250))
        // The long press is late on a busy main thread. It did not fire, so this is still a tap.
        assertTrue(rule.isTap(maxPointers = 1, heldMs = 410))
    }

    @Test
    fun `no tap after a move or a long press`() {
        rule.down()
        rule.rejectTap()
        assertFalse(rule.isTap(maxPointers = 1, heldMs = 50))
    }

    @Test
    fun `a rejected gesture does not affect the next one`() {
        rule.down()
        rule.rejectTap()
        rule.down()
        assertTrue(rule.isTap(maxPointers = 1, heldMs = 50))
    }

    @Test
    fun `no tap without a finger down first`() {
        assertFalse(rule.isTap(maxPointers = 1, heldMs = 10))
    }

    @Test
    fun `two fingers have no long press, so time ends their tap`() {
        rule.down()
        assertTrue(rule.isTap(maxPointers = 2, heldMs = 250))
        assertFalse(rule.isTap(maxPointers = 2, heldMs = 400))
    }
}
