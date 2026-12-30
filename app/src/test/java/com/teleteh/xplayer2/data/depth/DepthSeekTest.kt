package com.teleteh.xplayer2.data.depth

import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class DepthSeekTest {
    @Test fun seekDuringInferenceCannotPublishOldMapOrSeedNewTimeline() = runBlocking {
        val entered = CountDownLatch(1)
        val finishOld = CountDownLatch(1)
        val enteredNew = CountDownLatch(1)
        val finishNew = CountDownLatch(1)
        val published = CountDownLatch(1)
        val calls = CopyOnWriteArrayList<String>()
        val owners = CopyOnWriteArrayList<Thread>()
        var history = 0f
        val worker = DepthFrameWorker(
            initialize = { owners.add(Thread.currentThread()); true },
            infer = infer@{ pixels, _, _ ->
                val frame = pixels.single()
                if (frame == 3) {
                    published.countDown()
                    return@infer null
                }
                calls.add("start $frame")
                if (frame == 1) {
                    entered.countDown()
                    check(finishOld.await(5, TimeUnit.SECONDS))
                } else {
                    enteredNew.countDown()
                    check(finishNew.await(5, TimeUnit.SECONDS))
                }
                // Like estimate(), write the EMA at the END of the native call.
                history = history * 0.5f + frame
                calls.add("finish $frame")
                floatArrayOf(history)
            },
            restart = {
                owners.add(Thread.currentThread())
                calls.add("reset")
                history = 0f
            },
            convergence = { history / 10 },
            log = { _, _ -> },
            release = {},
        )
        try {
            assertTrue(worker.start())
            worker.submit(intArrayOf(1), 1, 1, 1)
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            worker.invalidate()
            worker.submit(intArrayOf(2), 1, 1, 2)
            finishOld.countDown()
            assertTrue(enteredNew.await(5, TimeUnit.SECONDS))
            // Entering the next inference is a barrier AFTER the old publication attempt.
            val late = worker.latest
            // Another same-generation frame is the barrier after the new publication.
            worker.submit(intArrayOf(3), 1, 1, 3)
            finishNew.countDown()
            assertTrue(published.await(5, TimeUnit.SECONDS))
            val result = requireNotNull(worker.latest)
            assertEquals("old map, new EMA, convergence",
                listOf(null, 2f, 0.2f), listOf(late?.depth?.single(), result.depth.single(), result.convergence))
            assertEquals(listOf("start 1", "finish 1", "reset", "start 2", "finish 2"), calls.toList())
            assertEquals(2, owners.size)
            assertSame(owners[0], owners[1])
            worker.invalidate()
            assertNull(worker.latest)
        } finally {
            finishOld.countDown()
            finishNew.countDown()
            assertTrue(worker.stop())
        }
    }
}
