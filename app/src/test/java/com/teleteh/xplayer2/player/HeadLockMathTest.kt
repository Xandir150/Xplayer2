package com.teleteh.xplayer2.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.tan

/** JVM tests for the film player's world-fixed screen geometry ([HeadLockMath]). */
class HeadLockMathTest {

    private val eps = 1e-3f

    /** Clip → NDC for the quad corner ([qx], [qy]). */
    private fun ndc(m: FloatArray, qx: Float, qy: Float): FloatArray {
        val c = VirtualDesktopMath.transformPoint(m, qx, qy, 0f)
        return floatArrayOf(c[0] / c[3], c[1] / c[3])
    }

    private fun still() = VirtualDesktopMath.viewMatrix(0f, 0f, 0f)

    @Test
    fun `a still head at full scale lands on the same pixels as the flat path`() {
        // Right eye of a 3840x1080 panel, picture letterboxed to 1920x804 inside it.
        val m = HeadLockMath.mvp(still(), 1920, 138, 1920, 804, 1920, 0, 1920, 1080, screenScale = 1f)
        val bl = ndc(m, -1f, -1f)
        val tr = ndc(m, 1f, 1f)
        assertEquals(-1f, bl[0], eps)
        assertEquals(1f, tr[0], eps)
        assertEquals(-804f / 1080f, bl[1], eps)
        assertEquals(804f / 1080f, tr[1], eps)
    }

    @Test
    fun `an off-centre rect keeps its offset`() {
        // Quarter-size rect in the eye's top-right corner.
        val m = HeadLockMath.mvp(still(), 960, 540, 960, 540, 0, 0, 1920, 1080, screenScale = 1f)
        val bl = ndc(m, -1f, -1f)
        val tr = ndc(m, 1f, 1f)
        assertEquals(0f, bl[0], eps); assertEquals(0f, bl[1], eps)
        assertEquals(1f, tr[0], eps); assertEquals(1f, tr[1], eps)
    }

    @Test
    fun `the default scale shrinks the screen about straight ahead`() {
        val m = HeadLockMath.mvp(still(), 0, 0, 1920, 1080, 0, 0, 1920, 1080)
        val tr = ndc(m, 1f, 1f)
        assertEquals(HeadLockMath.DEFAULT_SCREEN_SCALE, tr[0], eps)
        assertEquals(HeadLockMath.DEFAULT_SCREEN_SCALE, tr[1], eps)
        val c = ndc(m, 0f, 0f)
        assertEquals(0f, c[0], eps); assertEquals(0f, c[1], eps)
    }

    @Test
    fun `turning the head left slides the screen right by the matching angle`() {
        val view = VirtualDesktopMath.viewMatrix(10f, 0f, 0f)   // yaw+ = head turned left
        val m = HeadLockMath.mvp(view, 0, 0, 1920, 1080, 0, 0, 1920, 1080)
        val c = ndc(m, 0f, 0f)
        val tanH = tan(Math.toRadians(HeadLockMath.EYE_HFOV_DEG / 2.0)).toFloat()
        assertEquals(tan(Math.toRadians(10.0)).toFloat() / tanH, c[0], eps)
        assertEquals(0f, c[1], eps)
    }

    @Test
    fun `looking down slides the screen up`() {
        val view = VirtualDesktopMath.viewMatrix(0f, 5f, 0f)    // pitch+ = looking down
        val c = ndc(HeadLockMath.mvp(view, 0, 0, 1920, 1080, 0, 0, 1920, 1080), 0f, 0f)
        assertEquals(0f, c[0], eps)
        assertTrue("screen should rise, was ${c[1]}", c[1] > 0.1f)
    }

    @Test
    fun `the overlay anchor follows the screen centre and vanishes behind the viewer`() {
        val c = HeadLockMath.screenCentreNdc(VirtualDesktopMath.viewMatrix(10f, 0f, 0f), 1920, 1080)!!
        val tanH = tan(Math.toRadians(HeadLockMath.EYE_HFOV_DEG / 2.0)).toFloat()
        assertEquals(tan(Math.toRadians(10.0)).toFloat() / tanH, c[0], eps)
        assertEquals(0f, c[1], eps)
        assertEquals(null, HeadLockMath.screenCentreNdc(VirtualDesktopMath.viewMatrix(180f, 0f, 0f), 1920, 1080))
    }

    // --- half SBS --------------------------------------------------------------------------------

    @Test
    fun `only a per-eye draw on an ordinary panel has stretched pixels`() {
        assertEquals(2f, HeadLockMath.eyePixelAspect(perEye = true, panelW = 1920, panelH = 1080), eps)
        assertEquals(1f, HeadLockMath.eyePixelAspect(perEye = true, panelW = 3840, panelH = 1080), eps)
        assertEquals(1f, HeadLockMath.eyePixelAspect(perEye = false, panelW = 1920, panelH = 1080), eps)
    }

    @Test
    fun `half SBS moves the screen by the same angles as full SBS`() {
        // Same head pose, same physical eye; one drawn 1920 wide, one squeezed into 960.
        val view = VirtualDesktopMath.viewMatrix(7f, 4f, 0f)
        val full = HeadLockMath.screenCentreNdc(view, 1920, 1080)!!
        val half = HeadLockMath.screenCentreNdc(view, 960, 1080, pixelAspect = 2f)!!
        assertEquals(full[0], half[0], eps)
        assertEquals(full[1], half[1], eps)
    }

    @Test
    fun `half SBS still lands on the flat path's pixels when the head is still`() {
        val m = HeadLockMath.mvp(still(), 960, 0, 960, 1080, 960, 0, 960, 1080, screenScale = 1f, pixelAspect = 2f)
        assertEquals(1f, ndc(m, 1f, 1f)[0], eps)
        assertEquals(1f, ndc(m, 1f, 1f)[1], eps)
    }

    // --- curved screen ---------------------------------------------------------------------------

    @Test
    fun `flat stays flat and the centre of a curved screen does not move`() {
        assertEquals(0.3f, HeadLockMath.bend(0.3f, -1f, 0f)[0], eps)
        val c = HeadLockMath.bend(0f, -1f, HeadLockMath.CURVE)
        assertEquals(0f, c[0], eps); assertEquals(-1f, c[1], eps)
    }

    @Test
    fun `every column of the curved screen is the same distance from the viewer`() {
        for (x in listOf(-1.2f, -0.4f, 0.25f, 0.9f)) {
            val b = HeadLockMath.bend(x, -1f, HeadLockMath.CURVE)
            assertEquals(1f, kotlin.math.sqrt(b[0] * b[0] + b[1] * b[1]), eps)
        }
    }

    @Test
    fun `view-projection times model is the full transform`() {
        val view = VirtualDesktopMath.viewMatrix(12f, -5f, 3f)
        val model = HeadLockMath.modelMatrix(100, 50, 800, 600, 0, 0, 1920, 1080)
        val vp = HeadLockMath.viewProj(view, 1920, 1080)
        val split = FloatArray(16)
        VirtualDesktopMath.multiplyMM(split, vp, model)
        assertTrue(VirtualDesktopMath.approxEquals(split, HeadLockMath.mvp(view, 100, 50, 800, 600, 0, 0, 1920, 1080)))
    }

    // --- screen size -----------------------------------------------------------------------------

    @Test
    fun `size steps land on round notches and stop at the ends`() {
        assertEquals(0.9f, HeadLockMath.stepScreenScale(0.85f, 0), eps)   // 0.85 snaps up to a notch
        assertEquals(1.0f, HeadLockMath.stepScreenScale(0.9f, 1), eps)
        assertEquals(0.8f, HeadLockMath.stepScreenScale(0.9f, -1), eps)
        assertEquals(HeadLockMath.MAX_SCREEN_SCALE, HeadLockMath.stepScreenScale(2.5f, 1), eps)
        assertEquals(HeadLockMath.MIN_SCREEN_SCALE, HeadLockMath.stepScreenScale(0.4f, -1), eps)
    }

    @Test
    fun `a larger scale makes the screen overflow the field of view`() {
        val m = HeadLockMath.mvp(still(), 0, 0, 1920, 1080, 0, 0, 1920, 1080, screenScale = 1.5f)
        assertEquals(1.5f, ndc(m, 1f, 1f)[0], eps)
    }

    // --- smooth follow ---------------------------------------------------------------------------

    /** Hold the head at ([yaw], [pitch]) for [seconds] at 60 Hz; returns the final follow state. */
    private fun hold(yaw: Float, pitch: Float, seconds: Float, start: FloatArray = floatArrayOf(0f, 0f, 0f, 0f)): FloatArray {
        var s = start
        repeat((seconds * 60).toInt()) {
            s = HeadLockMath.follow(s[0], s[1], s[2], s[3], yaw, pitch, 1f / 60f)
        }
        return s
    }

    @Test
    fun `inside the dead zone the screen does not move`() {
        val r = hold(1.5f, -1f, 2f)
        assertEquals(0f, r[0], eps); assertEquals(0f, r[1], eps)
        assertEquals(0f, r[2], eps); assertEquals(0f, r[3], eps)
    }

    @Test
    fun `it settles in front of the head, at the edge of the dead zone`() {
        val r = hold(30f, 10f, 8f)
        assertEquals(30f - HeadLockMath.FOLLOW_DEAD_DEG, r[0], 0.05f)
        assertEquals(10f - HeadLockMath.FOLLOW_DEAD_DEG, r[1], 0.05f)
        assertEquals(0f, r[2], 0.05f)
    }

    @Test
    fun `it sets off gently and never overshoots`() {
        var s = floatArrayOf(0f, 0f, 0f, 0f)
        var prevSpeed = 0f
        var maxJump = 0f
        var maxYaw = 0f
        repeat(600) {
            s = HeadLockMath.follow(s[0], s[1], s[2], s[3], 30f, 0f, 1f / 60f)
            maxJump = maxOf(maxJump, kotlin.math.abs(s[2] - prevSpeed))
            prevSpeed = s[2]
            maxYaw = maxOf(maxYaw, s[0])
        }
        // Speed builds up over many frames: no single frame changes it by more than a few deg/s.
        assertTrue("speed jumped by $maxJump deg/s in one frame", maxJump < 3f)
        assertTrue("overshot to $maxYaw", maxYaw <= 30f - HeadLockMath.FOLLOW_DEAD_DEG + 0.01f)
    }

    @Test
    fun `a quick glance leaves the screen well behind`() {
        // A quarter of a second after the head snaps 20° left the screen has barely begun to move.
        val r = hold(20f, 0f, 0.25f)
        assertTrue("moved ${r[0]}", r[0] > 0f && r[0] < 4f)
    }

    @Test
    fun `in a rough ride the screen ignores more and follows later`() {
        // 4 degrees off: past the calm dead zone, inside the rough one.
        var calm = floatArrayOf(0f, 0f, 0f, 0f)
        var rough = floatArrayOf(0f, 0f, 0f, 0f)
        repeat(120) {
            calm = HeadLockMath.follow(calm[0], calm[1], calm[2], calm[3], 4f, 0f, 1f / 60f)
            rough = HeadLockMath.follow(rough[0], rough[1], rough[2], rough[3], 4f, 0f, 1f / 60f, roughness = 1f)
        }
        assertTrue("calm should have started after it, was ${calm[0]}", calm[0] > 0.5f)
        assertEquals(0f, rough[0], eps)

        // A real turn of the head is still followed, just more slowly.
        var far = floatArrayOf(0f, 0f, 0f, 0f)
        var farCalm = floatArrayOf(0f, 0f, 0f, 0f)
        repeat(60) {
            far = HeadLockMath.follow(far[0], far[1], far[2], far[3], 30f, 0f, 1f / 60f, roughness = 1f)
            farCalm = HeadLockMath.follow(farCalm[0], farCalm[1], farCalm[2], farCalm[3], 30f, 0f, 1f / 60f)
        }
        assertTrue(far[0] > 1f && far[0] < farCalm[0])
    }

    @Test
    fun `follow takes the short way round the 180 seam`() {
        val r = hold(-165f, 0f, 0.5f, floatArrayOf(170f, 0f, 0f, 0f))
        assertTrue("moved forward through the seam, was ${r[0]}", r[0] > 170f || r[0] < -165f)
    }

    @Test
    fun `re-centring on the current pose puts the screen dead ahead again`() {
        val view = VirtualDesktopMath.viewMatrix(37f, -12f, 0f, yawZeroDeg = 37f, pitchZeroDeg = -12f)
        val c = ndc(HeadLockMath.mvp(view, 0, 0, 1920, 1080, 0, 0, 1920, 1080), 0f, 0f)
        assertEquals(0f, c[0], eps); assertEquals(0f, c[1], eps)
    }
}
