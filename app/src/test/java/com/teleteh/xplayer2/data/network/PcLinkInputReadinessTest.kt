package com.teleteh.xplayer2.data.network

import org.junit.Assert.*
import org.junit.Test

class PcLinkInputReadinessTest {
    private val pads = PcLinkPads()
    private val gate = PcLinkInputReadiness(pads)
    private val grant = PcLinkInputProtocol.CLIENT_OFFER.copy(pads = PcPadOffer(1, true))

    @Test
    fun encryptedGrantAndControllerWaitForRenderablePicture() {
        val wire = gate.begin()
        pads.connected(mapOf(7 to "xbox"))
        gate.offer(wire, grant, encrypted = true)
        // A config, audio packet or preamble says nothing about the visible desktop.
        assertNull(gate.input)
        assertNull(gate.availability)
        assertNull(gate.senderForWriter)
        assertNull(pads.drain(0))
        assertFalse(gate.pictureReady)
        assertEquals(PcLinkInputReadiness.Rendered.FIRST, gate.rendered(wire))
        assertTrue(gate.pictureReady)
        assertTrue(gate.availability is PcInputAvailability.Live)
        assertNotNull(gate.input)
        assertEquals(
            listOf(PcInputEvent.PadKind(0, "xbox"), PcInputEvent.Pad(0, PcPadState.REST)),
            pads.drain(1)
        )
        val first = gate.input
        // No further pictures required for a static desktop; audio-only configs repeat the grant.
        gate.offer(wire, grant, encrypted = true)
        assertSame(first, gate.input)
        assertEquals(PcLinkInputReadiness.Rendered.CURRENT, gate.rendered(wire))
        assertTrue(gate.pictureReady)
    }

    @Test
    fun closedWireAndWholeClientTokensCannotOpenNewGrant() {
        val a = gate.begin()
        gate.offer(a, grant, encrypted = true)
        gate.rendered(a)
        val old = checkNotNull(gate.input)
        old.button(0, true)
        gate.end(a)
        assertFalse(gate.pictureReady)
        assertNull(gate.input)
        assertNull(gate.availability)
        assertNull(old.drain())
        old.button(0, true)
        assertNull(old.drain())
        assertEquals(PcLinkInputReadiness.Rendered.STALE, gate.rendered(a))

        val b = gate.begin()
        gate.offer(b, grant, encrypted = true)
        gate.end(a)  // late old reader finally must not close B
        gate.offer(a, null, encrypted = true)
        assertEquals(PcLinkInputReadiness.Rendered.STALE, gate.rendered(a))
        assertTrue(gate.owns(b))
        assertNull(gate.input)
        assertNull(pads.drain(2))
        assertEquals(PcLinkInputReadiness.Rendered.FIRST, gate.rendered(b))
        assertNotSame(old, gate.input)
        assertNull(gate.input!!.drain())
        val other = PcLinkInputReadiness(PcLinkPads())
        val otherWire = other.begin()
        assertEquals(PcLinkInputReadiness.Rendered.STALE, other.rendered(b))
        assertTrue(other.owns(otherWire))
    }

    @Test
    fun staleGrantCannotBeCombinedWithAnotherWiresPicture() {
        val a = gate.begin()
        gate.offer(a, grant, encrypted = true)
        val b = gate.begin()
        gate.offer(b, null, encrypted = true)
        gate.offer(a, grant, encrypted = true)
        gate.rendered(b)
        assertTrue(gate.pictureReady)
        assertNull(gate.input)
        assertEquals(PcInputAvailability.Off(PcInputUnavailable.OPERATOR_OFF), gate.availability)
        gate.offer(b, grant, encrypted = false)
        assertNull(gate.input)
        assertEquals(PcInputAvailability.Off(PcInputUnavailable.NOT_ENCRYPTED), gate.availability)
        gate.offer(b, grant, encrypted = true)
        assertNotNull(gate.input)
    }

    @Test
    fun plaintextAndOperatorRefusalsRemainHonestEvenWithPicture() {
        val wire = gate.begin()
        gate.offer(wire, grant, encrypted = false)
        assertEquals(PcInputAvailability.Off(PcInputUnavailable.NOT_ENCRYPTED), gate.availability)
        gate.rendered(wire)
        assertTrue(gate.pictureReady)
        assertNull(gate.input)
        gate.offer(wire, null, encrypted = true)
        assertEquals(PcInputAvailability.Off(PcInputUnavailable.OPERATOR_OFF), gate.availability)
        assertNull(gate.input)
    }

    @Test
    fun sameWireWithdrawalRetainsReleasesAndPadDepartureUntilRegrant() {
        val wire = gate.begin()
        pads.connected(mapOf(7 to "xbox"))
        gate.offer(wire, grant, encrypted = true)
        gate.rendered(wire)
        pads.drain(0)
        val sender = checkNotNull(gate.input)
        sender.button(0, true)
        sender.drain()
        pads.state(7, PcPadState(buttons = PcPadState.A))
        pads.drain(1)
        gate.offer(wire, null, encrypted = true)
        assertTrue(gate.pictureReady)
        assertNull(gate.input)
        assertSame(sender, gate.senderForWriter)
        sender.button(0, true) // cached old producer is not allowed to feed after withdrawal
        sender.text("late")
        assertEquals(listOf(PcInputEvent.Button(0, false)), sender.drain())
        assertEquals(listOf(PcInputEvent.Pad(0, PcPadState.REST)), pads.drain(2))
        pads.connected(emptyMap())
        assertNull(pads.drain(3)) // departure is held while the operator isn't accepting input
        pads.connected(mapOf(9 to "generic"))
        gate.offer(wire, grant, encrypted = true)
        assertSame(sender, gate.input)
        val events = checkNotNull(pads.drain(4))
        assertEquals(PcInputEvent.PadGone(0), events.first())
        assertEquals(PcInputEvent.PadKind(0, "generic"), events[1])
        sender.button(0, true)
        assertEquals(listOf(PcInputEvent.Button(0, true)), sender.drain())
    }

    @Test
    fun wireEndDiscardsDeferredDepartureNotPadCapturePolicy() {
        val a = gate.begin()
        pads.connected(mapOf(7 to "xbox"))
        gate.offer(a, grant, encrypted = true)
        gate.rendered(a)
        pads.drain(0)
        gate.offer(a, null, encrypted = true)
        pads.drain(1)
        pads.connected(emptyMap())
        assertNull(pads.drain(2))
        gate.end(a)
        val b = gate.begin()
        pads.connected(mapOf(9 to "generic"))
        gate.offer(b, grant, encrypted = true)
        assertNull(pads.drain(3))
        gate.rendered(b)
        val events = checkNotNull(pads.drain(4))
        assertTrue(events.none { it is PcInputEvent.PadGone })
        assertEquals(PcInputEvent.PadKind(0, "generic"), events.first())
    }

    @Test
    fun reconnectKeepsControllerCapturedButDoesNotSendBeforePicture() {
        val a = gate.begin()
        pads.connected(mapOf(7 to "xbox"))
        gate.offer(a, grant, encrypted = true)
        gate.rendered(a)
        pads.drain(0)
        gate.end(a)
        val b = gate.begin()
        gate.offer(b, grant, encrypted = true)
        // Preserve the deliberate reconnect rule: B must not turn into the phone's Back key.
        assertTrue(pads.state(7, PcPadState(buttons = PcPadState.B)))
        assertNull(pads.drain(1))
        gate.rendered(b)
        assertEquals(
            listOf(PcInputEvent.PadKind(0, "xbox"), PcInputEvent.Pad(0, PcPadState(buttons = PcPadState.B))),
            pads.drain(2)
        )
    }
}
