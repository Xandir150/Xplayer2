package com.teleteh.xplayer2.data.glasses

import com.teleteh.xplayer2.data.glasses.ImuReadFailurePolicy.Companion.GIVE_UP
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * When the IMU read loop keeps going and when it stops.
 *
 * Android reports a timeout and a disconnect with the same value. Treating the first one as a
 * disconnect used to end head tracking for good after a 2D/3D switch.
 */
class ImuReadFailurePolicyTest {

    private val policy = ImuReadFailurePolicy(maxConsecutiveFailures = 3, minIntervalMs = 200L)

    @Test
    fun `a single timeout reads again without an extra wait`() {
        assertEquals(0L, policy.onFailure(readMs = 200L))
    }

    @Test
    fun `a failure that returns at once waits out the interval`() {
        assertEquals(200L, policy.onFailure(readMs = 0L))
    }

    @Test
    fun `a failure part way through waits only for the rest`() {
        assertEquals(150L, policy.onFailure(readMs = 50L))
    }

    @Test
    fun `a read slower than the interval never gives a negative wait`() {
        // A negative wait would be mistaken for GIVE_UP.
        assertEquals(0L, policy.onFailure(readMs = 201L))
    }

    @Test
    fun `an unbroken run of failures gives up`() {
        assertEquals(0L, policy.onFailure(200L))
        assertEquals(0L, policy.onFailure(200L))
        assertEquals(GIVE_UP, policy.onFailure(200L))
    }

    @Test
    fun `data in between starts the count again`() {
        policy.onFailure(200L)
        policy.onFailure(200L)
        policy.onData()
        assertEquals(0L, policy.onFailure(200L))
        assertEquals(0L, policy.onFailure(200L))
        assertEquals(GIVE_UP, policy.onFailure(200L))
    }

    @Test
    fun `the defaults ride out a pause of two seconds and end within five`() {
        val defaults = ImuReadFailurePolicy()
        var waitedMs = 0L
        while (true) {
            val wait = defaults.onFailure(readMs = 0L)
            if (wait == GIVE_UP) break
            waitedMs += wait
            check(waitedMs <= 5_000L) { "still retrying after $waitedMs ms" }
        }
        check(waitedMs >= 2_000L) { "gave up after only $waitedMs ms" }
    }
}
