package com.teleteh.xplayer2.player

import android.content.Context
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLExt
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.view.Choreographer
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.IntBuffer
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import com.teleteh.xplayer2.data.depth.DepthRect
import com.teleteh.xplayer2.data.depth.PictureBars
import com.teleteh.xplayer2.data.glasses.isXrealBeam
import com.teleteh.xplayer2.data.network.PcLinkPacking
import javax.microedition.khronos.egl.EGL10
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.egl.EGLDisplay
import javax.microedition.khronos.opengles.GL10
import kotlin.math.roundToInt

/**
 * GLSurfaceView that accepts video frames from ExoPlayer via SurfaceTexture
 * and renders them with optional Over-Under → Side-By-Side conversion.
 *
 * Resize modes:
 *  0 = Auto (use source aspect)
 *  1 = 16:9
 *  2 = 4:3
 *  3 = 21:9
 *  4 = 32:9
 *  5 = 1:1
 *  6 = 2.39:1
 */
class OuToSbsGlView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : GLSurfaceView(context, attrs) {

    private val renderer: OuToSbsRenderer

    /** Bits per colour channel of the chosen framebuffer: 10 (RGBA1010102) where it helps, else 8. */
    private var fbBitsPerChannel = 8

    init {
        // Prefer a 10-bit framebuffer (RGBA1010102) so HDR/10-bit sources aren't truncated to
        // 8 bits, falling back to RGBA8888. XREAL hosts take RGBA8888, see below. Without an explicit chooser some drivers default to
        // RGB565 (heavy banding). Against banding on smooth gradients the shaders also need their
        // video sampler above lowp and dither to 8 bits: see DITHER_GLSL.
        setEGLConfigChooser(object : EGLConfigChooser {
            override fun chooseConfig(egl: EGL10, display: EGLDisplay): EGLConfig {
                val es3Bit = 0x40 // EGL_OPENGL_ES3_BIT_KHR
                fun choose(r: Int, g: Int, b: Int, a: Int): EGLConfig? {
                    val attrs = intArrayOf(
                        EGL10.EGL_RED_SIZE, r, EGL10.EGL_GREEN_SIZE, g, EGL10.EGL_BLUE_SIZE, b,
                        EGL10.EGL_ALPHA_SIZE, a,
                        EGL10.EGL_RENDERABLE_TYPE, es3Bit,
                        EGL10.EGL_SURFACE_TYPE, EGL10.EGL_WINDOW_BIT,
                        EGL10.EGL_NONE
                    )
                    val n = IntArray(1)
                    if (!egl.eglChooseConfig(display, attrs, null, 0, n) || n[0] <= 0) return null
                    val cfgs = arrayOfNulls<EGLConfig>(n[0])
                    egl.eglChooseConfig(display, attrs, cfgs, n[0], n)
                    val v = IntArray(1)
                    for (c in cfgs) {
                        if (c == null) continue
                        egl.eglGetConfigAttrib(display, c, EGL10.EGL_RED_SIZE, v)
                        if (v[0] == r) return c // exact match (avoid an 8-bit config when asking for 10)
                    }
                    return cfgs[0]
                }
                // Not on the XREAL Beam: its display hardware cannot show a 10-bit surface itself,
                // the GPU has to compose it, and film frames then stay a refresh too long.
                if (!isXrealBeam(context)) choose(10, 10, 10, 2)?.let { fbBitsPerChannel = 10; return it }
                fbBitsPerChannel = 8
                return choose(8, 8, 8, 8)
                    ?: throw IllegalStateException("No suitable RGBA8888 EGL config")
            }
        })
        setEGLContextClientVersion(3)
        renderer = OuToSbsRenderer()
        setRenderer(renderer)
        // Render only when we receive a new video frame
        renderMode = RENDERMODE_WHEN_DIRTY
    }

    // --- World-fixed screen (3-DoF head tracking) -------------------------------------------------
    //
    // Off, this view is exactly what it always was: every eye's picture is a viewport rect and the
    // quad fills it. On, and with head data flowing, the same rect becomes a plane hung in front
    // of the viewer ([HeadLockMath]) and is drawn through the inverse of the head rotation, so the
    // screen stays where it is while the head turns. Everything upstream of "where does the quad
    // go" — OU/SBS halves, Lazy 3D, eye swap, shifts, aspect modes — is untouched.

    /**
     * `[yaw, pitch, roll]` degrees in the tracker's convention, optionally followed by an IMU
     * session number (a change re-centres the screen) and then by how rough the ride is, 0..1
     * (a following screen is lazier while it lasts), or null when no IMU is flowing.
     */
    @Volatile private var orientationProvider: (() -> FloatArray?)? = null
    @Volatile private var worldFixed = false

    private val choreographer = Choreographer.getInstance()
    @Volatile private var vsyncActive = false
    private val vsyncCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!vsyncActive) return
            renderer.onRefresh(frameTimeNanos)
            // The head moves between video frames (and while paused), so a pinned screen has to be
            // redrawn at panel rate — but only while there is head data; otherwise new video
            // frames schedule their own renders as before and nothing is burned on a still scene.
            // A film frame left waiting when the head data ended is drawn from here too.
            if (redrawnWithHead() || renderer.framesWaiting.get() > 0) requestRender()
            publishScreenPose()
            choreographer.postFrameCallback(this)
        }
    }

    /**
     * Where the pinned screen is on the panel right now, for views laid over the picture that must
     * move with it. Called on the main thread once per vsync while the screen is pinned with
     * `(ndcX, ndcY, rollDeg, scale, eyeW, eyeH)` — centre offset in eye-viewport NDC (y up), the
     * head's roll, the screen's size and the eye viewport's size in panel pixels — and once with
     * null when it goes back to riding with the head.
     */
    var onScreenPose: ((FloatArray?) -> Unit)? = null
    private var poseWasPublished = false

    private fun publishScreenPose() {
        val pose = renderer.screenPose
        if (pose == null && !poseWasPublished) return
        poseWasPublished = pose != null
        onScreenPose?.invoke(pose)
    }

    /** Head orientation source, polled once per rendered frame (volatile reads, any thread). */
    fun setOrientationProvider(provider: (() -> FloatArray?)?) {
        orientationProvider = provider
        requestRender()
    }

    /**
     * Pin the screen in the world (true) or to the head (false). Turning it on re-centres, so the
     * screen starts dead ahead of wherever the user is looking — as soon as head data arrives, if
     * it has not yet.
     */
    fun setWorldFixed(enabled: Boolean) {
        if (worldFixed == enabled) return
        worldFixed = enabled
        if (enabled) renderer.recenterPending = true
        updateVsync()
        requestRender()
    }

    fun isWorldFixed(): Boolean = worldFixed

    /**
     * Tilt lock. Off, the pinned screen keeps the room's horizon when the head rolls; on, it leans
     * with the head — for watching lying on one side, where a level screen is the wrong way up.
     */
    fun setRollWithHead(enabled: Boolean) {
        renderer.rollWithHead = enabled
        requestRender()
    }

    /** Wrap the pinned screen onto a cylinder around the viewer ([HeadLockMath.CURVE]). */
    fun setCurved(enabled: Boolean) {
        renderer.curved = enabled
        requestRender()
    }

    /** Size of the pinned screen, as a multiple of its head-locked size ([HeadLockMath]). */
    fun setScreenScale(scale: Float) {
        renderer.screenScale = scale.coerceIn(HeadLockMath.MIN_SCREEN_SCALE, HeadLockMath.MAX_SCREEN_SCALE)
        requestRender()
    }

    /**
     * Smooth follow: the screen trails the head and eases back in front of it
     * ([HeadLockMath.follow]). Off, it stays exactly where it was put.
     */
    fun setSmoothFollow(enabled: Boolean) {
        renderer.smoothFollow = enabled
    }

    /** Whether the screen is pinned right now: the mode is on *and* the glasses are reporting. */
    fun isHeadTracking(): Boolean = worldFixed && orientationProvider?.invoke() != null

    /** Take the current head pose as the new straight-ahead. Roll is left alone: the horizon stays level. */
    fun recenter() {
        renderer.recenterPending = true
        requestRender()
    }

    /** The picture may be drawn anew on every refresh, whatever the film does. */
    val followsRefresh: Boolean get() = vsyncActive

    /** While it is true, [vsyncCallback] asks for a drawing on every refresh. */
    private fun redrawnWithHead(): Boolean = vsyncActive && orientationProvider?.invoke() != null

    private fun updateVsync() {
        val want = worldFixed && isAttachedToWindow
        if (want == vsyncActive) return
        vsyncActive = want
        if (want) choreographer.postFrameCallback(vsyncCallback)
        else {
            choreographer.removeFrameCallback(vsyncCallback)
            renderer.screenPose = null
            publishScreenPose()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        updateVsync()
        postDelayed(loadTick, PictureLoad.WINDOW_MS)
    }

    override fun onDetachedFromWindow() {
        vsyncActive = false
        choreographer.removeFrameCallback(vsyncCallback)
        removeCallbacks(loadTick)
        load?.restart()
        super.onDetachedFromWindow()
    }

    // --- A device that cannot keep up -------------------------------------------------------------

    /** How large the picture is drawn for the kind of work of [loadKey], see [PictureLoad]. */
    private var load: PictureLoad? = null
    private var loadKey = ""
    private val loadStore by lazy {
        context.getSharedPreferences("picture_load", Context.MODE_PRIVATE).apply {
            // What was learned holds for this build: another may draw faster.
            val installed = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
            if (getLong("installed", 0) != installed) edit().clear().putLong("installed", installed).apply()
        }
    }
    private val loadTick = object : Runnable {
        override fun run() {
            watchLoad()
            postDelayed(this, PictureLoad.WINDOW_MS)
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        renderer.viewWidth = w
        renderer.viewHeight = h
        // A size set for the old width would stretch the picture: the glasses changed to or from 3D.
        post(::chooseLoad)
    }

    /** A PC's desktop is coming: there is text on it, and it is always drawn at full size. */
    fun setCastDesktop() {
        if (renderer.castDesktop) return
        renderer.castDesktop = true
        post(::chooseLoad)
    }

    /** Takes up what was learned for the work at hand. Each kind costs its own. */
    private fun chooseLoad() {
        if (width <= 0 || height <= 0) return
        if (renderer.castDesktop) {
            if (load != null) holder.setSizeFromLayout()
            load = null
            return
        }
        val key = "${width}x$height hdr=${renderer.colorSource != HdrToneMap.Source.SDR} " +
            "depth=${renderer.lazy3dStereoEnabled.get()}"
        if (load != null && key == loadKey) return
        loadKey = key
        load = PictureLoad(
            PictureLoad.Memory(
                loadStore.getInt("$key level", 0),
                loadStore.getInt("$key failed", 0),
                loadStore.getInt("$key gaveUp", 0),
            )
        ).also { drawAt(it.scale) }
    }

    private fun watchLoad() {
        chooseLoad()
        val current = load ?: return
        if (!isShown || windowVisibility != VISIBLE) {
            current.restart()
            return
        }
        val before = current.memory
        val changed = current.sample(
            android.os.SystemClock.uptimeMillis(), renderer.released, renderer.drawn, display?.refreshRate ?: 0f
        )
        val after = current.memory
        if (after != before) {
            loadStore.edit().putInt("$loadKey level", after.level)
                .putInt("$loadKey failed", after.failedProbes)
                .putInt("$loadKey gaveUp", after.gaveUp).apply()
        }
        if (changed) {
            android.util.Log.w("OuToSbsGlView", "Picture drawn at ${current.scale} of $loadKey")
            drawAt(current.scale)
        }
    }

    /** The display stretches a smaller picture over the view; both sides shrink, so shapes hold. */
    private fun drawAt(scale: Float) {
        if (scale < 1f) holder.setFixedSize((width * scale).roundToInt(), (height * scale).roundToInt())
        else holder.setSizeFromLayout()
    }

    fun setOnSurfaceReadyListener(listener: (Surface) -> Unit) {
        renderer.onSurfaceReady = listener
        renderer.surface?.let { surf ->
            if (Looper.myLooper() == Looper.getMainLooper()) {
                listener(surf)
            } else {
                Handler(Looper.getMainLooper()).post { listener(surf) }
            }
        }
    }

    fun setSbsEnabled(enabled: Boolean) {
        renderer.sbsEnabled.set(enabled)
        requestRender()
    }

    /**
     * Marks the source as already side-by-side (instead of the default Over-Under).
     * When SBS mode is enabled and source is also SBS, the renderer samples left/right
     * halves of the texture rather than top/bottom.
     */
    fun setSourceIsSbs(enabled: Boolean) {
        renderer.sourceIsSbs.set(enabled)
        requestRender()
    }

    /** What the PC says about the pair it casts; only [RESIZE_MODE_SOURCE_ASPECT] uses it. */
    fun setCastPacking(packing: PcLinkPacking?) {
        renderer.castPacking = packing
        requestRender()
    }

    /** Of a stereo pair show one picture, whole: the screen is not one that parts the eyes. */
    fun setOneEyeOnly(enabled: Boolean) {
        renderer.oneEyeOnly.set(enabled)
        requestRender()
    }

    /**
     * When SBS is disabled, optionally duplicate the mono frame side-by-side (left and right halves).
     * Useful for stereo displays to watch 2D content.
     */
    fun setDuplicateMonoToSbs(enabled: Boolean) {
        renderer.duplicateMonoToSbs.set(enabled)
        requestRender()
    }

    /**
     * Show each eye the other eye's image — see [StereoEyeSwap]. A flag on the next frame, nothing
     * re-prepared: the per-eye rects and vertical shifts stay with the physical eye; only the half
     * each one samples (or, under Lazy 3D, the view it is given) is exchanged.
     */
    fun setSwapEyes(enabled: Boolean) {
        renderer.swapEyes.set(enabled)
        requestRender()
    }

    /**
     * Set per-eye vertical shift in normalized texture space (0..1 of full texture height).
     * Positive value lowers the image on screen for that eye.
     */
    fun setEyeVerticalShiftNormalized(left: Float, right: Float) {
        val l = left.coerceIn(-0.25f, 0.25f)
        val r = right.coerceIn(-0.25f, 0.25f)
        queueEvent {
            renderer.setEyeShiftNormalized(l, r)
        }
        requestRender()
    }

    fun setEyeVerticalShiftPx(leftPx: Float, rightPx: Float, referenceHeightPx: Float) {
        if (referenceHeightPx <= 0f) return
        setEyeVerticalShiftNormalized(leftPx / referenceHeightPx, rightPx / referenceHeightPx)
    }

    fun setOppositeVerticalShiftPx(amountPx: Float, referenceHeightPx: Float) {
        if (referenceHeightPx <= 0f) return
        val amt = (amountPx / referenceHeightPx).coerceIn(0f, 0.25f)
        queueEvent {
            val swap = renderer.swapEyes.get()
            val leftFromTop = StereoEyeSwap.ouFromTopHalf(leftEye = true, swap = swap)
            val rightFromTop = StereoEyeSwap.ouFromTopHalf(leftEye = false, swap = swap)
            val leftShift = if (leftFromTop) -amt else amt
            val rightShift = if (rightFromTop) -amt else amt
            renderer.setEyeShiftNormalized(leftShift, rightShift)
        }
        requestRender()
    }

    /**
     * Set per-eye letterbox padding as a pixel amount relative to a reference full-frame height.
     */
    fun setPerEyeLetterboxPx(amountPx: Float, referenceHeightPx: Float) {
        if (referenceHeightPx <= 0f) return
        val frac = (amountPx / referenceHeightPx).coerceIn(0f, 0.25f)
        queueEvent {
            renderer.perEyePadFrac = frac
        }
        requestRender()
    }

    /**
     * 0 = Auto, 1 = 16:9, 2 = 4:3, 3 = 21:9, 4 = 32:9, 5 = 1:1, 6 = 2.39:1 — and, outside the
     * button's cycle, [RESIZE_MODE_SOURCE_ASPECT] = a PC Link cast's own geometry.
     */
    fun updateResizeMode(mode: Int) {
        renderer.updateResizeMode(mode)
        requestRender()
    }

    /** How the film's colours are written; HDR ones are converted for the SDR screen. */
    fun setColorSource(source: HdrToneMap.Source) {
        if (renderer.colorSource == source) return
        renderer.colorSource = source
        post(::chooseLoad)
        requestRender()
    }

    /** What the film's name says of its pair: see [SourceLayoutRule.namesFullPair]. */
    fun setNamedFullPair(full: Boolean) {
        renderer.namedFullPair = full
        requestRender()
    }

    /** Tells the renderer the source video pixel dimensions so Auto mode preserves aspect. */
    fun updateVideoAspectRatio(width: Int, height: Int, pixelRatio: Float = 1f) {
        renderer.updateVideoAspectRatio(width, height, pixelRatio)
        requestRender()
    }

    /**
     * One small upright copy of the film's current picture, one eye of a pair. It is read once on
     * the GL thread; [ready] gets, on that thread, the work that makes the bitmap, to be run
     * elsewhere. Nothing is called when no frame has arrived yet.
     */
    fun requestStill(longSide: Int, ready: (() -> Bitmap?) -> Unit) {
        // Answered with the next picture the film draws: no extra frame is put on the screen.
        queueEvent { renderer.stillRequest = StillRequest(longSide, ready) }
    }

    /** The source changes: what was asked of the old film, and its last picture, are dropped. */
    fun forgetStill() {
        queueEvent {
            renderer.stillRequest = null
            renderer.hasFrame = false
        }
    }

    private class StillRequest(val longSide: Int, val ready: (() -> Bitmap?) -> Unit)

    /**
     * Toggle the depth-based stereo synthesis path. When enabled and a depth map has been
     * pushed via [setDepthMap], the renderer draws the source twice (one per eye) with a
     * per-pixel UV shift derived from depth — synthesising a stereo pair from a flat
     * 2D source. Inspired by nagadomi/nunif (iw3) backward-warp.
     */
    fun setLazy3dStereoEnabled(enabled: Boolean) {
        renderer.lazy3dStereoEnabled.set(enabled)
        if (!enabled) queueEvent { renderer.resetDepthSession() }
        post(::chooseLoad)
        requestRender()
    }

    /**
     * Tune the depth-to-disparity mapping.
     * @param divergence overall 3D strength as fraction of frame width (0..0.05 typical)
     * @param convergence screen-plane position in depth (0..1), pixels with d > convergence
     * appear in front of the screen, d < convergence behind it. 0.5 default.
     */
    fun setStereoParams(divergence: Float, convergence: Float) {
        renderer.stereoDivergence = divergence.coerceIn(0f, 0.1f)
        renderer.stereoConvergence = convergence.coerceIn(0f, 1f)
    }

    /**
     * Push a normalised depth map for the upcoming frames. [depthBytes] must be
     * width*height bytes, top row first, each in 0..255 (0 = farthest, 255 = nearest). Upload happens on
     * the GL thread; safe to call from any thread. [rect] is the part of the frame it belongs to.
     */
    fun setDepthMap(depthBytes: ByteArray, width: Int, height: Int, rect: DepthRect) {
        renderer.queueDepthUpdate(depthBytes, width, height, rect)
        requestRender()
    }

    /**
     * Register a callback that fires when the renderer has decoded a fresh source frame
     * and made a downsampled RGBA snapshot available for depth inference. Invocations are
     * paced internally (default ~30 Hz) to keep glReadPixels off the GL critical path.
     *
     * For the depth conversion it is the picture inside the film's black bars, and the last
     * argument says where in the frame that is. Otherwise it is the whole frame.
     *
     * Callback fires on the GL thread.
     */
    fun setOnFrameReadbackListener(listener: ((IntArray, Int, Int, Long, DepthRect) -> Unit)?) {
        renderer.frameReadbackListener = listener
    }

    /** What is known of the film's black bars, for the depth conversion. */
    fun setPictureBars(bars: PictureBars) {
        renderer.pictureBars = bars
    }

    /** The player is about to release a frame that belongs on the screen at [nanos]. One thread. */
    fun frameComesAt(nanos: Long) {
        // Nobody draws while the view is hidden: keep the newest ones.
        while (renderer.moments.size >= 16) renderer.moments.poll()
        renderer.released++
        // A film hands frames with their moments, a PC's desktop does not.
        renderer.castDesktop = false
        renderer.moments.add(FrameMoment(nanos, steps.shortest(nanos)))
    }

    /** For scripts/check_smoothness.sh: what became of the film's frames since the player began. */
    fun frameCounts(): String = "frames released=${renderer.released} drawn=${renderer.drawn} late=${renderer.late} uneven=${renderer.uneven} " +
        "at=${android.os.SystemClock.uptimeMillis()} hz=${display?.mode?.refreshRate ?: 0f}"

    /** The same for a PC's desktop, whose pictures name no moment. */
    fun pictureSteps(): String = renderer.shown.report()

    private class PendingDepth(val bytes: ByteArray, val width: Int, val height: Int, val rect: DepthRect)

    private class FrameMoment(val nanos: Long, val step: Long)
    private val steps = FrameSteps()

    /** Fires on the GL thread when depth is asked for again after both eyes had one picture. */
    fun setOnDepthResumedListener(listener: (() -> Unit)?) {
        renderer.onDepthResumed = listener
    }

    /**
     * Depth-readback pacing override: minimum interval between the source snapshots handed to
     * the depth worker. The thermal governor lengthens this when the device heats up — fewer
     * readbacks mean fewer NPU/GPU inferences (the worker is latest-only, so nothing queues),
     * while video keeps rendering at full rate with the most recent depth map.
     * [Long.MAX_VALUE] pauses readback entirely (last depth map stays frozen). Clamped so it
     * can never run faster than the default ~30 Hz.
     */
    fun setDepthReadbackIntervalNanos(nanos: Long) {
        renderer.readbackIntervalNanos = nanos.coerceAtLeast(READBACK_INTERVAL_NANOS)
    }

    private inner class OuToSbsRenderer : Renderer, SurfaceTexture.OnFrameAvailableListener {
        private var textureId: Int = 0
        private var surfaceTexture: SurfaceTexture? = null
        /** GL thread. */
        var stillRequest: StillRequest? = null
        var hasFrame = false
        @Volatile var surface: Surface? = null
            private set

        var onSurfaceReady: ((Surface) -> Unit)? = null
        val sbsEnabled = AtomicBoolean(false)
        val sourceIsSbs = AtomicBoolean(false)
        val swapEyes = AtomicBoolean(false)
        val duplicateMonoToSbs = AtomicBoolean(false)
        val oneEyeOnly = AtomicBoolean(false)
        val lazy3dStereoEnabled = AtomicBoolean(false)
        @Volatile var stereoDivergence: Float = 0.013f   // fallback; PlayerActivity sets LAZY3D_DIVERGENCE
        @Volatile var stereoConvergence: Float = 0.5f
        @Volatile var frameReadbackListener: ((IntArray, Int, Int, Long, DepthRect) -> Unit)? = null
        // Current depth-readback pacing; the thermal governor raises it (up to MAX_VALUE =
        // paused) to cool the device. Written from the main thread, read on the GL thread.
        @Volatile var readbackIntervalNanos: Long = READBACK_INTERVAL_NANOS

        private var program = 0
        private var aPosLoc = 0
        private var aTexLoc = 0
        private var uTexLoc = 0
        private var uTexMatrixLoc = 0
        private var uScaleLoc = 0
        private var uOffsetLoc = 0
        private var uMvpLoc = 0
        private var l3dMvpLoc = 0

        // World-fixed screen state. [frameView] is this frame's view matrix, or null to draw flat
        // (mode off, or no head data); [activeMvpLoc] is the uMvp of whichever program is bound.
        @Volatile var recenterPending = false
        @Volatile var smoothFollow = false
        @Volatile var screenScale = HeadLockMath.DEFAULT_SCREEN_SCALE
        /** This frame's `(ndcX, ndcY, rollDeg, scale)`, or null when drawn flat — see [onScreenPose]. */
        @Volatile var screenPose: FloatArray? = null
        private var yawVel = 0f
        private var pitchVel = 0f
        private var lastPoseNanos = 0L
        private var lastImuSession = Float.NaN
        private var yawZeroDeg = 0f
        private var pitchZeroDeg = 0f
        private var frameView: FloatArray? = null
        private var activeMvpLoc = 0
        private val identityMvp = VirtualDesktopMath.identity()
        private var uModelLoc = 0
        private var uCurveLoc = 0
        private var l3dModelLoc = 0
        private var l3dCurveLoc = 0
        private var activeModelLoc = 0
        private var activeCurveLoc = 0
        @Volatile var rollWithHead = false
        @Volatile var curved = false

        // --- Lazy 3D resources ---
        // Second shader program for stereo-from-depth (samples source + depth, shifts UV
        // per pixel by `(depth - convergence) * divergence * eyeSign`).
        private var lazy3dProgram = 0
        private var l3dPosLoc = 0
        private var l3dTexLoc = 0
        private var l3dSourceLoc = 0
        private var l3dDepthLoc = 0
        private var l3dTexMatrixLoc = 0
        private var l3dDivergenceLoc = 0
        private var l3dConvergenceLoc = 0
        private var l3dEyeSignLoc = 0
        private var l3dDepthTexelLoc = 0
        private var l3dDepthRectLoc = 0
        private var l3dDepthFadeLoc = 0

        // Depth-refine pass: a joint-bilateral + asymmetric smooth of the raw depth, using the
        // low-res source snapshot (readbackTextureId) as an edge guide. Snaps fuzzy MiDaS depth edges
        // onto real image edges (kills warp halos) and smooths more vertically than horizontally (so
        // depth discontinuities bend instead of tear). Output feeds the warp instead of the raw depth.
        private var bilateralProgram = 0
        private var blPosLoc = 0
        private var blTexLoc = 0
        private var blDepthLoc = 0
        private var blGuideLoc = 0
        private var blTexelLoc = 0
        private var procDepthTex: Int = 0
        private var procDepthFbo: Int = 0
        private var procW: Int = 0
        private var procH: Int = 0

        // Single-channel depth texture (re-uploaded each new inference, default 256x256).
        private var depthTextureId: Int = 0
        private var depthReady = false
        /** 2D→3D is on, but both eyes get one picture and no depth is asked for. GL thread. */
        private var depthPaused = false
        /** Fires once when depth inference resumes after [depthPaused]. GL thread. */
        @Volatile var onDepthResumed: (() -> Unit)? = null
        private var depthTexWidth: Int = 0
        private var depthTexHeight: Int = 0
        private val pendingDepth = AtomicReference<PendingDepth?>()
        /** The part of the frame the map in [depthTextureId] belongs to. */
        private var depthRect = DepthRect.FULL

        // Off-screen FBO used to snapshot the decoded source at low res (256x256) for the
        // depth model. Avoids reading back from the visible framebuffer (slow + wrong size).
        private var readbackFbo: Int = 0
        private var readbackTextureId: Int = 0
        private val readbackBuffer: ByteBuffer = ByteBuffer
            .allocateDirect(READBACK_SIZE * READBACK_SIZE * 4)
            // Fixed, not native: GL writes R, G, B, A as bytes, and [ReadbackPixels] relies on how
            // those four read back as one int.
            .order(ByteOrder.LITTLE_ENDIAN)
        private val readbackInts: IntBuffer = readbackBuffer.asIntBuffer()
        private val readbackPixels: IntArray = IntArray(READBACK_SIZE * READBACK_SIZE)
        private val depthReadbackGate = DepthReadbackGate()

        // The depth model's picture: every pixel is the mean of the film's pixels it covers, and
        // the black bars stay out. See [FRAG_DEPTH_INPUT].
        /** 0 until it is first needed, [NO_PROGRAM] when this device does not take it. */
        private var depthInputProgram = 0
        private var diPosLoc = 0
        private var diTexLoc = 0
        private var diSourceLoc = 0
        private var diTexMatrixLoc = 0
        private var diRectLoc = 0
        private var diTapsLoc = 0
        @Volatile var pictureBars = PictureBars()
        private val barsGate = DepthReadbackGate()
        private var barsShown = DepthRect.FULL
        /** Decoded frames that wait in the texture's queue. Each update takes one of them. */
        val framesWaiting = AtomicInteger(0)
        /** When the player wants each of them on the screen, see [frameComesAt]. */
        val moments = ConcurrentLinkedQueue<FrameMoment>()
        @Volatile var released = 0
        @Volatile var drawn = 0
        @Volatile var castDesktop = false
        /** The view's size. The surface may be smaller, see [PictureLoad]. */
        @Volatile var viewWidth = 0
        @Volatile var viewHeight = 0
        /** Drawn after their moment had passed. */
        @Volatile var late = 0
        /** Redrawn with the head: drawn at another distance from their moment than the frame before. */
        @Volatile var uneven = 0
        val shown = PictureSteps("shown")
        private var lastAhead = 0L
        /** The refresh this drawing is for. The clock at the time of drawing wavers by milliseconds. */
        @Volatile private var refreshNanos = 0L
        @Volatile private var refreshPeriod = 0L
        /** How long after a refresh the drawing begins, on average. */
        private var drawDelay = 0L

        fun onRefresh(nanos: Long) {
            refreshPeriod = FrameTiming.period(nanos - refreshNanos, refreshPeriod)
            refreshNanos = nanos
        }


        @Volatile private var leftEyeShiftNorm: Float = 0f
        @Volatile private var rightEyeShiftNorm: Float = 0f
        @Volatile var perEyePadFrac: Float = 0f
        @Volatile private var resizeMode: Int = 0
        /** See [SourceLayoutRule.namesFullPair]. */
        @Volatile var namedFullPair = false
        /** What the PC says about its pair, null when it does not say or this is not a cast. */
        @Volatile var castPacking: PcLinkPacking? = null
        @Volatile private var videoAspectRatio: Float = 16f / 9f
        // The same size in pixels, for [RESIZE_MODE_SOURCE_ASPECT]'s exact-integer fit
        // ([PcLinkFrameLayout]); 16:9 until told, like the ratio above, so the two never disagree.
        @Volatile private var videoWidth: Int = 16
        @Volatile private var videoHeight: Int = 9
        private val texMatrix = FloatArray(16)
        // Current on-screen surface size, so each frame can re-assert the full viewport before
        // the visible draw (the depth readback FBO render leaves the viewport at 256×256).
        private var surfaceWidth: Int = 0
        private var surfaceHeight: Int = 0

        // Fullscreen quad (two triangles)
        // The picture's own mesh: the same unit quad as [vertexData] cut into vertical strips,
        // so a curved screen has vertices to bend. Drawn flat it is indistinguishable from the quad.
        private val meshData: FloatBuffer = floatBufferOf(*FloatArray(MESH_VERTS * 4).also { m ->
            for (i in 0..MESH_COLS) {
                val u = i.toFloat() / MESH_COLS
                val x = u * 2f - 1f
                val o = i * 8
                m[o] = x; m[o + 1] = -1f; m[o + 2] = u; m[o + 3] = 0f
                m[o + 4] = x; m[o + 5] = 1f; m[o + 6] = u; m[o + 7] = 1f
            }
        })

        private val vertexData: FloatBuffer = floatBufferOf(
            // X,  Y,   U,  V (v=0 at bottom, v=1 at top)
            -1f, -1f, 0f, 0f,
            1f, -1f, 1f, 0f,
            -1f, 1f, 0f, 1f,
            1f, 1f, 1f, 1f,
        )

        override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
            // The EGL context was (re)created — every GL object id from any previous context is now
            // invalid. Programs/textures below are rebuilt explicitly; zero the LAZILY-created depth
            // ids so they get reallocated on next use instead of a stale id surviving a pause/resume
            // (which would make the size-unchanged fast-paths render to dead handles).
            depthReady = false
            depthTextureId = 0; depthTexWidth = 0; depthTexHeight = 0
            procDepthTex = 0; procDepthFbo = 0; procW = 0; procH = 0

            program = buildProgram(VERT_MVP, FRAG)
            aPosLoc = GLES20.glGetAttribLocation(program, "aPosition")
            aTexLoc = GLES20.glGetAttribLocation(program, "aTexCoord")
            uTexLoc = GLES20.glGetUniformLocation(program, "uTexture")
            uTexMatrixLoc = GLES20.glGetUniformLocation(program, "uTexMatrix")
            uScaleLoc = GLES20.glGetUniformLocation(program, "uScale")
            uOffsetLoc = GLES20.glGetUniformLocation(program, "uOffset")
            uMvpLoc = GLES20.glGetUniformLocation(program, "uMvp")
            uModelLoc = GLES20.glGetUniformLocation(program, "uModel")
            uCurveLoc = GLES20.glGetUniformLocation(program, "uCurve")

            // Lazy 3D shader program — separate so the hot non-3D path is undisturbed.
            lazy3dProgram = buildProgram(VERT_MVP, FRAG_LAZY3D)
            l3dPosLoc = GLES20.glGetAttribLocation(lazy3dProgram, "aPosition")
            l3dTexLoc = GLES20.glGetAttribLocation(lazy3dProgram, "aTexCoord")
            l3dSourceLoc = GLES20.glGetUniformLocation(lazy3dProgram, "uSource")
            l3dDepthLoc = GLES20.glGetUniformLocation(lazy3dProgram, "uDepth")
            l3dTexMatrixLoc = GLES20.glGetUniformLocation(lazy3dProgram, "uTexMatrix")
            l3dDivergenceLoc = GLES20.glGetUniformLocation(lazy3dProgram, "uDivergence")
            l3dConvergenceLoc = GLES20.glGetUniformLocation(lazy3dProgram, "uConvergence")
            l3dEyeSignLoc = GLES20.glGetUniformLocation(lazy3dProgram, "uEyeSign")
            l3dDepthRectLoc = GLES20.glGetUniformLocation(lazy3dProgram, "uDepthRect")
            l3dDepthFadeLoc = GLES20.glGetUniformLocation(lazy3dProgram, "uDepthFade")
            l3dDepthTexelLoc = GLES20.glGetUniformLocation(lazy3dProgram, "uDepthTexel")
            l3dMvpLoc = GLES20.glGetUniformLocation(lazy3dProgram, "uMvp")
            l3dModelLoc = GLES20.glGetUniformLocation(lazy3dProgram, "uModel")
            l3dCurveLoc = GLES20.glGetUniformLocation(lazy3dProgram, "uCurve")

            // Depth-refine (joint-bilateral) program — runs at depth resolution into an off-screen FBO.
            bilateralProgram = buildProgram(VERT, FRAG_DEPTH_REFINE)
            blPosLoc = GLES20.glGetAttribLocation(bilateralProgram, "aPosition")
            blTexLoc = GLES20.glGetAttribLocation(bilateralProgram, "aTexCoord")
            blDepthLoc = GLES20.glGetUniformLocation(bilateralProgram, "uDepth")
            blGuideLoc = GLES20.glGetUniformLocation(bilateralProgram, "uGuide")
            blTexelLoc = GLES20.glGetUniformLocation(bilateralProgram, "uTexel")

            depthInputProgram = 0

            android.util.Log.i("OuToSbsGlView", "GL framebuffer = $fbBitsPerChannel-bit/channel")

            // Even unused, the table needs a unit of its own: two kinds of sampler on one fail the draw.
            for (p in intArrayOf(program, lazy3dProgram)) {
                GLES20.glUseProgram(p)
                GLES20.glUniform1i(GLES20.glGetUniformLocation(p, "uToneMap"), TONE_MAP_UNIT)
                GLES20.glUniform1i(GLES20.glGetUniformLocation(p, "uNoise"), NOISE_UNIT)
            }
            GLES20.glUseProgram(0)
            setupDitherNoise()
            toneMapTexture = 0
            appliedColorSource = HdrToneMap.Source.SDR

            framesWaiting.set(0)
            moments.clear()
            depthReadbackGate.reset()
            hasFrame = false
            textureId = createOesTexture()
            // A new EGL context means the previous texture is gone, so the old pair is dead; free
            // its BufferQueue instead of waiting for GC (this runs on every pause/resume).
            runCatching { surface?.release() }
            runCatching { surfaceTexture?.release() }
            surfaceTexture = SurfaceTexture(textureId).also {
                it.setOnFrameAvailableListener(this)
            }
            surface = Surface(surfaceTexture)
            val surf = surface!!
            // Post callback to main thread to avoid touching ExoPlayer on GL thread
            Handler(Looper.getMainLooper()).post {
                onSurfaceReady?.invoke(surf)
            }

            // Off-screen FBO for the per-frame readback used to feed the depth model.
            // Allocated once, reused every readback.
            setupReadbackFbo()

            GLES20.glDisable(GLES20.GL_DEPTH_TEST)
            GLES20.glDisable(GLES20.GL_CULL_FACE)
            GLES20.glClearColor(0f, 0f, 0f, 1f)
        }

        @Volatile var colorSource = HdrToneMap.Source.SDR
        /** What the programs of this context are set to. */
        private var appliedColorSource = HdrToneMap.Source.SDR
        private var toneMapTexture = 0

        private fun applyColorSource() {
            val source = colorSource
            if (source == appliedColorSource) return
            appliedColorSource = source
            if (source != HdrToneMap.Source.SDR) {
                val size = HdrToneMap.SIZE
                val pixels = ByteBuffer.allocateDirect(size * size * size * 4).order(ByteOrder.nativeOrder())
                pixels.asIntBuffer().put(HdrToneMap.table(source))
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + TONE_MAP_UNIT)
                if (toneMapTexture == 0) {
                    val tex = IntArray(1)
                    GLES20.glGenTextures(1, tex, 0)
                    toneMapTexture = tex[0]
                }
                // Nothing else uses this unit, so the table stays bound.
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, toneMapTexture)
                GLES20.glTexImage2D(
                    GLES20.GL_TEXTURE_2D, 0, GLES30.GL_RGB10_A2, size * size, size, 0,
                    GLES20.GL_RGBA, GLES30.GL_UNSIGNED_INT_2_10_10_10_REV, pixels
                )
                // The shader mixes the points itself (forScreen) and reads each one as it is.
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_NEAREST)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_NEAREST)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            }
            for (p in intArrayOf(program, lazy3dProgram)) {
                GLES20.glUseProgram(p)
                GLES20.glUniform1f(
                    GLES20.glGetUniformLocation(p, "uHdr"), if (source == HdrToneMap.Source.SDR) 0f else 1f
                )
            }
            // Made anew with these colours.
            if (depthInputProgram > 0) GLES20.glDeleteProgram(depthInputProgram)
            depthInputProgram = 0
            GLES20.glUseProgram(0)
            android.util.Log.i("OuToSbsGlView", "Colours of the film: $source")
        }

        /** Nothing else uses its unit, so the noise stays bound for as long as the context lives. */
        private fun setupDitherNoise() {
            val tex = IntArray(1)
            GLES20.glGenTextures(1, tex, 0)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + NOISE_UNIT)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex[0])
            GLES20.glTexImage2D(
                GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, DitherNoise.SIZE, DitherNoise.SIZE, 0,
                GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, ByteBuffer.wrap(DitherNoise.pixels())
            )
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_NEAREST)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_NEAREST)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_REPEAT)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_REPEAT)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        }

        private fun setupReadbackFbo() {
            val tex = IntArray(1)
            GLES20.glGenTextures(1, tex, 0)
            readbackTextureId = tex[0]
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, readbackTextureId)
            GLES20.glTexImage2D(
                GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, READBACK_SIZE, READBACK_SIZE, 0,
                GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null
            )
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

            val fbo = IntArray(1)
            GLES20.glGenFramebuffers(1, fbo, 0)
            readbackFbo = fbo[0]
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, readbackFbo)
            GLES20.glFramebufferTexture2D(
                GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0,
                GLES20.GL_TEXTURE_2D, readbackTextureId, 0
            )
            val status = GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER)
            if (status != GLES20.GL_FRAMEBUFFER_COMPLETE) {
                android.util.Log.w("OuToSbsGlView", "Readback FBO not complete: 0x${status.toString(16)}")
            }
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        }

        /**
         * Queue a depth-map upload from any thread; the GL thread picks it up on the
         * next [onDrawFrame] before the lazy3d draw call. We don't allocate / bind GL
         * objects here because there's no guarantee we're on the GL thread.
         */
        fun queueDepthUpdate(bytes: ByteArray, w: Int, h: Int, rect: DepthRect) {
            pendingDepth.set(PendingDepth(bytes, w, h, rect))
        }

        /** GL thread. Keep the texture allocation, but never draw the previous film's map. */
        fun resetDepthSession() {
            pendingDepth.set(null)
            depthReady = false
            depthReadbackGate.reset()
        }

        /** Uploads any pending depth map to [depthTextureId]; returns true iff a new map was uploaded. */
        private fun consumePendingDepth(): Boolean {
            val pending = pendingDepth.getAndSet(null) ?: return false
            val bytes = pending.bytes
            val w = pending.width
            val h = pending.height
            if (w <= 0 || h <= 0 || bytes.size < w * h) return false
            depthRect = pending.rect
            val pixels = ByteBuffer.wrap(ReadbackPixels.flipRows(bytes, w, h))

            if (depthTextureId == 0 || w != depthTexWidth || h != depthTexHeight) {
                if (depthTextureId != 0) {
                    GLES20.glDeleteTextures(1, intArrayOf(depthTextureId), 0)
                }
                val t = IntArray(1)
                GLES20.glGenTextures(1, t, 0)
                depthTextureId = t[0]
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, depthTextureId)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
                depthTexWidth = w
                depthTexHeight = h
                GLES20.glTexImage2D(
                    GLES20.GL_TEXTURE_2D, 0, GLES20.GL_LUMINANCE, w, h, 0,
                    GLES20.GL_LUMINANCE, GLES20.GL_UNSIGNED_BYTE, pixels
                )
            } else {
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, depthTextureId)
                GLES20.glTexSubImage2D(
                    GLES20.GL_TEXTURE_2D, 0, 0, 0, w, h,
                    GLES20.GL_LUMINANCE, GLES20.GL_UNSIGNED_BYTE, pixels
                )
            }
            return true
        }

        /** (Re)allocate the depth-refine FBO + its RGBA8 colour texture at [w]x[h]. */
        private fun ensureProcDepth(w: Int, h: Int) {
            if (procDepthFbo != 0 && procW == w && procH == h) return
            if (procDepthTex != 0) { GLES20.glDeleteTextures(1, intArrayOf(procDepthTex), 0); procDepthTex = 0 }
            if (procDepthFbo != 0) { GLES20.glDeleteFramebuffers(1, intArrayOf(procDepthFbo), 0); procDepthFbo = 0 }
            val t = IntArray(1)
            GLES20.glGenTextures(1, t, 0)
            procDepthTex = t[0]
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, procDepthTex)
            // RGBA8 (LUMINANCE isn't colour-renderable as an FBO attachment); we read/write .r only.
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, w, h, 0,
                GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            val f = IntArray(1)
            GLES20.glGenFramebuffers(1, f, 0)
            procDepthFbo = f[0]
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, procDepthFbo)
            GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0,
                GLES20.GL_TEXTURE_2D, procDepthTex, 0)
            val status = GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            if (status != GLES20.GL_FRAMEBUFFER_COMPLETE) {
                android.util.Log.w("OuToSbsGlView", "Depth-refine FBO incomplete: 0x${status.toString(16)} — using raw depth")
                GLES20.glDeleteTextures(1, intArrayOf(procDepthTex), 0); procDepthTex = 0
                GLES20.glDeleteFramebuffers(1, intArrayOf(procDepthFbo), 0); procDepthFbo = 0
                procW = 0; procH = 0
                return
            }
            procW = w; procH = h
        }

        /**
         * Joint-bilateral + asymmetric smooth of the freshly-uploaded raw depth into [procDepthTex],
         * guided by the low-res source snapshot. Run only when a new depth map arrived. Self-contained:
         * binds its own FBO/program/textures and restores the viewport + default texture unit after.
         */
        private fun refineDepth() {
            if (bilateralProgram == 0 || depthTextureId == 0 || readbackTextureId == 0) return
            if (depthTexWidth <= 0 || depthTexHeight <= 0) return
            ensureProcDepth(depthTexWidth, depthTexHeight)
            if (procDepthFbo == 0) return

            val savedViewport = IntArray(4)
            GLES20.glGetIntegerv(GLES20.GL_VIEWPORT, savedViewport, 0)
            val savedProgram = IntArray(1)
            GLES20.glGetIntegerv(GLES20.GL_CURRENT_PROGRAM, savedProgram, 0)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, procDepthFbo)
            GLES20.glViewport(0, 0, procW, procH)
            GLES20.glUseProgram(bilateralProgram)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, depthTextureId)
            GLES20.glUniform1i(blDepthLoc, 0)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, readbackTextureId)
            GLES20.glUniform1i(blGuideLoc, 1)
            GLES20.glUniform2f(blTexelLoc, 1f / procW, 1f / procH)
            vertexData.position(0)
            GLES20.glEnableVertexAttribArray(blPosLoc)
            GLES20.glVertexAttribPointer(blPosLoc, 2, GLES20.GL_FLOAT, false, 16, vertexData)
            vertexData.position(2)
            GLES20.glEnableVertexAttribArray(blTexLoc)
            GLES20.glVertexAttribPointer(blTexLoc, 2, GLES20.GL_FLOAT, false, 16, vertexData)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            // Leave GL state exactly as we found it so the visible draw is never affected
            // (truly self-contained): disable our attrib arrays, unbind both 2D units, restore the
            // framebuffer, viewport and program.
            GLES20.glDisableVertexAttribArray(blPosLoc)
            GLES20.glDisableVertexAttribArray(blTexLoc)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)        // unit 1 (currently active)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)        // unit 0
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            GLES20.glViewport(savedViewport[0], savedViewport[1], savedViewport[2], savedViewport[3])
            GLES20.glUseProgram(savedProgram[0])
        }

        /**
         * Render the current SurfaceTexture frame into the small readback FBO, then
         * glReadPixels into a Java IntArray and hand it to the listener. Paced — at most
         * one capture every [readbackIntervalNanos] (default ≈30 Hz; lengthened by the
         * thermal governor when the device runs hot). Called from onDrawFrame before the
         * visible draw, so it never delays a real frame more than the readback itself
         * takes (~1 ms at 256x256).
         */
        private fun maybeReadbackFrame(newDecoderFrame: Boolean) {
            val listener = frameReadbackListener ?: return
            val now = System.nanoTime()
            if (!depthReadbackGate.shouldCapture(newDecoderFrame, now, readbackIntervalNanos)) return

            // Save the on-screen viewport: rendering into the readback FBO changes the (global)
            // GL viewport to 256×256, and if we don't put it back the following on-screen draw
            // squeezes the whole picture into a tiny square at the bottom-left.
            val savedViewport = IntArray(4)
            GLES20.glGetIntegerv(GLES20.GL_VIEWPORT, savedViewport, 0)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, readbackFbo)
            GLES20.glViewport(0, 0, READBACK_SIZE, READBACK_SIZE)
            var rect = DepthRect.FULL
            if (lazy3dStereoEnabled.get() && depthInputReady()) {
                val bars = pictureBars
                rect = bars.rect
                val looked = barsGate.shouldCapture(true, now, PictureBars.INTERVAL_NANOS)
                if (looked) {
                    // The bars are looked for in the whole frame, also when they are cut already.
                    drawDepthInput(DepthRect.FULL)
                    readBack()
                    rect = bars.add(readbackPixels, READBACK_SIZE)
                    if (rect != barsShown) {
                        barsShown = rect
                        android.util.Log.i("OuToSbsGlView", "Depth from this part of the frame: $rect")
                    }
                }
                // Read again also after a look: a paused film that is searched has this one frame only.
                if (!looked || rect != DepthRect.FULL) {
                    drawDepthInput(rect)
                    readBack()
                }
            } else {
                drawSnapshot()
                readBack()
            }
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            // Restore the on-screen viewport clobbered by the FBO render above.
            GLES20.glViewport(savedViewport[0], savedViewport[1], savedViewport[2], savedViewport[3])

            // Defensive copy so the worker can hold this snapshot while the next readback
            // overwrites our own internal `readbackPixels`.
            listener.invoke(readbackPixels.copyOf(), READBACK_SIZE, READBACK_SIZE, now, rect)
        }

        private fun readBack() {
            readbackBuffer.rewind()
            GLES20.glReadPixels(
                0, 0, READBACK_SIZE, READBACK_SIZE,
                GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, readbackBuffer
            )
            ReadbackPixels.rgbaToArgb(readbackInts, readbackPixels, READBACK_SIZE)
        }

        /** Makes the program when it is first needed. A device that refuses it gets the plain snapshot. */
        private fun depthInputReady(): Boolean {
            if (depthInputProgram == 0) {
                val p = try {
                    buildProgram(VERT, FRAG_DEPTH_INPUT)
                } catch (e: RuntimeException) {
                    android.util.Log.w("OuToSbsGlView", "No averaged picture for the depth: ${e.message}")
                    depthInputProgram = NO_PROGRAM
                    return false
                }
                diPosLoc = GLES20.glGetAttribLocation(p, "aPosition")
                diTexLoc = GLES20.glGetAttribLocation(p, "aTexCoord")
                diSourceLoc = GLES20.glGetUniformLocation(p, "uSource")
                diTexMatrixLoc = GLES20.glGetUniformLocation(p, "uTexMatrix")
                diRectLoc = GLES20.glGetUniformLocation(p, "uRect")
                diTapsLoc = GLES20.glGetUniformLocation(p, "uTaps")
                GLES20.glUseProgram(p)
                GLES20.glUniform1i(GLES20.glGetUniformLocation(p, "uToneMap"), TONE_MAP_UNIT)
                GLES20.glUniform1f(
                    GLES20.glGetUniformLocation(p, "uHdr"), if (appliedColorSource == HdrToneMap.Source.SDR) 0f else 1f
                )
                depthInputProgram = p
            }
            return depthInputProgram != NO_PROGRAM
        }

        /** [rect] of the frame, made small without leaving out pixels. */
        private fun drawDepthInput(rect: DepthRect) {
            GLES20.glUseProgram(depthInputProgram)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureId)
            GLES20.glUniform1i(diSourceLoc, 0)
            GLES20.glUniformMatrix4fv(diTexMatrixLoc, 1, false, texMatrix, 0)
            GLES20.glUniform4f(diRectLoc, rect.left, rect.glBottom, rect.width, rect.height)
            GLES20.glUniform2f(
                diTapsLoc, depthInputTaps(videoWidth * rect.width, 8), depthInputTaps(videoHeight * rect.height, 5)
            )
            vertexData.position(0)
            GLES20.glEnableVertexAttribArray(diPosLoc)
            GLES20.glVertexAttribPointer(diPosLoc, 2, GLES20.GL_FLOAT, false, 16, vertexData)
            vertexData.position(2)
            GLES20.glEnableVertexAttribArray(diTexLoc)
            GLES20.glVertexAttribPointer(diTexLoc, 2, GLES20.GL_FLOAT, false, 16, vertexData)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        }

        /** One look at the film takes in two pixels each way. */
        private fun depthInputTaps(pixels: Float, most: Int): Float =
            kotlin.math.ceil(pixels / READBACK_SIZE / 2f).coerceIn(1f, most.toFloat())

        /** The whole frame, one look for each pixel: for the search for a stereo pair. */
        private fun drawSnapshot() {
            // Re-use the main passthrough shader (uniform uScale=1, uOffset=0)
            GLES20.glUseProgram(program)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureId)
            GLES20.glUniform1i(uTexLoc, 0)
            GLES20.glUniformMatrix4fv(uTexMatrixLoc, 1, false, texMatrix, 0)
            GLES20.glUniform2f(uScaleLoc, 1f, 1f)
            GLES20.glUniform2f(uOffsetLoc, 0f, 0f)
            GLES20.glUniformMatrix4fv(uMvpLoc, 1, false, identityMvp, 0)
            GLES20.glUniformMatrix4fv(uModelLoc, 1, false, identityMvp, 0)
            GLES20.glUniform1f(uCurveLoc, 0f)
            vertexData.position(0)
            GLES20.glEnableVertexAttribArray(aPosLoc)
            GLES20.glVertexAttribPointer(aPosLoc, 2, GLES20.GL_FLOAT, false, 16, vertexData)
            vertexData.position(2)
            GLES20.glEnableVertexAttribArray(aTexLoc)
            GLES20.glVertexAttribPointer(aTexLoc, 2, GLES20.GL_FLOAT, false, 16, vertexData)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        }

        /**
         * Draws one eye of the current frame into a small buffer of its own and reads it back.
         * Once for a film: the buffer is made and dropped here.
         */
        private fun readStill(request: StillRequest) {
            val pair = sbsEnabled.get()
            val sbs = sourceIsSbs.get()
            val aspect = if (pair) SourceLayoutRule.eyeAspect(videoAspectRatio, sbs, namedFullPair) else videoAspectRatio
            if (!(aspect > 0f)) return
            val long = request.longSide
            val width = if (aspect >= 1f) long else (long * aspect).toInt().coerceAtLeast(1)
            val height = if (aspect >= 1f) (long / aspect).toInt().coerceAtLeast(1) else long

            val viewport = IntArray(4)
            GLES20.glGetIntegerv(GLES20.GL_VIEWPORT, viewport, 0)
            val tex = IntArray(1)
            val fbo = IntArray(1)
            GLES20.glGenTextures(1, tex, 0)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex[0])
            GLES20.glTexImage2D(
                GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, width, height, 0,
                GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null
            )
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glGenFramebuffers(1, fbo, 0)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo[0])
            GLES20.glFramebufferTexture2D(
                GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, tex[0], 0
            )
            var bytes: ByteBuffer? = null
            if (GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) == GLES20.GL_FRAMEBUFFER_COMPLETE) {
                GLES20.glViewport(0, 0, width, height)
                GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
                GLES20.glUseProgram(program)
                GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureId)
                GLES20.glUniform1i(uTexLoc, 0)
                GLES20.glUniformMatrix4fv(uTexMatrixLoc, 1, false, texMatrix, 0)
                // Of a pair: the left half, or the upper one (the top is v = 1).
                val scaleX = if (pair && sbs) 0.5f else 1f
                val scaleY = if (pair && !sbs) 0.5f else 1f
                val offsetY = if (pair && !sbs) 0.5f else 0f
                GLES20.glUniform2f(
                    uScaleLoc,
                    FrameSplit.scale(texMatrix, 0, videoWidth, scaleX),
                    FrameSplit.scale(texMatrix, 1, videoHeight, scaleY)
                )
                GLES20.glUniform2f(
                    uOffsetLoc,
                    FrameSplit.offset(texMatrix, 0, videoWidth, scaleX, 0f),
                    FrameSplit.offset(texMatrix, 1, videoHeight, scaleY, offsetY)
                )
                GLES20.glUniformMatrix4fv(uMvpLoc, 1, false, identityMvp, 0)
                GLES20.glUniformMatrix4fv(uModelLoc, 1, false, identityMvp, 0)
                GLES20.glUniform1f(uCurveLoc, 0f)
                vertexData.position(0)
                GLES20.glEnableVertexAttribArray(aPosLoc)
                GLES20.glVertexAttribPointer(aPosLoc, 2, GLES20.GL_FLOAT, false, 16, vertexData)
                vertexData.position(2)
                GLES20.glEnableVertexAttribArray(aTexLoc)
                GLES20.glVertexAttribPointer(aTexLoc, 2, GLES20.GL_FLOAT, false, 16, vertexData)
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
                bytes = ByteBuffer.allocateDirect(width * height * 4).order(ByteOrder.LITTLE_ENDIAN)
                GLES20.glReadPixels(0, 0, width, height, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, bytes)
            }
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            GLES20.glDeleteFramebuffers(1, fbo, 0)
            GLES20.glDeleteTextures(1, tex, 0)
            GLES20.glViewport(viewport[0], viewport[1], viewport[2], viewport[3])
            val read = bytes ?: return
            request.ready {
                val pixels = IntArray(width * height)
                ReadbackPixels.rgbaToArgb(read.asIntBuffer(), pixels, width)
                Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
            }
        }

        /**
         * Stereo from depth: split the viewport, draw each eye via the lazy3d shader, which
         * shifts source UVs by `(depth - convergence) * divergence * eyeSign`. The depth
         * texture must have been uploaded via [queueDepthUpdate] at least once.
         */
        private fun drawStereoFromDepth() {
            val viewport = IntArray(4)
            GLES20.glGetIntegerv(GLES20.GL_VIEWPORT, viewport, 0)
            val eyeW = viewport[2] / 2

            // Per-eye letterbox at the picked ratio, or the film's own in Auto. The lazy3d
            // quad spans 0..1 UV, so drawing into a smaller rect just scales the whole source +
            // depth into it; the uncovered margin stays black from the per-frame clear.
            val leftRect = pictureRect(viewport[0], viewport[1], eyeW, viewport[3], Packing.MONO)
            val rightRect = pictureRect(viewport[0] + eyeW, viewport[1], eyeW, viewport[3], Packing.MONO)

            GLES20.glUseProgram(lazy3dProgram)
            activeMvpLoc = l3dMvpLoc
            activeModelLoc = l3dModelLoc
            activeCurveLoc = l3dCurveLoc
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureId)
            GLES20.glUniform1i(l3dSourceLoc, 0)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
            // Prefer the joint-bilateral-refined depth; fall back to the raw upload until it exists.
            val depthTex = if (procDepthTex != 0) procDepthTex else depthTextureId
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, depthTex)
            GLES20.glUniform1i(l3dDepthLoc, 1)
            GLES20.glUniformMatrix4fv(l3dTexMatrixLoc, 1, false, texMatrix, 0)
            GLES20.glUniform1f(l3dDivergenceLoc, stereoDivergence)
            GLES20.glUniform1f(l3dConvergenceLoc, stereoConvergence)
            GLES20.glUniform2f(l3dDepthTexelLoc, 1f / maxOf(depthTexWidth, 1), 1f / maxOf(depthTexHeight, 1))
            GLES20.glUniform4f(l3dDepthRectLoc, depthRect.left, depthRect.glBottom, depthRect.width, depthRect.height)
            // No soft edge where the picture reaches the side of the frame.
            GLES20.glUniform2f(
                l3dDepthFadeLoc,
                if (depthRect.width < 1f) maxOf(depthTexWidth, 1) / 3f else 1e6f,
                if (depthRect.height < 1f) maxOf(depthTexHeight, 1) / 3f else 1e6f,
            )

            meshData.position(0)
            GLES20.glEnableVertexAttribArray(l3dPosLoc)
            GLES20.glVertexAttribPointer(l3dPosLoc, 2, GLES20.GL_FLOAT, false, 16, meshData)
            meshData.position(2)
            GLES20.glEnableVertexAttribArray(l3dTexLoc)
            GLES20.glVertexAttribPointer(l3dTexLoc, 2, GLES20.GL_FLOAT, false, 16, meshData)

            // Left eye — sign -1 → a near pixel is taken from its left and so drawn further right,
            // as the left eye sees it.
            // Swapped eyes exchange the two signs, so each eye is shown the other's view; the
            // rects stay with the physical eye (see StereoEyeSwap).
            val swap = swapEyes.get()
            placeEye(leftRect, viewport[0], viewport[1], eyeW, viewport[3])
            GLES20.glUniform1f(l3dEyeSignLoc, StereoEyeSwap.lazy3dEyeSign(leftEye = true, swap = swap))
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, MESH_VERTS)
            // Right eye — sign +1.
            placeEye(rightRect, viewport[0] + eyeW, viewport[1], eyeW, viewport[3])
            GLES20.glUniform1f(l3dEyeSignLoc, StereoEyeSwap.lazy3dEyeSign(leftEye = false, swap = swap))
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, MESH_VERTS)
            GLES20.glViewport(viewport[0], viewport[1], viewport[2], viewport[3])

            // Restore default active texture so other paths aren't accidentally affected.
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        }

        override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
            surfaceWidth = width
            surfaceHeight = height
            GLES20.glViewport(0, 0, width, height)
        }

        override fun onDrawFrame(gl: GL10?) {
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
            applyColorSource()
            // Redrawn with the head on every refresh, the film's next frame has to wait here for its
            // moment. Otherwise it is drawn now and the display is told when to show it.
            val redrawn = redrawnWithHead()
            if (redrawn) {
                val delay = System.nanoTime() - refreshNanos
                if (delay in 0..refreshPeriod) drawDelay += (delay - drawDelay) / 32
            }
            val next = moments.peek()
            val newDecoderFrame = framesWaiting.get() > 0 && !(redrawn && next != null &&
                FrameTiming.tooEarly(next.nanos, next.step, refreshNanos, refreshPeriod, drawDelay))
            if (newDecoderFrame) surfaceTexture?.let {
                // One frame for each drawing, but never fall behind: when the moment of the next one
                // has come too, it takes the place of this one. A PC's desktop names no moments, and
                // its newest frame is always the one to show.
                do {
                    it.updateTexImage()
                    while ((moments.peek()?.nanos ?: Long.MAX_VALUE) <= it.timestamp) moments.poll()
                } while (framesWaiting.decrementAndGet() > 0 &&
                    !FrameTiming.isAhead(moments.peek()?.nanos ?: 0L, System.nanoTime()))
                it.getTransformMatrix(texMatrix)
                hasFrame = true
                shown.mark()
                if (next != null) {
                    drawn++
                    if (it.timestamp < System.nanoTime()) late++
                    if (redrawn) {
                        val ahead = it.timestamp - refreshNanos
                        if (kotlin.math.abs(ahead - lastAhead) > refreshPeriod / 2) uneven++
                        lastAhead = ahead
                    }
                }
            }

            stillRequest?.takeIf { hasFrame }?.let {
                stillRequest = null
                readStill(it)
            }

            // Pick up any new depth map pushed from the depth worker since the last frame,
            // and snapshot the current decoded frame into the readback FBO so the worker
            // can run depth on it. Both are no-ops when Lazy 3D is off.
            val lazy3d = lazy3dStereoEnabled.get()
            // The search for a stereo pair looks at the same snapshots (see StereoFrameDetector).
            if (!lazy3d) maybeReadbackFrame(newDecoderFrame)
            if (lazy3d) {
                // Capture the source guide (frame N) first, then upload + refine the latest available
                // depth (computed from ~frame N-1 — async, never blocking on inference). The bilateral
                // edge-snap thus uses the freshest pixels; on fast motion the ~1-frame guide/depth
                // offset can slightly mis-snap edges — an accepted real-time trade-off (conservative
                // disparity + the forgiving luma-range weight keep it minor).
                // One picture for both eyes needs no depth. Back to a pair, the last map is of
                // another scene, and a paused film has no new frame to ask for one.
                val pair = !oneEyeOnly.get()
                val pairAgain = pair && depthPaused
                depthPaused = !pair
                if (pairAgain) {
                    pendingDepth.set(null)
                    depthReady = false
                    depthReadbackGate.reset()
                    onDepthResumed?.invoke()
                }
                if (pair) maybeReadbackFrame(newDecoderFrame || pairAgain)
                if (consumePendingDepth()) {
                    refineDepth()
                    depthReady = true
                }
            }

            // Always (re)assert the full on-screen viewport before the visible draw. The depth
            // readback renders into a 256×256 FBO; any stale/sub-full viewport here would shrink
            // the whole picture into a corner. Cheap insurance that makes that bug impossible.
            if (surfaceWidth > 0 && surfaceHeight > 0) {
                GLES20.glViewport(0, 0, surfaceWidth, surfaceHeight)
            }

            // This frame's head pose, read once so both eyes are drawn from the same instant. Null
            // (mode off, or the glasses are not reporting) means every placeEye below falls back
            // to the plain viewport rect — the picture head-fixed, exactly as before.
            val pose = if (worldFixed) orientationProvider?.invoke() else null
            frameView = if (pose != null && pose.size >= 3) {
                val now = System.nanoTime()
                val dt = if (lastPoseNanos == 0L) 0f else (now - lastPoseNanos) / 1e9f
                lastPoseNanos = now
                // A new IMU session starts again from zero: the old reference would put the
                // screen off to the side.
                if (pose.size >= 4 && pose[3] != lastImuSession) {
                    lastImuSession = pose[3]
                    recenterPending = true
                }
                if (recenterPending) {
                    recenterPending = false
                    yawVel = 0f
                    pitchVel = 0f
                    yawZeroDeg = pose[0]
                    pitchZeroDeg = pose[1]
                } else if (smoothFollow) {
                    val f = HeadLockMath.follow(
                        yawZeroDeg, pitchZeroDeg, yawVel, pitchVel, pose[0], pose[1], dt,
                        roughness = if (pose.size > 4) pose[4] else 0f
                    )
                    yawZeroDeg = f[0]
                    pitchZeroDeg = f[1]
                    yawVel = f[2]
                    pitchVel = f[3]
                }
                // Tilt lock: leaving the roll out of the view makes the screen lean with the head
                // (for watching lying on one side) instead of holding the room's horizon.
                VirtualDesktopMath.viewMatrix(
                    pose[0], pose[1], if (rollWithHead) 0f else pose[2], yawZeroDeg, pitchZeroDeg
                )
            } else {
                lastPoseNanos = 0L
                // No head data while pinned: the stream stopped, and a restart counts from zero.
                // Take a new reference when the data comes back.
                if (worldFixed) recenterPending = true
                null
            }
            screenPose = frameView?.let { v ->
                // One eye's viewport: half the panel whenever the picture is drawn per eye. Lazy 3D
                // draws per eye only once a depth map exists; before that it draws full screen.
                val perEye = (lazy3d && depthReady && depthTextureId != 0 && !oneEyeOnly.get()) ||
                    (sbsEnabled.get() && !oneEyeOnly.get()) || duplicateMonoToSbs.get()
                val eyeW = if (perEye) surfaceWidth / 2 else surfaceWidth
                if (eyeW <= 0 || surfaceHeight <= 0 || pose == null) null
                else HeadLockMath.screenCentreNdc(v, eyeW, surfaceHeight, pixelAspectFor(eyeW))
                    ?.let { c ->
                        floatArrayOf(
                            c[0], c[1], if (rollWithHead) 0f else pose[2], screenScale,
                            // In the view's pixels: what is moved by this is not drawn smaller.
                            (if (perEye) viewWidth / 2 else viewWidth).toFloat(), viewHeight.toFloat()
                        )
                    }
            }

            GLES20.glUseProgram(program)
            activeMvpLoc = uMvpLoc
            activeModelLoc = uModelLoc
            activeCurveLoc = uCurveLoc
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureId)
            GLES20.glUniform1i(uTexLoc, 0)

            // Lazy 3D depth path takes priority over OU/SBS/duplicate — when on AND a depth
            // map has actually arrived, draw synthesised stereo. Until the first depth map
            // is available we fall through to the normal path so the picture is never blank.
            if (lazy3d && depthReady && depthTextureId != 0 && !oneEyeOnly.get()) {
                drawStereoFromDepth()
            } else if (sbsEnabled.get() && oneEyeOnly.get()) {
                drawOneEye()
            } else if (sbsEnabled.get()) {
                if (sourceIsSbs.get()) {
                    drawSbsSource()
                } else {
                    drawOuToSbs()
                }
            } else {
                if (duplicateMonoToSbs.get()) {
                    drawMonoToSbs()
                } else {
                    drawFullScreen()
                }
            }

            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, 0)
            // placeEye's per-eye clip must not outlive the frame: glClear honours the scissor.
            GLES20.glDisable(GLES20.GL_SCISSOR_TEST)

            // A screen that is redrawn with the head is not held back, or the head runs ahead of it.
            val stamp = surfaceTexture?.timestamp ?: 0L
            EGLExt.eglPresentationTimeANDROID(
                EGL14.eglGetCurrentDisplay(), EGL14.eglGetCurrentSurface(EGL14.EGL_DRAW),
                FrameTiming.presentAt(newDecoderFrame && frameView == null, stamp, System.nanoTime())
            )
            if (framesWaiting.get() > 0 && !redrawn) requestRender()
        }

        /**
         * Says where the next quad goes: [rect] inside the eye viewport ([eyeX], [eyeY], [eyeW],
         * [eyeH]). The single place the flat and the world-fixed paths differ.
         *
         * Flat: the viewport *is* the rect and the quad fills it, as this renderer always drew.
         * World-fixed: the viewport is the whole eye, clipped to it so a screen that has slid
         * sideways cannot spill into the other eye's half, and the quad is carried to the rect's
         * place in the world and viewed through the head ([HeadLockMath.mvp]).
         */
        private fun placeEye(rect: FitRect, eyeX: Int, eyeY: Int, eyeW: Int, eyeH: Int) {
            val view = frameView
            if (view == null) {
                GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
                GLES20.glViewport(rect.x, rect.y, rect.width, rect.height)
                GLES20.glUniformMatrix4fv(activeMvpLoc, 1, false, identityMvp, 0)
                GLES20.glUniformMatrix4fv(activeModelLoc, 1, false, identityMvp, 0)
                GLES20.glUniform1f(activeCurveLoc, 0f)
                return
            }
            GLES20.glViewport(eyeX, eyeY, eyeW, eyeH)
            GLES20.glEnable(GLES20.GL_SCISSOR_TEST)
            GLES20.glScissor(eyeX, eyeY, eyeW, eyeH)
            val pa = pixelAspectFor(eyeW)
            val model = HeadLockMath.modelMatrix(
                rect.x, rect.y, rect.width, rect.height, eyeX, eyeY, eyeW, eyeH, screenScale, pixelAspect = pa
            )
            val mvp = HeadLockMath.viewProj(view, eyeW, eyeH, pixelAspect = pa)
            GLES20.glUniformMatrix4fv(activeMvpLoc, 1, false, mvp, 0)
            GLES20.glUniformMatrix4fv(activeModelLoc, 1, false, model, 0)
            GLES20.glUniform1f(activeCurveLoc, if (curved) HeadLockMath.CURVE else 0f)
        }

        /** [HeadLockMath.eyePixelAspect] for a viewport [eyeW] wide: per-eye means half the panel. */
        private fun pixelAspectFor(eyeW: Int): Float =
            HeadLockMath.eyePixelAspect(eyeW * 2 <= surfaceWidth + 1, surfaceWidth, surfaceHeight)

        // Which half each physical eye samples is the one question [StereoEyeSwap] answers; the
        // eye's own rect, letterbox and vertical shift are untouched by the swap (see drawEyeFromOu).
        private fun drawOuToSbs() {
            val swap = swapEyes.get()
            drawEyeFromOu(left = true, fromTopHalf = StereoEyeSwap.ouFromTopHalf(leftEye = true, swap = swap))
            drawEyeFromOu(left = false, fromTopHalf = StereoEyeSwap.ouFromTopHalf(leftEye = false, swap = swap))
        }

        private fun drawSbsSource() {
            val swap = swapEyes.get()
            drawEyeFromSbs(left = true, useRightHalf = StereoEyeSwap.sbsUseRightHalf(leftEye = true, swap = swap))
            drawEyeFromSbs(left = false, useRightHalf = StereoEyeSwap.sbsUseRightHalf(leftEye = false, swap = swap))
        }

        private fun drawFullScreen() {
            val viewport = IntArray(4)
            GLES20.glGetIntegerv(GLES20.GL_VIEWPORT, viewport, 0)
            // Auto is the film's own shape, with black bars where the screen's differs.
            val fit = if (resizeMode == RESIZE_MODE_SOURCE_ASPECT) {
                // A cast: the frame is the desktop, fitted at its own shape.
                castRect(viewport, sbs = false, eye = 0)
            } else {
                pictureRect(viewport[0], viewport[1], viewport[2], viewport[3], Packing.MONO)
            }
            placeEye(fit, viewport[0], viewport[1], viewport[2], viewport[3])
            drawTexture(1f, 1f, 0f, 0f)
            GLES20.glViewport(viewport[0], viewport[1], viewport[2], viewport[3])
        }

        /** One picture of the pair over the whole screen, for a screen that both eyes see. */
        private fun drawOneEye() {
            val viewport = IntArray(4)
            GLES20.glGetIntegerv(GLES20.GL_VIEWPORT, viewport, 0)
            val sbs = sourceIsSbs.get()
            val rect = pictureRect(
                viewport[0], viewport[1], viewport[2], viewport[3], if (sbs) Packing.SBS else Packing.OU
            )
            placeEye(rect, viewport[0], viewport[1], viewport[2], viewport[3])
            if (sbs) drawTexture(0.5f, 1f, 0f, 0f) else drawTexture(1f, 0.5f, 0f, 0.5f)
            GLES20.glViewport(viewport[0], viewport[1], viewport[2], viewport[3])
        }

        private fun drawMonoToSbs() {
            val viewport = IntArray(4)
            GLES20.glGetIntegerv(GLES20.GL_VIEWPORT, viewport, 0)
            val eyeWidth = viewport[2] / 2

            val l: FitRect
            val r: FitRect
            if (resizeMode == RESIZE_MODE_SOURCE_ASPECT) {
                // A cast: the desktop at its own shape, to the exact pixel, once for each eye.
                val eyes = PcLinkFrameLayout.monoForEachEye(videoWidth, videoHeight, viewport[2], viewport[3])
                    .map { FitRect(viewport[0] + it.x, viewport[1] + it.y, it.width, it.height) }
                l = eyes[0]
                r = eyes[1]
            } else {
                l = pictureRect(viewport[0], viewport[1], eyeWidth, viewport[3], Packing.MONO)
                r = pictureRect(viewport[0] + eyeWidth, viewport[1], eyeWidth, viewport[3], Packing.MONO)
            }
            placeEye(l, viewport[0], viewport[1], eyeWidth, viewport[3])
            drawTexture(1f, 1f, 0f, 0f)

            placeEye(r, viewport[0] + eyeWidth, viewport[1], eyeWidth, viewport[3])
            drawTexture(1f, 1f, 0f, 0f)

            GLES20.glViewport(viewport[0], viewport[1], viewport[2], viewport[3])
        }

        private fun drawEyeFromOu(left: Boolean, fromTopHalf: Boolean) {
            val viewport = IntArray(4)
            GLES20.glGetIntegerv(GLES20.GL_VIEWPORT, viewport, 0)

            val eyeWidth = viewport[2] / 2
            val eyeX = if (left) viewport[0] else viewport[0] + eyeWidth

            val rect = pictureRect(eyeX, viewport[1], eyeWidth, viewport[3], Packing.OU)

            val area = FitRect(eyeX, viewport[1], eyeWidth, viewport[3])
            val shown = PictureFit.shifted(rect, area, perEyePadFrac, up = fromTopHalf)
            placeEye(shown, eyeX, viewport[1], eyeWidth, viewport[3])

            val shift = if (left) leftEyeShiftNorm else rightEyeShiftNorm
            val base = if (fromTopHalf) 0.5f else 0f
            val offsetY = if (fromTopHalf) base - shift else base + shift

            drawTexture(1f, 0.5f, 0f, offsetY)

            GLES20.glViewport(viewport[0], viewport[1], viewport[2], viewport[3])
        }

        private fun drawEyeFromSbs(left: Boolean, useRightHalf: Boolean) {
            val viewport = IntArray(4)
            GLES20.glGetIntegerv(GLES20.GL_VIEWPORT, viewport, 0)

            val eyeWidth = viewport[2] / 2
            val eyeX = if (left) viewport[0] else viewport[0] + eyeWidth

            // A cast: each half of the pair is one eye, fitted into its half of the panel at the
            // desktop's shape — which is not sourceAspect / 2 when the server has squeezed both
            // eyes into the desktop's own width, as it does as readily as doubling it, saying
            // "sbs" for both. Fitting a half to its pixel aspect is what put a square-ish desktop
            // in each eye (issue #13); see [PcLinkFrameLayout].
            val rect = if (resizeMode == RESIZE_MODE_SOURCE_ASPECT) {
                castRect(viewport, sbs = true, eye = if (left) 0 else 1)
            } else {
                pictureRect(eyeX, viewport[1], eyeWidth, viewport[3], Packing.SBS)
            }

            placeEye(rect, eyeX, viewport[1], eyeWidth, viewport[3])

            val offsetX = if (useRightHalf) 0.5f else 0f
            drawTexture(0.5f, 1f, offsetX, 0f)

            GLES20.glViewport(viewport[0], viewport[1], viewport[2], viewport[3])
        }

        private fun drawTexture(scaleX: Float, scaleY: Float, offsetX: Float, offsetY: Float) {
            GLES20.glUniformMatrix4fv(uTexMatrixLoc, 1, false, texMatrix, 0)
            val w = videoWidth
            val h = videoHeight
            GLES20.glUniform2f(
                uScaleLoc,
                FrameSplit.scale(texMatrix, 0, w, scaleX),
                FrameSplit.scale(texMatrix, 1, h, scaleY)
            )
            GLES20.glUniform2f(
                uOffsetLoc,
                FrameSplit.offset(texMatrix, 0, w, scaleX, offsetX),
                FrameSplit.offset(texMatrix, 1, h, scaleY, offsetY)
            )
            meshData.position(0)
            GLES20.glEnableVertexAttribArray(aPosLoc)
            GLES20.glVertexAttribPointer(aPosLoc, 2, GLES20.GL_FLOAT, false, 16, meshData)
            meshData.position(2)
            GLES20.glEnableVertexAttribArray(aTexLoc)
            GLES20.glVertexAttribPointer(aTexLoc, 2, GLES20.GL_FLOAT, false, 16, meshData)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, MESH_VERTS)
        }

        /** The film's picture in the area at [x], [y] that one eye has: see [PictureFit]. */
        private fun pictureRect(x: Int, y: Int, width: Int, height: Int, packing: Packing): FitRect =
            PictureFit.place(FitRect(x, y, width, height), resizeMode, videoAspectRatio, packing, pixelAspectFor(width), namedFullPair)

        /**
         * [RESIZE_MODE_SOURCE_ASPECT]: where a cast lands, from [PcLinkFrameLayout], placed in
         * [viewport] — [eye] 0 is the only draw of a mono frame or the left half of a pair, 1 the
         * right half.
         */
        private fun castRect(viewport: IntArray, sbs: Boolean, eye: Int): FitRect {
            val r = PcLinkFrameLayout.eyeRects(videoWidth, videoHeight, sbs, viewport[2], viewport[3], castPacking)[eye]
            return FitRect(viewport[0] + r.x, viewport[1] + r.y, r.width, r.height)
        }

        fun updateResizeMode(mode: Int) {
            resizeMode = mode
        }

        fun updateVideoAspectRatio(width: Int, height: Int, pixelRatio: Float) {
            if (width > 0 && height > 0) {
                videoAspectRatio = frameShape(width, height, pixelRatio)
                videoWidth = width
                videoHeight = height
            }
        }

        fun setEyeShiftNormalized(left: Float, right: Float) {
            leftEyeShiftNorm = left
            rightEyeShiftNorm = right
        }

        override fun onFrameAvailable(surfaceTexture: SurfaceTexture?) {
            framesWaiting.incrementAndGet()
            // Called on Binder thread; request render on GL thread. A screen redrawn with the head
            // takes it on a refresh: a drawing in between would only be thrown away.
            if (!redrawnWithHead()) this@OuToSbsGlView.requestRender()
        }

        private fun createOesTexture(): Int {
            val tex = IntArray(1)
            GLES20.glGenTextures(1, tex, 0)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, tex[0])
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, 0)
            return tex[0]
        }

        private fun buildProgram(vertSrc: String, fragSrc: String): Int {
            val vs = compileShader(GLES20.GL_VERTEX_SHADER, vertSrc)
            val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fragSrc)
            val prog = GLES20.glCreateProgram()
            GLES20.glAttachShader(prog, vs)
            GLES20.glAttachShader(prog, fs)
            GLES20.glLinkProgram(prog)
            val status = IntArray(1)
            GLES20.glGetProgramiv(prog, GLES20.GL_LINK_STATUS, status, 0)
            if (status[0] == 0) {
                val log = GLES20.glGetProgramInfoLog(prog)
                GLES20.glDeleteProgram(prog)
                throw RuntimeException("GL link error: $log")
            }
            GLES20.glDeleteShader(vs)
            GLES20.glDeleteShader(fs)
            return prog
        }

        private fun compileShader(type: Int, src: String): Int {
            val shader = GLES20.glCreateShader(type)
            GLES20.glShaderSource(shader, src)
            GLES20.glCompileShader(shader)
            val status = IntArray(1)
            GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
            if (status[0] == 0) {
                val log = GLES20.glGetShaderInfoLog(shader)
                GLES20.glDeleteShader(shader)
                throw RuntimeException("GL compile error: $log")
            }
            return shader
        }
    }
}

private const val TONE_MAP_UNIT = 2
private const val NOISE_UNIT = 3

private fun floatBufferOf(vararg floats: Float): FloatBuffer =
    ByteBuffer.allocateDirect(floats.size * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .apply {
            put(floats)
            position(0)
        }

private const val VERT = """
attribute vec4 aPosition;
attribute vec2 aTexCoord;
varying vec2 vTexCoord;
void main() {
  gl_Position = aPosition;
  vTexCoord = aTexCoord;
}
"""

/** [VERT] with a transform: identity draws the quad over the viewport, as [VERT] does. */
private const val VERT_MVP = """
attribute vec4 aPosition;
attribute vec2 aTexCoord;
varying vec2 vTexCoord;
uniform mat4 uMvp;
uniform mat4 uModel;
uniform float uCurve;
void main() {
  // The quad is first put where it belongs in the world (uModel; identity when drawn flat), then
  // optionally wrapped onto a cylinder around the viewer (uCurve = 1/radius, 0 = flat), then
  // viewed and projected (uMvp; identity when drawn flat). See HeadLockMath.bend.
  vec4 p = uModel * aPosition;
  if (uCurve > 0.0) {
    float t = p.x * uCurve;
    p.x = sin(t) / uCurve;
    p.z = p.z + (1.0 - cos(t)) / uCurve;
  }
  gl_Position = uMvp * p;
  vTexCoord = aTexCoord;
}
"""

private const val NO_PROGRAM = -1

/** The side of the depth model's picture. */
private const val READBACK_SIZE = 256

private const val TONE_MAP_GLSL = """// The film's colours for this screen, see HdrToneMap: squares of the table side by side, one for
// each blue level. A colour is mixed from four points of its cell (tetrahedral interpolation), so
// that a grey is mixed from greys only. A mix of all eight also takes in strongly coloured points
// and draws rings in the bright parts of the picture.
uniform mediump sampler2D uToneMap;
uniform float uHdr;
vec3 tablePoint(vec3 p) {
  return texture2D(uToneMap, vec2((p.b * 33.0 + p.r + 0.5) / 1089.0, (p.g + 0.5) / 33.0)).rgb;
}
vec3 forScreen(vec3 c) {
  if (uHdr < 0.5) return c;
  c = clamp(c, 0.0, 1.0) * 32.0;
  vec3 cell = min(floor(c), 31.0);
  vec3 f = c - cell;
  // From the first corner of the cell to the last, one colour at a time, the largest part first.
  vec3 ge = step(f.gbr, f);
  vec3 lt = 1.0 - ge;
  vec3 first = min(ge, lt.brg);
  vec3 two = max(ge, lt.brg);
  float hi = max(f.r, max(f.g, f.b));
  float lo = min(f.r, min(f.g, f.b));
  float mid = f.r + f.g + f.b - hi - lo;
  return tablePoint(cell) * (1.0 - hi) + tablePoint(cell + first) * (hi - mid)
      + tablePoint(cell + two) * (mid - lo) + tablePoint(cell + 1.0) * lo;
}
"""

// A triangular-PDF dither of one step of 8 bits. The framebuffer may hold 10 bits, but the link to
// the glasses and most panels carry 8, and the system need not dither on the way down. Pure black
// and pure white get no noise, so that black stays off on an OLED panel. The noise itself is read
// from a texture (DitherNoise): worked out here it was the dearest part of a frame.
private const val DITHER_GLSL = """uniform mediump sampler2D uNoise;
vec3 dithered(vec3 c) {
  vec3 noise = texture2D(uNoise, gl_FragCoord.xy / ${DitherNoise.SIZE}.0).rgb * 2.0 - 1.0;
  vec3 room = clamp(min(c, 1.0 - c) * 255.0, 0.0, 1.0);
  return c + noise * room / 255.0;
}
"""

private const val FRAG = """
#extension GL_OES_EGL_image_external : require
precision highp float;
varying vec2 vTexCoord;
// A sampler is lowp by default, too coarse for a 10-bit film on some GPUs.
uniform mediump samplerExternalOES uTexture;
${TONE_MAP_GLSL}${DITHER_GLSL}uniform mat4 uTexMatrix;
uniform vec2 uScale;
uniform vec2 uOffset;
void main() {
  // Apply SurfaceTexture transform first to account for decoder orientation,
  // then crop to top/bottom half in the transformed texture space. uOffset counts from the
  // picture's own edge inside the decoder's buffer (FrameSplit).
  vec2 tc = (uTexMatrix * vec4(vTexCoord, 0.0, 1.0)).xy;
  vec2 finalTc = tc * uScale + uOffset;
  vec3 col = forScreen(texture2D(uTexture, finalTc).rgb);
  gl_FragColor = vec4(dithered(col), 1.0);
}
"""

/**
 * Lazy 3D stereo-from-depth shader.
 *
 * Adapted from the backward-warp idea in nagadomi/nunif (iw3): for each output pixel,
 * we sample the source at a UV shifted by `(depth - convergence) * divergence * eyeSign`.
 * Foreground pixels (depth ≈ 1) shift more, background (depth ≈ 0) shift little; left and
 * right eyes shift in opposite directions, giving the brain a stereo cue.
 *
 * Edge dilation: depth maps from monocular networks tend to be slightly fuzzy at object
 * boundaries, which manifests as a "halo" of background pixels bleeding around foreground
 * silhouettes after warp. A 3-tap max filter (here, also iw3-style) expands the foreground
 * mask by one texel so the silhouette wins, hiding most of the halo without needing
 * forward-warp hole-filling.
 *
 * Convergence is the depth value that maps to zero disparity (the "screen plane"): pixels
 * with d > convergence pop out, d < convergence sink in.
 */
private const val FRAG_LAZY3D = """
#extension GL_OES_EGL_image_external : require
precision highp float;
varying vec2 vTexCoord;
uniform mediump samplerExternalOES uSource;
uniform sampler2D uDepth;
${TONE_MAP_GLSL}uniform mat4 uTexMatrix;
uniform float uDivergence;
uniform float uConvergence;
uniform float uEyeSign;     // -1 left, +1 right
uniform vec2 uDepthTexel;   // 1/depthSize; step for the foreground-dilation taps
uniform vec4 uDepthRect;    // the part of the frame the depth belongs to: left, bottom, width, height
uniform vec2 uDepthFade;    // 1/width of the soft edge between that part and the black bars
${DITHER_GLSL}void main() {
  vec2 tcSrc = (uTexMatrix * vec4(vTexCoord, 0.0, 1.0)).xy;
  // Horizontal foreground dilation (max over neighbours): widens the nearer object's
  // silhouette so it covers the disocclusion band the warp opens along edges — the main
  // source of the "smear/halo at object borders". Span ±3 depth-texels ≈ the max disparity
  // at the current divergence, so the foreground edge wins instead of stretched background.
  // A stronger effect opens wider bands.
  // The reach is a share of the frame, so in a narrower part it is more of the map.
  float dpx = uDepthTexel.x * max(1.0, uDivergence / 0.017) / uDepthRect.z;
  vec2 at = (vTexCoord - uDepthRect.xy) / uDepthRect.zw;
  float d = texture2D(uDepth, at).r;
  d = max(d, texture2D(uDepth, at + vec2(dpx, 0.0)).r);
  d = max(d, texture2D(uDepth, at - vec2(dpx, 0.0)).r);
  d = max(d, texture2D(uDepth, at + vec2(2.0 * dpx, 0.0)).r);
  d = max(d, texture2D(uDepth, at - vec2(2.0 * dpx, 0.0)).r);
  d = max(d, texture2D(uDepth, at + vec2(3.0 * dpx, 0.0)).r);
  d = max(d, texture2D(uDepth, at - vec2(3.0 * dpx, 0.0)).r);
  // The black bars, and a subtitle in them, stay on the screen plane.
  vec2 inside = clamp((0.5 - abs(at - 0.5)) * uDepthFade, 0.0, 1.0);
  d = mix(uConvergence, d, inside.x * inside.y);
  // Signed depth around the screen plane: + = nearer (pops out), - = farther (recedes).
  float dn = d - uConvergence;
  // Asymmetric comfort: recession (behind the screen) is the less comfortable direction on
  // far-focus glasses AND opens the widest disocclusions, so compress it relative to pop-out.
  // A stronger setting grows mostly towards the viewer: eyes do not turn outwards.
  if (dn < 0.0) dn *= 0.7 * sqrt(0.017 / max(uDivergence, 0.017));
  float disparity = dn * uDivergence * uEyeSign;
  // Hard safety clamp on per-eye shift (fraction of width) so a depth outlier can't tear the
  // image. ±0.045 leaves headroom for the boosted per-model divergence (V-Model runs at
  // ~0.02 divergence; the old ±0.03 would have silently eaten part of that gain).
  disparity = clamp(disparity, -0.045, 0.045);
  vec2 sampleUv = tcSrc + vec2(disparity, 0.0);
  vec3 col = forScreen(texture2D(uSource, sampleUv).rgb);
  // Past the side of the frame there is nothing to show; the last column would be smeared over it.
  float u = vTexCoord.x + disparity;
  col *= smoothstep(-0.001, 0.0, u) * (1.0 - smoothstep(1.0, 1.001, u));
  gl_FragColor = vec4(dithered(col), 1.0);
}
"""

/**
 * The picture for the depth model, which is far smaller than the film. With one look for each
 * pixel most of the film's pixels were left out, and grain or a slow pan changed which ones: the
 * model saw a flickering picture and gave a flickering depth. Here each pixel is a mean over its
 * whole cell.
 */
private const val FRAG_DEPTH_INPUT = """
#extension GL_OES_EGL_image_external : require
precision highp float;
varying vec2 vTexCoord;
uniform mediump samplerExternalOES uSource;
${TONE_MAP_GLSL}uniform mat4 uTexMatrix;
uniform vec4 uRect;   // the part of the frame: left, bottom, width, height
uniform vec2 uTaps;   // looks across and up in one cell, at most 8 x 5
void main() {
  vec3 sum = vec3(0.0);
  for (int j = 0; j < 5; j++) {
    if (float(j) >= uTaps.y) break;
    for (int i = 0; i < 8; i++) {
      if (float(i) >= uTaps.x) break;
      vec2 off = ((vec2(float(i), float(j)) + 0.5) / uTaps - 0.5) / ${READBACK_SIZE}.0;
      vec2 at = uRect.xy + (vTexCoord + off) * uRect.zw;
      sum += texture2D(uSource, (uTexMatrix * vec4(at, 0.0, 1.0)).xy).rgb;
    }
  }
  gl_FragColor = vec4(forScreen(sum / (uTaps.x * uTaps.y)), 1.0);
}
"""

/**
 * Depth-refine shader: a 5×5 joint-bilateral on the raw depth, guided by the low-res source
 * snapshot, run once per new inference into an off-screen FBO at depth resolution.
 *
 *  - Range weight uses the *guide* luma, so depth only blends across pixels of similar colour →
 *    fuzzy MiDaS depth edges snap onto the real image edges, killing the warp's halo/ghosting.
 *  - Spatial weight is asymmetric (wider vertical SY than horizontal SX) → smooths depth more
 *    vertically, so horizontal depth discontinuities bend into gradients (fewer tears/holes after
 *    warp) without smearing horizontal disparity.
 */
private const val FRAG_DEPTH_REFINE = """
precision highp float;
varying vec2 vTexCoord;
uniform sampler2D uDepth;   // raw normalised depth (.r)
uniform sampler2D uGuide;   // low-res source snapshot (RGBA) — edge guide
uniform vec2 uTexel;        // 1/depthSize
const float SX = 1.2;       // horizontal spatial sigma (texels)
const float SY = 2.2;       // vertical spatial sigma — wider (asymmetric smooth)
const float SR = 0.10;      // luma range sigma — joint-bilateral edge-snap
float luma(vec2 uv) {
  vec3 c = texture2D(uGuide, uv).rgb;
  return dot(c, vec3(0.299, 0.587, 0.114));
}
void main() {
  float cL = luma(vTexCoord);
  float sumW = 0.0;
  float sumD = 0.0;
  for (int dy = -2; dy <= 2; dy++) {
    for (int dx = -2; dx <= 2; dx++) {
      vec2 off = vec2(float(dx), float(dy)) * uTexel;
      float dd = texture2D(uDepth, vTexCoord + off).r;
      float ll = luma(vTexCoord + off);
      float ws = exp(-(float(dx * dx) / (2.0 * SX * SX) + float(dy * dy) / (2.0 * SY * SY)));
      float wr = exp(-((ll - cL) * (ll - cL)) / (2.0 * SR * SR));
      float w = ws * wr;
      sumW += w;
      sumD += w * dd;
    }
  }
  gl_FragColor = vec4(vec3(clamp(sumD / max(sumW, 1e-4), 0.0, 1.0)), 1.0);
}
"""

/** Vertical strips in the picture's mesh — enough that a curved screen's edge reads as a curve. */
private const val MESH_COLS = 48
private const val MESH_VERTS = (MESH_COLS + 1) * 2
// Default (and fastest) readback pacing, ~30 Hz. The runtime interval can only be lengthened
// from here — see setDepthReadbackIntervalNanos (thermal throttling).
private const val READBACK_INTERVAL_NANOS = 33_000_000L

/**
 * A PC Link cast's own geometry — [PcLinkFrameLayout]: a mono frame is fitted to its own shape,
 * letterboxed rather than stretched; a side-by-side pair has each half fitted into its eye the
 * same way, at the desktop's shape.
 *
 * Deliberately outside the 0..6 the player's aspect button cycles through: those are a viewer's
 * overrides for a film whose container lies about its shape, and 0 is "auto", the film's own shape.
 *
 * A cast has one true shape, the desktop's, and it is known exactly: a 16:10 Mac desktop on a 16:9
 * pair of glasses must not arrive squashed.
 *
 * A *pair* is the one place the frame's shape is not the desktop's: the server packs the two eyes
 * at full width (32:9) or squeezed into the source's own width (16:9, two 8:9 halves) and calls
 * both `"sbs"`, so fitting a half to its own pixel aspect made a square-ish eye (issue #13). The
 * desktop's shape is read back off the frame's width first — [PcLinkFrameLayout.eyeShape] — and
 * it is that which each eye is fitted to.
 */
const val RESIZE_MODE_SOURCE_ASPECT = 7
