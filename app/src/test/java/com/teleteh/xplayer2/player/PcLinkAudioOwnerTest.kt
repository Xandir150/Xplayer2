package com.teleteh.xplayer2.player

import org.junit.Assert.*
import org.junit.Test

class PcLinkAudioOwnerTest {
    private class Fake(val format: Int) {
        var releases = 0
        var onRelease: (() -> Unit)? = null
        fun release() { releases++; onRelease?.invoke() }
    }

    @Test
    fun oldErrorDoesNotRetireReplacementEvenWithSameFormat() {
        val slot = PcLinkAudioOwner<Fake> { it.release() }
        val old = Fake(1)
        val replacement = Fake(1)
        slot.replace(old)
        slot.replace(replacement)
        assertFalse(slot.releaseIfCurrent(old))
        assertSame(replacement, slot.current)
        assertEquals(1, old.releases)
        assertEquals(0, replacement.releases)
    }

    @Test
    fun currentErrorRetiresExactlyOnceIncludingReentrantReleaseCallback() {
        val slot = PcLinkAudioOwner<Fake> { it.release() }
        val player = Fake(1)
        slot.replace(player)
        player.onRelease = {
            assertNull(slot.current)
            assertFalse(slot.releaseIfCurrent(player))
        }
        assertTrue(slot.releaseIfCurrent(player))
        assertFalse(slot.releaseIfCurrent(player))
        assertEquals(1, player.releases)
        assertNull(slot.current)
    }

    @Test
    fun teardownAndReconnectRejectRetiredError() {
        val slot = PcLinkAudioOwner<Fake> { it.release() }
        val old = Fake(1)
        slot.replace(old)
        slot.replace(null)
        slot.replace(null)
        assertFalse(slot.releaseIfCurrent(old))
        val replacement = Fake(2)
        slot.replace(replacement)
        assertFalse(slot.releaseIfCurrent(old))
        assertSame(replacement, slot.current)
        assertEquals(1, old.releases)
    }
}
