package com.teleteh.xplayer2.player

import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

/**
 * Geometry for the film player's world-fixed screen ([OuToSbsGlView.setWorldFixed]) — the 3-DoF
 * "screen stays put when the head turns" mode. Pure math, JVM-tested; matrices are column-major
 * and share every convention with [VirtualDesktopMath], whose view and projection it reuses.
 *
 * The renderer already knows where each eye's picture goes on the panel: a pixel rect inside that
 * eye's half. Rather than invent a second layout, this turns that same rect into a plane one unit
 * in front of the viewer that covers exactly the angles the rect covers on the panel. Seen through
 * an identity head it therefore lands on the very pixels the flat path would have used — aspect
 * modes, per-eye shifts and letterboxing included — and a head rotation is the only new thing.
 */
object HeadLockMath {

    /** Physical per-eye horizontal FOV, same figure and reasoning as the PC Link desktop. */
    const val EYE_HFOV_DEG = VirtualDesktopGlView.DEFAULT_EYE_HFOV_DEG

    /**
     * How much of its head-locked size the screen keeps once pinned. Below 1 so its edges sit
     * inside the field of view: a screen that fills the panel edge to edge gives the eye nothing
     * to see standing still, and any head movement at all clips it.
     */
    const val DEFAULT_SCREEN_SCALE = 0.85f

    /**
     * The range the viewer may pick from. Above 1 the screen is larger than the field of view —
     * a cinema screen to look around on, which only a pinned screen can be. The floor keeps it
     * comfortably readable; the ceiling is where the picture's own pixels start to show.
     */
    const val MIN_SCREEN_SCALE = 0.4f
    const val MAX_SCREEN_SCALE = 2.5f
    const val SCREEN_SCALE_STEP = 0.1f

    /** [current] moved [steps] notches, snapped to the notch grid and kept inside the range. */
    fun stepScreenScale(current: Float, steps: Int): Float {
        val notch = Math.round(current / SCREEN_SCALE_STEP) + steps
        return (notch * SCREEN_SCALE_STEP).coerceIn(MIN_SCREEN_SCALE, MAX_SCREEN_SCALE)
    }

    // ---------------------------------------------------------------------------------------------
    // Smooth follow
    // ---------------------------------------------------------------------------------------------

    /**
     * Head movement the screen ignores outright, either side of its centre. Small on purpose: it
     * is there so sensor jitter and breathing do not make the picture swim, not to pin the screen.
     */
    const val FOLLOW_DEAD_DEG = 2f

    /**
     * Roughly how long the screen takes to catch up with the head. Long enough that a glance to
     * the side leaves the picture visibly behind — which is what reads as a screen hanging in the
     * room — and that it arrives without any felt start or stop.
     */
    const val FOLLOW_SMOOTH_SEC = 0.9f

    /** The same two figures at full roughness — see [follow]. */
    const val FOLLOW_ROUGH_DEAD_DEG = 5f
    const val FOLLOW_ROUGH_SMOOTH_SEC = 2.2f

    /**
     * One step of smooth follow. The screen, pinned at ([yawZero], [pitchZero]) and currently
     * moving at ([yawVel], [pitchVel]) °/s, is eased toward the head ([yaw], [pitch]).
     *
     * It is a critically damped spring (the usual "smooth damp"), so the screen has a velocity of
     * its own that builds up and dies away: it never starts or stops abruptly, never overshoots,
     * and is always on its way back to dead ahead. An earlier version waited for the head to pass
     * a limit and then glided at a fixed rate — correct, but the moment it set off was visible.
     *
     * This is also what absorbs gyro yaw drift: the screen is continuously drawn back in front, so
     * a slow creep never accumulates and nobody has to press anything.
     *
     * Returns `[yawZero, pitchZero, yawVel, pitchVel]`.
     */
    fun follow(
        yawZero: Float, pitchZero: Float,
        yawVel: Float, pitchVel: Float,
        yaw: Float, pitch: Float,
        dtSec: Float,
        roughness: Float = 0f
    ): FloatArray {
        val dt = dtSec.coerceIn(0f, 0.1f)
        // In a vehicle being thrown about the head is shaken through several degrees it never
        // meant to turn. Chasing those would make the screen wander with every bump, so while the
        // ride is rough ([roughness] 0..1) the screen ignores more and comes after the head later.
        val r = roughness.coerceIn(0f, 1f)
        val dead = FOLLOW_DEAD_DEG + (FOLLOW_ROUGH_DEAD_DEG - FOLLOW_DEAD_DEG) * r
        val smooth = FOLLOW_SMOOTH_SEC + (FOLLOW_ROUGH_SMOOTH_SEC - FOLLOW_SMOOTH_SEC) * r
        val y = smoothDamp(VirtualDesktopMath.normalizeDeg(yaw - yawZero), yawVel, dt, dead, smooth)
        val p = smoothDamp(pitch - pitchZero, pitchVel, dt, dead, smooth)
        return floatArrayOf(VirtualDesktopMath.normalizeDeg(yawZero + y[0]), pitchZero + p[0], y[1], p[1])
    }

    /**
     * How far to move this step, and the new velocity, given the remaining [error] to the head.
     * The dead zone is taken off the error first, so the screen comes to rest at its edge.
     */
    private fun smoothDamp(
        error: Float, velocity: Float, dt: Float,
        deadDeg: Float = FOLLOW_DEAD_DEG, smoothSec: Float = FOLLOW_SMOOTH_SEC
    ): FloatArray {
        if (dt <= 0f) return floatArrayOf(0f, velocity)
        val target = when {
            error > deadDeg -> error - deadDeg
            error < -deadDeg -> error + deadDeg
            else -> 0f
        }
        val omega = 2f / smoothSec
        val x = omega * dt
        val decay = 1f / (1f + x + 0.48f * x * x + 0.235f * x * x * x)
        val change = -target
        val temp = (velocity + omega * change) * dt
        val newVelocity = (velocity - omega * temp) * decay
        val moved = target + (change + temp) * decay
        return floatArrayOf(moved, newVelocity)
    }

    /**
     * How much wider than tall one pixel of an eye's viewport is on the glasses.
     *
     * 1 on a panel that gives each eye its own full-width half (3840×1080, "full SBS"). 2 when two
     * eyes share an ordinary 16:9 signal ("half SBS", 1920×1080): each eye is then drawn 960 wide
     * and the glasses stretch it back across the same physical screen, so a pixel covers twice the
     * angle sideways that it does upward. The world-fixed geometry has to be worked out in angles,
     * not pixels, or a head roll shears the picture and it drifts vertically as the head turns.
     *
     * [perEye] is whether the picture is being drawn per eye at all; a single full-panel draw is
     * always square.
     */
    fun eyePixelAspect(perEye: Boolean, panelW: Int, panelH: Int): Float =
        if (perEye && panelH > 0 && !VirtualDesktopMath.panelIsStereo(panelW, panelH)) 2f else 1f

    /**
     * Model matrix taking the unit quad (x, y in −1..1, z = 0) to the world plane at z = −1 that
     * subtends what the pixel rect ([rectX], [rectY], [rectW], [rectH]) subtends inside the eye
     * viewport ([eyeX], [eyeY], [eyeW], [eyeH]), scaled about straight-ahead by [screenScale].
     */
    fun modelMatrix(
        rectX: Int, rectY: Int, rectW: Int, rectH: Int,
        eyeX: Int, eyeY: Int, eyeW: Int, eyeH: Int,
        screenScale: Float = DEFAULT_SCREEN_SCALE,
        hFovDeg: Float = EYE_HFOV_DEG,
        pixelAspect: Float = 1f
    ): FloatArray {
        val ew = eyeW.coerceAtLeast(1).toFloat()
        val eh = eyeH.coerceAtLeast(1).toFloat()
        val tanH = tan(Math.toRadians((hFovDeg / 2f).toDouble())).toFloat()
        val tanV = tanH / (ew * pixelAspect / eh)
        val sx = rectW / ew
        val sy = rectH / eh
        val cx = ((rectX + rectW / 2f) - (eyeX + ew / 2f)) / (ew / 2f)
        val cy = ((rectY + rectH / 2f) - (eyeY + eh / 2f)) / (eh / 2f)
        return VirtualDesktopMath.identity().also { m ->
            m[0] = sx * tanH * screenScale
            m[5] = sy * tanV * screenScale
            m[12] = cx * tanH * screenScale
            m[13] = cy * tanV * screenScale
            m[14] = -1f
        }
    }

    /**
     * Where the pinned screen's centre has landed in one eye, as `[ndcX, ndcY]` (−1..1 across the
     * eye viewport, y up), or null when it is behind the viewer. For flat things drawn over the
     * picture — the transport controls, subtitles — which have to ride along with it: over this
     * field of view a shift, the head's roll and the screen's scale reproduce the plane's motion
     * closely enough that the two stay registered.
     */
    fun screenCentreNdc(view: FloatArray, eyeW: Int, eyeH: Int, pixelAspect: Float = 1f): FloatArray? {
        val c = VirtualDesktopMath.transformPoint(
            mvp(view, 0, 0, eyeW, eyeH, 0, 0, eyeW, eyeH, pixelAspect = pixelAspect), 0f, 0f, 0f
        )
        if (c[3] <= 1e-4f) return null
        return floatArrayOf(c[0] / c[3], c[1] / c[3])
    }

    /**
     * Curvature of the curved screen, as 1/radius in units of the screen's distance. 1 puts the
     * cylinder's axis through the viewer: every column of the picture is then the same distance
     * away and faces the eye squarely, which is what a curved screen is for — and what keeps a
     * screen much larger than the field of view from looking stretched at its edges.
     */
    const val CURVE = 1f

    /**
     * Where a point of the flat screen at horizontal position [x] and depth [z] goes once the
     * screen is wrapped onto the cylinder: `[x', z']`. The vertex shader does exactly this; it is
     * written out here so the geometry can be tested. Arc length is kept, so the picture is bent,
     * not squeezed: a point [x] along the plane ends up [x] along the curve.
     */
    fun bend(x: Float, z: Float, curve: Float): FloatArray {
        if (curve <= 0f) return floatArrayOf(x, z)
        val t = x * curve
        return floatArrayOf(sin(t) / curve, z + (1f - cos(t)) / curve)
    }

    /** Projection · view for one eye — the part of [mvp] that does not depend on the picture. */
    fun viewProj(
        view: FloatArray, eyeW: Int, eyeH: Int,
        hFovDeg: Float = EYE_HFOV_DEG, pixelAspect: Float = 1f
    ): FloatArray {
        val aspect = eyeW.coerceAtLeast(1).toFloat() * pixelAspect / eyeH.coerceAtLeast(1)
        val out = FloatArray(16)
        VirtualDesktopMath.multiplyMM(out, VirtualDesktopMath.projectionMatrix(hFovDeg, aspect), view)
        return out
    }

    /**
     * Full transform for one eye: projection · view · model. [view] is
     * [VirtualDesktopMath.viewMatrix] for the current head pose.
     */
    fun mvp(
        view: FloatArray,
        rectX: Int, rectY: Int, rectW: Int, rectH: Int,
        eyeX: Int, eyeY: Int, eyeW: Int, eyeH: Int,
        screenScale: Float = DEFAULT_SCREEN_SCALE,
        hFovDeg: Float = EYE_HFOV_DEG,
        pixelAspect: Float = 1f
    ): FloatArray {
        val aspect = eyeW.coerceAtLeast(1).toFloat() * pixelAspect / eyeH.coerceAtLeast(1)
        val proj = VirtualDesktopMath.projectionMatrix(hFovDeg, aspect)
        val model = modelMatrix(
            rectX, rectY, rectW, rectH, eyeX, eyeY, eyeW, eyeH, screenScale, hFovDeg, pixelAspect
        )
        val vm = FloatArray(16)
        VirtualDesktopMath.multiplyMM(vm, view, model)
        val out = FloatArray(16)
        VirtualDesktopMath.multiplyMM(out, proj, vm)
        return out
    }
}
