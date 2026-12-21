package com.teleteh.xplayer2.data.network

import jcifs.smb.NtStatus
import jcifs.smb.SmbAuthException
import jcifs.smb.SmbException
import jcifs.util.transport.TransportException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketException
import java.net.UnknownHostException
import java.util.concurrent.Callable
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors

class SmbContextCacheTest {

    private class Context(val credentials: SmbCredentials)

    private var created = 0
    private val cache = SmbContextCache { credentials -> created++; Context(credentials) }

    private val alice = SmbCredentials("alice", "one")

    private fun contextFor(host: String, credentials: SmbCredentials = alice) =
        cache.use(host, credentials) { it }

    /** Runs a call that always fails with [error] and returns how many times it was tried. */
    private fun attemptsUntilFailure(error: Exception, host: String = "nas"): Int {
        var attempts = 0
        try {
            cache.use(host, alice) { attempts++; throw error }
        } catch (e: Exception) {
            assertSame(error, e)
            return attempts
        }
    }

    private fun lostConnection() = SmbException("send failed", TransportException(SocketException("reset")))

    /** The constructors are package-private in jcifs. */
    private fun refusedLogin(): SmbAuthException =
        SmbAuthException::class.java.getDeclaredConstructor(Int::class.javaPrimitiveType)
            .apply { isAccessible = true }
            .newInstance(NtStatus.NT_STATUS_LOGON_FAILURE)

    @Test
    fun oneContextPerHostWhateverTheCase() {
        val first = contextFor("nas")

        assertSame(first, contextFor("nas"))
        assertSame(first, contextFor("NAS"))
        assertNotSame(first, contextFor("other"))
        assertSame(first, contextFor("nas"))
    }

    @Test
    fun changedCredentialsReplaceTheContextOfThatHostOnly() {
        val nas = contextFor("nas")
        val other = contextFor("other")

        val changed = contextFor("nas", alice.copy(password = "two"))
        assertNotSame(nas, changed)
        assertEquals("two", changed.credentials.password)
        assertSame(other, contextFor("other"))
        // The old context is gone, not kept next to the new one.
        assertNotSame(nas, contextFor("nas"))
    }

    @Test
    fun domainIsPartOfTheKey() {
        assertNotSame(contextFor("nas"), contextFor("nas", alice.copy(domain = "HOME")))
    }

    @Test
    fun aStaleConnectionIsRetriedOnceOnAFreshContext() {
        val stale = contextFor("nas")

        val seen = ArrayList<Context>()
        val used = cache.use("nas", alice) {
            seen += it
            if (it === stale) throw lostConnection()
            it
        }
        assertEquals(listOf(stale, used), seen)
        assertSame("the working context stays", used, contextFor("nas"))
    }

    @Test
    fun aServerThatStaysAwayIsTriedTwiceAtMost() {
        contextFor("nas")

        assertEquals(2, attemptsUntilFailure(lostConnection()))
        assertEquals("a new context is not retried", 1, attemptsUntilFailure(lostConnection()))
    }

    @Test
    fun aRefusedLoginIsNotRetriedAndNotKept() {
        val before = contextFor("nas")

        assertEquals(1, attemptsUntilFailure(refusedLogin()))
        assertNotSame(before, contextFor("nas"))
    }

    @Test
    fun otherErrorsKeepTheContextAndAreNotRetried() {
        val before = contextFor("nas")

        assertEquals(1, attemptsUntilFailure(IOException("no such file")))
        assertSame(before, contextFor("nas"))
    }

    @Test
    fun aLateFailureDoesNotDropTheReplacement() {
        contextFor("nas")

        var replacement: Context? = null
        try {
            cache.use("nas", alice) {
                // Meanwhile another call logs in with new credentials.
                replacement = contextFor("nas", alice.copy(password = "two"))
                throw refusedLogin()
            }
            fail("the error must reach the caller")
        } catch (_: SmbAuthException) {
        }
        assertSame(replacement, contextFor("nas", alice.copy(password = "two")))
    }

    @Test
    fun parallelCallsShareOneContext() {
        val threads = 8
        val barrier = CyclicBarrier(threads)
        val pool = Executors.newFixedThreadPool(threads)
        try {
            val contexts = pool.invokeAll(List(threads) { Callable { barrier.await(); contextFor("nas") } }).map { it.get() }
            assertEquals(1, contexts.toSet().size)
            assertEquals(1, created)
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun failuresAreToldApart() {
        assertEquals(SmbFailure.CONNECTION, smbFailureOf(lostConnection()))
        assertEquals(SmbFailure.CONNECTION, smbFailureOf(SmbException("x", UnknownHostException("nas"))))
        assertEquals(
            SmbFailure.CONNECTION,
            smbFailureOf(SmbException(NtStatus.NT_STATUS_NETWORK_NAME_DELETED, null as Throwable?))
        )
        assertEquals(SmbFailure.LOGIN, smbFailureOf(refusedLogin()))
        assertEquals(SmbFailure.LOGIN, smbFailureOf(IOException(refusedLogin())))
        assertEquals(
            SmbFailure.OTHER,
            smbFailureOf(SmbException(NtStatus.NT_STATUS_OBJECT_NAME_NOT_FOUND, null as Throwable?))
        )
    }

    @Test
    fun aCancelledLoadIsNotALostConnection() {
        // This is how jcifs reports the interrupt that the player uses to cancel a load.
        assertEquals(SmbFailure.OTHER, smbFailureOf(SmbException("x", TransportException(InterruptedException()))))
        assertEquals(SmbFailure.OTHER, smbFailureOf(InterruptedIOException()))
    }
}
