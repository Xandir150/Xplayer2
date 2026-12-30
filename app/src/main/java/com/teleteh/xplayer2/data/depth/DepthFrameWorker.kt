package com.teleteh.xplayer2.data.depth

import android.content.Context
import android.util.Log
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Single-thread worker that owns a [DepthEstimator] and accepts video frames over a
 * latest-only slot. The slot is overwritten if a newer frame arrives while inference
 * is in flight — we never queue stale frames, the worker simply skips ahead to the most
 * recent picture. This gives async, never-blocking depth: the renderer keeps pushing
 * frames at full rate, the worker keeps up as best it can, and the latest depth is
 * always one frame behind real-time (typical ~25–35 ms on modern Android NPUs).
 *
 * Usage from the GL/main thread:
 *   - call [submit] with each new decoded frame (downsampled to the model's input size
 *     by the worker itself; the caller hands over RGBA pixels and the source resolution)
 *   - read [latest] right before drawing to fetch the freshest depth map
 *
 * Lifecycle:
 *   - [start] spawns the worker thread and initializes the estimator on that thread
 *   - [stop] signals the thread to exit, releases the estimator
 */
class DepthFrameWorker internal constructor(
    private val initialize: () -> Boolean,
    private val infer: (IntArray, Int, Int) -> FloatArray?,
    private val release: () -> Unit,
    private val log: (String, Throwable?) -> Unit,
    /** Reset smoothing before estimating another crop or timeline. Worker thread only. */
    private val restart: () -> Unit = {},
    private val convergence: () -> Float = { 0.5f },
) {
    constructor(estimator: DepthEstimator, context: Context) : this(
        { estimator.init(context) },
        estimator::estimate,
        estimator::close,
        { message, error ->
            if (error == null) Log.i(TAG, message) else Log.e(TAG, message, error)
        },
        estimator::resetTemporal,
        estimator::dynamicConvergence,
    )

    // Identity also separates sessions when a GL view outlives its worker.
    class Generation internal constructor()

    private val initialGeneration = Generation()
    @Volatile var generation = initialGeneration
        private set

    /** A finished map: of which snapshot, of which part of its frame, and with which screen plane. */
    class Result(
        val depth: FloatArray, val timestampNanos: Long, val rect: DepthRect,
        val convergence: Float, val generation: Generation,
    )

    private val lock = ReentrantLock()
    private val condition = lock.newCondition()
    private val running = AtomicBoolean(false)
    private var thread: Thread? = null

    // Pending input slot — overwritten by newest frame, consumed by the worker.
    private var pendingPixels: IntArray? = null
    private var pendingWidth: Int = 0
    private var pendingHeight: Int = 0
    private var pendingTimestampNanos: Long = 0L
    private var pendingRect = DepthRect.FULL

    // Latest result — read by the renderer when binding the depth texture.
    @Volatile var latest: Result? = null
        private set

    /** Creates, runs and closes every delegate on this worker's thread. */
    suspend fun start(): Boolean = suspendCancellableCoroutine { continuation ->
        check(running.compareAndSet(false, true)) { "Worker already started" }
        continuation.invokeOnCancellation { requestStop() }
        thread = Thread({
            try {
                val ready = running.get() && initialize()
                continuation.resume(ready)
                if (ready && running.get()) loop()
            } catch (e: Throwable) {
                if (continuation.isActive) continuation.resume(false)
                log("Depth worker failed", e)
            } finally {
                running.set(false)
                release()
                lock.withLock { pendingPixels = null }
                latest = null
            }
        }, "DepthFrameWorker").also { it.start() }
    }

    /** Non-blocking cancellation, including model initialization in progress. */
    fun requestStop() {
        running.set(false)
        lock.withLock {
            pendingPixels = null
            condition.signalAll()
        }
    }

    /** Retire queued work and the published map together. Never wait for the delegate. */
    internal fun invalidate() = lock.withLock {
        generation = Generation()
        pendingPixels = null
        latest = null
    }

    /** A stalled native call owns its delegate until it returns; never close it elsewhere. */
    fun stop(): Boolean {
        requestStop()
        try { thread?.join(3000) } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        return thread?.isAlive != true
    }

    /**
     * Hand a frame to the worker. Overrides whatever was pending. Frames are NOT copied
     * here — the caller is expected to either pass a fresh buffer each call or accept
     * that the buffer it passed last time may be read concurrently with the next
     * inference. To stay safe with ring buffers, use a fresh [IntArray] each call.
     * GL must pass the generation of the latched picture, taken before readback.
     */
    fun submit(
        pixels: IntArray, width: Int, height: Int, timestampNanos: Long,
        rect: DepthRect = DepthRect.FULL, captured: Generation = generation,
    ) {
        if (!running.get()) return
        lock.withLock {
            if (!running.get() || captured !== generation) return
            pendingPixels = pixels
            pendingWidth = width
            pendingHeight = height
            pendingTimestampNanos = timestampNanos
            pendingRect = rect
            condition.signalAll()
        }
    }

    private fun loop() {
        log("DepthFrameWorker started", null)
        var lastRect = DepthRect.FULL
        var lastGeneration = initialGeneration
        while (running.get()) {
            val pixels: IntArray
            val w: Int
            val h: Int
            val ts: Long
            val rect: DepthRect
            val captured: Generation
            lock.withLock {
                while (running.get() && pendingPixels == null) {
                    try { condition.await() } catch (_: InterruptedException) { return }
                }
                if (!running.get()) return
                pixels = pendingPixels!!
                w = pendingWidth
                h = pendingHeight
                ts = pendingTimestampNanos
                rect = pendingRect
                captured = generation
                pendingPixels = null
            }
            if (captured !== lastGeneration || rect != lastRect) {
                lastGeneration = captured
                lastRect = rect
                restart()
            }
            val depth = try {
                infer(pixels, w, h)
            } catch (e: Throwable) {
                log("Inference threw", e)
                null
            }
            if (depth != null) {
                val result = Result(depth, ts, rect, convergence(), captured)
                lock.withLock {
                    if (running.get() && captured === generation) latest = result
                }
            }
        }
        log("DepthFrameWorker stopped", null)
    }

    companion object {
        private const val TAG = "DepthFrameWorker"
    }
}
