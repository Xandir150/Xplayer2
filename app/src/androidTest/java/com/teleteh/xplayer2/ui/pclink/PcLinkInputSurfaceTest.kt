package com.teleteh.xplayer2.ui.pclink

import android.content.Context
import android.view.MotionEvent
import android.view.View
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.teleteh.xplayer2.data.network.PcInputEvent
import com.teleteh.xplayer2.data.network.PcLinkInputProtocol
import com.teleteh.xplayer2.data.network.PcLinkInputReadiness
import com.teleteh.xplayer2.data.network.PcLinkPads
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PcLinkInputSurfaceTest {
    // Use the real surface, Android MotionEvents, sender and grant gate; only scheduling is
    // controlled so tests need no sleeps or real PC. Keep removed callbacks for stale delivery.
    private class Pad(context: Context) : View(context) {
        val posted = mutableListOf<Runnable>()
        val pending = mutableSetOf<Runnable>()
        override fun postDelayed(action: Runnable, delayMillis: Long): Boolean {
            posted.add(action)
            pending.add(action)
            return true
        }
        override fun removeCallbacks(action: Runnable): Boolean = pending.remove(action)
    }

    private class Fixture(context: Context) {
        val pad = Pad(context)
        val gate = PcLinkInputReadiness(PcLinkPads())
        val surface = PcLinkInputSurface(pad, { gate.input }, { null }).apply {
            enabled = true
        }
        fun wire() = gate.begin().also {
            gate.offer(it, PcLinkInputProtocol.CLIENT_OFFER, encrypted = true)
        }
        fun event(action: Int, at: Long, x: Float = 10f): Boolean {
            val event = MotionEvent.obtain(0L, at, action, x, 10f, 0)
            return try { surface.onTouch(event) } finally { event.recycle() }
        }
        fun down() = event(MotionEvent.ACTION_DOWN, 0L)
        fun up() = event(MotionEvent.ACTION_UP, 10L)
        fun ready() = wire().also { gate.rendered(it) }
        fun fireLast() = pad.posted.last().run()
    }

    private fun scenario(body: (Fixture) -> Unit) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        var failure: Throwable? = null
        instrumentation.runOnMainSync {
            try {
                body(Fixture(instrumentation.targetContext))
            } catch (t: Throwable) {
                failure = t
            }
        }
        failure?.let { throw it }
    }

    @Test
    fun fingerLiftWhileReplacementAwaitsPictureCannotPressOnReplacement() = scenario { f ->
        f.ready()
        assertTrue(f.down())
        val delayed = f.pad.posted.last()
        val b = f.wire()
        assertNull(f.gate.input)
        val consumed = f.up()
        val cancelled = !f.pad.pending.contains(delayed)
        f.gate.rendered(b)
        // Also force a stale delivery to prove cancellation isn't just queue timing.
        delayed.run()
        assertEquals("no held button on a new PC after lift", 0, f.gate.input!!.heldCount())
        assertNull(f.gate.input!!.drain())
        assertTrue(consumed)
        assertTrue(cancelled)
    }

    @Test
    fun replacementWhileFingerDownCannotReceiveDelayedPressOrTailOfGesture() = scenario { f ->
        f.ready()
        assertTrue(f.down())
        val delayed = f.pad.posted.last()
        f.ready()
        delayed.run()
        assertTrue(f.event(MotionEvent.ACTION_MOVE, 20L, 100f))
        assertTrue(f.up())
        assertEquals(0, f.gate.input!!.heldCount())
        assertNull(f.gate.input!!.drain())
    }

    @Test
    fun originalLongPressAndLiftStillReleaseAndFreshGestureCanTap() = scenario { f ->
        f.ready()
        val sender = f.gate.input!!
        assertTrue(f.down())
        f.fireLast()
        assertEquals(1, sender.heldCount())
        assertTrue(f.up())
        assertEquals(0, sender.heldCount())
        val button = PcLinkInputProtocol.BUTTON_LEFT
        assertEquals(listOf(PcInputEvent.Button(button, true), PcInputEvent.Button(button, false)), sender.drain())
        assertTrue(f.down())
        assertTrue(f.up())
        assertEquals(listOf(PcInputEvent.Button(button, true), PcInputEvent.Button(button, false)), sender.drain())
    }

    @Test
    fun staleCallbackCannotContaminateNewGestureAndCancelReleasesOrigin() = scenario { f ->
        f.ready()
        val sender = f.gate.input!!
        assertTrue(f.down())
        val old = f.pad.posted.last()
        assertTrue(f.event(MotionEvent.ACTION_CANCEL, 5L))
        assertTrue(f.down())
        val fresh = f.pad.posted.last()
        old.run()
        assertEquals(0, sender.heldCount())
        assertNull(sender.drain())
        fresh.run()
        assertEquals(1, sender.heldCount())
        assertTrue(f.event(MotionEvent.ACTION_CANCEL, 8L))
        assertEquals(0, sender.heldCount())
    }

    @Test
    fun gestureStartedWhileWaitingCannotBecomePcGestureMidTouch() = scenario { f ->
        val b = f.wire()
        assertFalse(f.down())
        f.gate.rendered(b)
        assertFalse(f.event(MotionEvent.ACTION_MOVE, 5L, 300f))
        assertFalse(f.up())
        assertTrue(f.pad.posted.isEmpty())
        assertNull(f.gate.input!!.drain())
    }
}
