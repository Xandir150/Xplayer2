package com.teleteh.xplayer2.ui.network

import com.teleteh.xplayer2.data.network.SmbLoginRequired
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.fail
import org.junit.Test

class FolderNavigationTest {
    private val nav = FolderNavigation()
    private val root = SmbFolder("smb://nas/share/")
    private val a = SmbFolder(root.uri + "A/", root)
    private val b = SmbFolder(a.uri + "B/", a)
    private val noLogin: suspend (String) -> Boolean = { error("Unexpected login for $it") }

    @Test fun failedUpAndFailedChildKeepTheCompletePath() = runTest {
        nav.loadSmb(b, noLogin) { it }
        for (target in listOf(a, SmbFolder(b.uri + "C/", b))) {
            try {
                nav.loadSmb<String>(target, noLogin) { throw IOException("offline") }
                fail("Expected a failed read")
            } catch (_: IOException) {
                assertSame(b, nav.smb)
            }
        }
        assertEquals(a.uri, nav.loadSmb(nav.smb!!.parent!!, noLogin) { it })
        assertEquals(root.uri, nav.loadSmb(nav.smb!!.parent!!, noLogin) { it })
        assertNull(nav.smb!!.parent)
    }

    @Test fun dismissedLoginDoesNotPopAndRetryReadsTheSameParent() = runTest {
        nav.loadSmb(b, noLogin) { it }
        val denied = SmbLoginRequired("nas", IOException())
        assertNull(nav.loadSmb<String>(a, { false }) { throw denied })
        assertSame(b, nav.smb)
        var attempts = 0
        val rows = nav.loadSmb(a, { host -> host == "nas" }) { uri ->
            assertEquals(a.uri, uri)
            if (++attempts == 1) throw denied
            "listing"
        }
        assertEquals("listing", rows)
        assertEquals(2, attempts)
        assertSame(a, nav.smb)
        assertSame(root, nav.smb!!.parent)
    }

    @Test fun supersededBlockingReadCannotReplaceTheNewListing() = runTest {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        nav.navigate(this) {
            nav.loadSmb(b, noLogin) {
                started.complete(Unit)
                withContext(NonCancellable) { release.await() }
            }
            fail("Obsolete rows reached the UI")
        }
        started.await()
        val shown = CompletableDeferred<Unit>()
        nav.navigate(this) {
            nav.loadSmb(root, noLogin) { it }
            shown.complete(Unit)
        }
        shown.await()
        release.complete(Unit)
        testScheduler.advanceUntilIdle()
        assertSame(root, nav.smb)
        assertFalse(nav.loading)
    }

    @Test fun leavingTheShareSuppressesALateLoginPrompt() = runTest {
        nav.loadSmb(a, noLogin) { it }
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        nav.navigate(this) {
            nav.loadSmb<String>(b, noLogin) {
                started.complete(Unit)
                withContext(NonCancellable) { release.await() }
                throw SmbLoginRequired("nas", IOException())
            }
        }
        started.await()
        nav.reset()
        release.complete(Unit)
        testScheduler.advanceUntilIdle()
        assertNull(nav.smb)
        assertFalse(nav.loading)
    }
}
