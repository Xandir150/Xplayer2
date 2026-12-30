package com.teleteh.xplayer2.data.depth

import android.app.ApplicationExitInfo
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
    fun `a load cut short by no failure is not counted, and does not hide a crash before it`() {
        val loading = GpuGuard(probing = true)
        assertEquals(loading, loading.next("A", harmless = true))
        val cut = loading.next("A").next("A", harmless = true)
        assertFalse(cut.banned)
        assertTrue(cut.next("A").banned)
    }

    @Test
    fun `after a ban, a new system or GPU library gets one try, and one failure bans again`() {
        val retry = GpuGuard(bannedOn = "A").next("B")
        assertEquals(GpuGuard(probing = true, unfinished = 1), retry)
        assertTrue(retry.next("B").banned)
        assertFalse(retry.next("B", harmless = true).banned)
    }

    @Test
    fun `only an exit that a driver can cause is a failure`() {
        for (reason in listOf(
            ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE,
            ApplicationExitInfo.REASON_ANR, ApplicationExitInfo.REASON_LOW_MEMORY,
            ApplicationExitInfo.REASON_SIGNALED, ApplicationExitInfo.REASON_UNKNOWN,
        )) assertTrue("$reason", GpuGuard.isFailure(reason))
        for (reason in listOf(
            ApplicationExitInfo.REASON_USER_REQUESTED, ApplicationExitInfo.REASON_USER_STOPPED,
            ApplicationExitInfo.REASON_PACKAGE_UPDATED, ApplicationExitInfo.REASON_PACKAGE_STATE_CHANGE,
            ApplicationExitInfo.REASON_PERMISSION_CHANGE, ApplicationExitInfo.REASON_FREEZER,
        )) assertFalse("$reason", GpuGuard.isFailure(reason))
        assertTrue("Android 10 does not say", GpuGuard.isFailure(null))
    }
}
