package com.teleteh.xplayer2.player

import com.teleteh.xplayer2.data.depth.DepthFrameWorker
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class DepthTimelineTest {
    private val film = DepthTimeline()
    private val producer = film.newProducer()
    private val worker = DepthFrameWorker({ true }, { _, _, _ -> null }, {}, { _, _ -> })
    private var redraws = 0
    private val view = film.bind(worker) { redraws++ }
    private val pace = DepthReadbackGate()

    @Test fun anAlreadyQueuedFutureFrameCannotOpenTheFenceEvenAfterNewMetadata() {
        producer.release(100)
        val old = requireNotNull(view.picture(100, true))
        assertTrue(view.shouldCapture(old, true, pace, 1, 100))
        view.uploaded(old)
        assertTrue(view.canDraw())
        // Renderer still finishing an old release when the UI requested the seek.
        producer.release(300)
        producer.discontinuity()
        assertFalse(view.canDraw())
        assertFalse(view.isCurrent(old))
        assertNull(view.picture(100, true))
        producer.release(200) // immediate, earlier than the previously scheduled 300
        assertNull(view.picture(300, true))
        assertNull(view.picture(201, true))
        assertNull(view.picture(200, false))
        val new = requireNotNull(view.picture(200, true))
        assertNotSame(old, new)
        assertFalse(view.shouldCapture(old, true, pace, 2, 100))
        assertTrue(view.shouldCapture(new, true, pace, 2, 100))
        view.uploaded(old) // invalidated while GL was refining
        assertFalse(view.canDraw())
        view.uploaded(new)
        assertTrue(view.canDraw())
        assertFalse(view.shouldCapture(new, false, pace, 1000, 100))
    }

    @Test fun repeatedSeeksAndAmbiguousStampsRequireTheLastRelease() {
        producer.release(10)
        producer.discontinuity()
        producer.discontinuity() // multiple reset notifications before another frame
        assertEquals(1, redraws)
        producer.release(20)
        val intermediate = worker.generation
        producer.discontinuity()
        producer.release(10)
        assertNull(view.picture(10, true))
        assertNull(view.picture(20, true))
        assertFalse(view.isCurrent(intermediate))
        // Evicting the old 10 must not make the duplicate unique.
        repeat(62) { producer.release(30L + it) }
        assertNull(view.picture(10, true))
        assertSame(worker.generation, view.picture(91, true))
        assertEquals(2, redraws)
    }

    @Test fun ordinaryFramesStaticRedrawsAndThermalFreezeKeepMapUntilActualReset() {
        producer.release(101)
        val original = requireNotNull(view.picture(101, true))
        assertTrue(view.shouldCapture(original, true, pace, 1, 33))
        view.uploaded(original)
        // No decoder reset on an ignored seek. No expiry on a still, even after ring wrap.
        repeat(100) { producer.release(102L + it) }
        assertSame(original, view.picture(101, true)) // proven still, now outside the ring
        assertSame(original, view.picture(201, true))
        assertFalse(view.shouldCapture(original, false, pace, 500, 33))
        assertFalse(view.shouldCapture(original, true, pace, 600, Long.MAX_VALUE))
        assertTrue(view.canDraw())
        val other = film.bind(worker) {}
        assertFalse(view.canDraw())
        other.uploaded(original)
        assertFalse(other.canDraw())
        assertSame(original, other.picture(201, true))
        assertTrue(other.canDraw())
        producer.discontinuity()
        assertFalse(other.canDraw())
        producer.release(301)
        val next = requireNotNull(other.picture(301, true))
        assertFalse(other.canDraw())
        // Still stopped for the heat: the seek gets one map all the same, and only one.
        assertTrue(other.shouldCapture(next, false, pace, 601, Long.MAX_VALUE))
        assertFalse(other.shouldCapture(next, true, pace, 900, Long.MAX_VALUE))
        other.uploaded(next)
        assertTrue(other.canDraw())
        other.newSurface()
        assertFalse(other.canDraw())
        film.detach()
        assertFalse(other.isCurrent(next))
    }

    @Test fun aSeekWhileStoppedForTheHeatGetsOneMapAndNoStream() {
        producer.release(1)
        val old = requireNotNull(view.picture(1, true))
        // Never mapped: the heat stops the first map too, as before.
        assertFalse(view.shouldCapture(old, true, pace, 1, Long.MAX_VALUE))
        assertTrue(view.shouldCapture(old, true, pace, 2, 100))
        assertFalse(view.shouldCapture(old, true, pace, 500, Long.MAX_VALUE))
        producer.discontinuity()
        producer.release(2)
        val landed = requireNotNull(view.picture(2, true))
        // Within the old pacing interval, and from a view made after the seek.
        val other = film.bind(worker) {}
        val there = requireNotNull(other.picture(2, true))
        assertSame(landed, there)
        assertTrue(other.shouldCapture(there, true, pace, 3, Long.MAX_VALUE))
        producer.release(3)
        assertFalse(other.shouldCapture(there, true, pace, 900, Long.MAX_VALUE))
        other.newSurface()
        requireNotNull(other.picture(3, true))
        assertFalse(other.shouldCapture(there, true, pace, 1500, Long.MAX_VALUE))
    }

    @Test fun aReplacedDecoderCannotLabelAnOldReleaseOrResetTheNewPlayer() {
        producer.release(100)
        val old = requireNotNull(view.picture(100, true))
        view.uploaded(old)
        val replacement = film.newProducer()
        val current = worker.generation
        assertNotSame(old, current)
        assertFalse(view.canDraw())
        assertFalse(producer.release(200))
        assertNull(view.picture(100, true))
        assertNull(view.picture(200, true))
        assertTrue(replacement.release(300))
        producer.discontinuity()
        assertSame(current, view.picture(300, true))
        view.uploaded(old)
        assertFalse(view.canDraw())
        view.uploaded(current)
        assertTrue(view.canDraw())
        assertFalse(producer.release(400))
        assertNull(view.picture(400, true))
        assertFalse(view.canDraw())
        assertSame(current, film.bind(worker) {}.picture(300, true))
        assertEquals(1, redraws)
        replacement.discontinuity()
        assertNotSame(current, worker.generation)
    }

    @Test fun oneEyeAdvanceRetiresFrozenMapOnceAndCoolingCapturesThePausedLatch() {
        producer.release(1)
        val old = requireNotNull(view.picture(1, true))
        assertTrue(view.shouldCapture(old, true, pace, 1, 100))
        view.uploaded(old)
        assertTrue(view.canDraw())
        assertFalse(view.wantsPair(false, false, false))
        producer.release(2)
        assertFalse(view.wantsPair(false, false, true))
        assertFalse(view.wantsPair(false, true, false))
        assertTrue(view.wantsPair(true, true, false))
        assertFalse(view.canDraw())
        val current = requireNotNull(view.picture(2, true))
        assertNotSame(old, current)
        assertFalse(view.shouldCapture(current, false, pace, 2, Long.MAX_VALUE))
        view.uploaded(old)
        assertFalse(view.canDraw())
        assertTrue(view.wantsPair(true, true, false))
        assertTrue(view.wantsPair(true, false, false))
        assertSame(current, worker.generation)
        assertTrue(view.shouldCapture(current, false, pace, 3, 100))
        assertFalse(view.shouldCapture(current, false, pace, 200, 100))
        assertFalse(view.canDraw())
        view.uploaded(current)
        assertTrue(view.canDraw())
    }

    @Test fun frozenPairSurvivesOnlyTheSameLatchOnTheSameSurface() {
        producer.release(1)
        val old = requireNotNull(view.picture(1, true))
        assertTrue(view.shouldCapture(old, true, pace, 1, 100))
        view.uploaded(old)
        assertFalse(view.wantsPair(false, true, false))
        assertTrue(view.wantsPair(true, true, false))
        assertTrue(view.canDraw())
        assertFalse(view.shouldCapture(old, false, pace, 200, 100))
        assertFalse(view.wantsPair(false, true, false))
        producer.release(2)
        assertTrue(view.wantsPair(true, true, true)) // first new latch on the resume draw
        assertNotSame(old, worker.generation)
        assertFalse(view.canDraw())
    }

    @Test fun surfaceRecreationDuringOneEyeLosesProofEvenWithTheSameStamp() {
        producer.release(1)
        val old = requireNotNull(view.picture(1, true))
        view.uploaded(old)
        assertFalse(view.wantsPair(false, true, false))
        view.newSurface()
        view.uploaded(old)
        assertTrue(view.wantsPair(true, true, false))
        assertNotSame(old, requireNotNull(view.picture(1, true)))
        assertFalse(view.canDraw())
    }

    @Test fun pendingOneEyeSurvivesRebindButCannotInvalidateASeekTwice() {
        producer.release(1)
        val old = requireNotNull(view.picture(1, true))
        view.uploaded(old)
        assertFalse(view.wantsPair(false, false, false))
        val other = film.bind(worker) {}
        view.wantsPair(true, true, false) // detached GL thread cannot consume the transition
        other.uploaded(old)
        assertTrue(other.wantsPair(true, true, false))
        val current = requireNotNull(other.picture(1, true))
        assertNotSame(old, current)
        assertFalse(other.canDraw())
        assertFalse(other.shouldCapture(current, false, pace, 2, Long.MAX_VALUE))
        assertTrue(other.shouldCapture(current, false, pace, 3, 100))
        assertFalse(other.shouldCapture(current, false, pace, 200, 100))
        other.uploaded(current)
        assertFalse(other.wantsPair(false, true, false))
        producer.discontinuity()
        val afterSeek = worker.generation
        producer.release(2)
        val rebound = film.bind(worker) {}
        assertFalse(rebound.wantsPair(false, true, true))
        assertTrue(rebound.wantsPair(true, true, false))
        assertSame(afterSeek, rebound.picture(2, true))
        assertFalse(rebound.canDraw())
    }

    @Test fun oneEyeResumeDoesNotUndoASeekOrRepeatedlyResetTheWorker() {
        producer.release(1)
        val before = worker.generation
        assertFalse(view.wantsPair(false, false, false))
        assertTrue(view.wantsPair(true, false, false))
        assertFalse(view.isCurrent(before))
        assertFalse(view.wantsPair(false, false, false))
        producer.discontinuity()
        val after = worker.generation
        assertTrue(view.wantsPair(true, false, false))
        assertTrue(view.wantsPair(true, false, false))
        assertTrue(view.isCurrent(after))
        assertNull(view.picture(1, true))
    }

    @Test fun frozenMapUsesRawTextureUntilCurrentSurfaceHasGuide() {
        producer.release(101)
        val current = requireNotNull(view.picture(101, true))
        view.guideCaptured(current)
        assertTrue(view.canRefine(current))
        view.uploaded(current, refined = true)
        assertTrue(view.usesRefinedTexture())
        view.newSurface()
        assertFalse(view.canRefine(current))
        assertFalse(view.usesRefinedTexture())
        view.uploaded(current, refined = false)
        assertSame(current, view.picture(101, true))
        assertTrue(view.canDraw())
        assertFalse(view.usesRefinedTexture())
        view.guideCaptured(current)
        assertTrue(view.canRefine(current))
        view.uploaded(current, refined = true)
        assertTrue(view.usesRefinedTexture())
        producer.discontinuity()
        assertFalse(view.canRefine(current))
        assertFalse(view.canDraw())
    }

    @Test fun tickResendsFrozenMapOncePerSurfaceAndNeverAcrossASeek() = runBlocking {
        val first = CountDownLatch(1)
        val published = CountDownLatch(1)
        val running = DepthFrameWorker(
            initialize = { true }, release = {}, log = { _, _ -> },
            infer = { pixels, _, _ ->
                if (pixels.single() == 1) {
                    first.countDown()
                    floatArrayOf(1f)
                } else {
                    published.countDown()
                    null
                }
            },
        )
        try {
            assertTrue(running.start())
            val screen = film.bind(running) {}
            producer.release(1)
            running.submit(intArrayOf(1), 1, 1, 1)
            assertTrue(first.await(5, TimeUnit.SECONDS))
            running.submit(intArrayOf(2), 1, 1, 2)
            assertTrue(published.await(5, TimeUnit.SECONDS))
            val map = requireNotNull(screen.takeForUpload())
            assertNull(screen.takeForUpload())
            screen.newSurface()
            assertSame(map, screen.takeForUpload())
            val other = film.bind(running) {}
            assertSame(map, other.takeForUpload())
            producer.discontinuity()
            assertFalse(other.isCurrent(map.generation))
            assertNull(film.bind(running) {}.takeForUpload())
        } finally {
            assertTrue(running.stop())
        }
    }

    @Test fun seeksDiscardPendingWorkAndLateReadbackCannotOverwriteNewestSlot() = runBlocking {
        val busy = CountDownLatch(1)
        val unblock = CountDownLatch(1)
        val done = CountDownLatch(1)
        val calls = CopyOnWriteArrayList<Int>()
        val running = DepthFrameWorker(
            initialize = { true }, release = {}, log = { _, _ -> },
            restart = { calls.add(-1) },
            infer = { pixels, _, _ ->
                calls.add(pixels.single())
                if (pixels.single() == 1) {
                    busy.countDown()
                    check(unblock.await(5, TimeUnit.SECONDS))
                } else done.countDown()
                floatArrayOf(1f)
            },
        )
        try {
            assertTrue(running.start())
            val screen = film.bind(running) {}
            producer.release(1)
            val old = requireNotNull(screen.picture(1, true))
            running.submit(intArrayOf(1), 1, 1, 1, captured = old)
            assertTrue(busy.await(5, TimeUnit.SECONDS))
            running.submit(intArrayOf(2), 1, 1, 2, captured = old)
            producer.discontinuity()
            producer.release(3)
            val skipped = requireNotNull(screen.picture(3, true))
            running.submit(intArrayOf(3), 1, 1, 3, captured = skipped)
            producer.discontinuity()
            producer.release(4)
            running.submit(intArrayOf(4), 1, 1, 4, captured = requireNotNull(screen.picture(4, true)))
            running.submit(intArrayOf(5), 1, 1, 5, captured = skipped)
            unblock.countDown()
            assertTrue(done.await(5, TimeUnit.SECONDS))
        } finally {
            unblock.countDown()
            assertTrue(running.stop())
        }
        assertEquals(listOf(1, -1, 4), calls.toList())
    }
}
