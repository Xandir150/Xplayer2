package com.teleteh.xplayer2.data.depth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GpuGuardTest {

    @Test
    fun `one load that did not finish is not a ban, two in a row are`() {
        val first = GpuGuard().next("A")
        assertEquals(GpuGuard(probing = true), first)
        val second = first.next("A")
        assertFalse(second.banned)
        val third = second.next("A")
        assertTrue(third.banned)
        assertFalse(third.probing)
        assertEquals("the ban holds", third, third.next("A"))
    }

    @Test
    fun `an app closed by the user is not counted, and does not hide a crash before it`() {
        val loading = GpuGuard(probing = true)
        assertEquals(loading, loading.next("A", closedByUser = true))
        val closed = loading.next("A").next("A", closedByUser = true)
        assertFalse(closed.banned)
        assertTrue(closed.next("A").banned)
    }

    @Test
    fun `a system update lifts a ban`() {
        assertEquals(GpuGuard(probing = true), GpuGuard(bannedOn = "A").next("B"))
    }
}
