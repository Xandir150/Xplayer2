package com.teleteh.xplayer2.data.glasses

import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Head orientation (yaw / pitch / roll in degrees) from the XREAL IMU.
 *
 * ## What changed, and why
 *
 * This used to integrate the gyro and nothing else. Gyro-only integration has no absolute
 * reference, so every axis walks away over time, and once the head had tilted there was nothing to
 * pull pitch and roll back to level. Now the gyro propagates a quaternion and the accelerometer
 * corrects it toward gravity, so pitch and roll are *absolute* and stop drifting entirely; yaw
 * remains the only unobserved axis, and [GyroBias] keeps the gyro's own offset out of it.
 *
 * ## Filter choice: Mahony, explicit gains
 *
 * A Mahony complementary filter rather than Madgwick or an EKF:
 *
 *  - The two gains mean something physical and can be tuned against a real headset.
 *    [accelGainKp] sets how fast tilt error is pulled out (time constant ≈ `1/Kp`), [accelGainKi]
 *    how fast a residual gyro bias is learnt. Madgwick's single `beta` conflates the two, and this
 *    filter's whole job is to be *predictable* for a UI pointer — a visible tilt correction is
 *    worse than a slow one.
 *  - It costs one cross product per sample. At the ~1 kHz these glasses report, on a background
 *    thread, that matters more than an EKF's marginally better transient.
 *  - `nrealAirLinuxDriver` reaches the same conclusion for the same hardware, running x-io's Fusion
 *    (a Mahony variant) at gain 0.5 with 10° acceleration rejection. Our defaults are that tuning
 *    re-expressed in raw Mahony terms.
 *
 * Magnetometer: **off by default**. The XREAL mag block is scaled in device units through an
 * unknown rotation (`ar-drivers-rs` skips it outright as "non-trivially rotated"), and
 * `nrealAirLinuxDriver` parses it but deliberately feeds the no-magnetometer update path with the
 * note that it "seems to make results of sensor fusion generally worse". [magYawCorrection] exists
 * so it can be A/B-tested on real glasses without another build, not because it is trusted.
 *
 * ## Axes and conventions — unchanged from the gyro-only version
 *
 * `gx` = pitch rate, `gy` = roll rate, `gz` = yaw rate, forming a right-handed body frame whose
 * third axis is up. Accelerometer input is in g in the same frame, so level and motionless reads
 * `(0, 0, +1)`. Internally the state is a quaternion; the exposed Euler angles use the `Rz(yaw) ·
 * Rx(pitch) · Ry(roll)` decomposition, which for a pure yaw rotation is
 * `yaw += gz·dt` exactly (asserted by [HeadOrientationTrackerTest]). Pitch and roll keep the old
 * ±90° clamps and yaw keeps the old ±180° wrap.
 *
 * ## Thread-safety
 *
 * `accumulate` runs on the IMU reader thread; the angle getters and [hasSamples] are read from the
 * render thread. Volatile fields — a torn read at worst jitters one frame.
 */
class HeadOrientationTracker(
    /**
     * Proportional gain (1/s) on the gravity error. 0.6 ⇒ a tilt error decays with a ~1.7 s time
     * constant: fast enough that the horizon re-levels within a couple of seconds of the head
     * settling, slow enough that it contributes nothing visible during a deliberate nod.
     */
    private val accelGainKp: Float = 0.6f,
    /**
     * Integral gain (1/s²) on the gravity error — this is the part that learns the gyro's
     * zero-rate offset on the two axes gravity can observe. With Kp = 0.6 the loop is overdamped
     * (ζ ≈ 2), settling a constant bias over ~30 s with no overshoot.
     */
    private val accelGainKi: Float = 0.02f,
    /**
     * Proportional gain (1/s) on the magnetic heading error. An order of magnitude below
     * [accelGainKp] because the mag is the least trustworthy input here; only used when
     * [magYawCorrection] is on.
     */
    private val magGainKp: Float = 0.05f,
    /** Off only in tests of the other corrections, which need an offset that stays. */
    private val learnGyroBias: Boolean = true,
) {
    @Volatile var yawDeg: Float = 0f
        private set
    @Volatile var pitchDeg: Float = 0f
        private set
    @Volatile var rollDeg: Float = 0f
        private set

    /**
     * Degrees leaned to the right since the start, minus those to the left. Counts what the gyro and
     * [rollDeg] agree on: a turn with the head bowed looks like a lean to the gyro, one by somebody
     * reclined looks like it to gravity, a real lean to both. For someone lying on their back
     * gravity says nothing, and the gyro alone is counted. Only its changes over seconds mean
     * anything. [reset] leaves it alone.
     */
    @Volatile var leanTravelDeg: Float = 0f
        private set

    /** What the gyro reads while nothing turns. Outlives [reset]: it belongs to the glasses. */
    internal val gyroBias = GyroBias()

    /**
     * Enable magnetometer yaw correction. Default off — see the class doc. Turning this on only
     * has an effect when the samples actually carry valid magnetometer data.
     */
    @Volatile var magYawCorrection: Boolean = false

    // Orientation: body → world, (w, x, y, z), always kept normalised.
    private var qw = 1f
    private var qx = 0f
    private var qy = 0f
    private var qz = 0f

    // Mahony integral term — what [gyroBias] leaves of the offset, rad/s, body axes.
    private var integralX = 0f
    private var integralY = 0f
    private var integralZ = 0f

    // This sample's proportional error term, body axes, dimensionless (a cross product of unit
    // vectors, so its magnitude is the sine of the angular error). Held in fields rather than
    // returned in an object to keep the ~1 kHz path allocation-free.
    private var errX = 0f
    private var errY = 0f
    private var errZ = 0f

    // Magnetic heading reference, captured on the first valid magnetometer sample.
    private var magRefValid = false
    private var magRefX = 0f
    private var magRefY = 0f

    // Vehicle-motion rejection — see [steadyGravity]. World-frame averages of the accelerometer:
    // `avg` is what the correction uses, `ref` the slow one roughness is measured against.
    private var steadyValid = false
    private var avgX = 0f
    private var avgY = 0f
    private var avgZ = 1f
    private var refX = 0f
    private var refY = 0f
    private var refZ = 1f
    private var shakeEnvelope = 0f
    private var acquireHoldSec = 0f
    /** Start-up window left, in seconds: the fast average and the hold apply only inside it. */
    private var acquireWindowSec = ACQUIRE_WINDOW_SEC
    private var steadyX = 0f
    private var steadyY = 0f
    private var steadyZ = 1f

    /**
     * How rough the ride is, 0 (still) to 1 (thrown about) — see [steadyGravity]. Read by the
     * renderer so a pinned screen can also follow the head more lazily while it lasts.
     */
    @Volatile var shakeLevel: Float = 0f
        private set

    private var lastNanos = 0L
    /** The starting tilt is known, see [levelFrom]; [startNanos] is when the wait for it began. */
    private var levelled = false
    private var startNanos = 0L
    private var levelNanos = 0L
    private var levelX = 0f
    private var levelY = 0f
    private var levelZ = 0f
    @Volatile private var samples = 0L

    /** True once at least one IMU sample has arrived — i.e. telemetry is actually flowing. */
    fun hasSamples(): Boolean = samples > 0L

    /** Zero the orientation and forget everything learnt but [gyroBias]. */
    fun reset() {
        yawDeg = 0f; pitchDeg = 0f; rollDeg = 0f
        qw = 1f; qx = 0f; qy = 0f; qz = 0f
        integralX = 0f; integralY = 0f; integralZ = 0f
        magRefValid = false; magRefX = 0f; magRefY = 0f
        steadyValid = false; shakeEnvelope = 0f; acquireHoldSec = 0f; acquireWindowSec = ACQUIRE_WINDOW_SEC; shakeLevel = 0f
        lastNanos = 0L; samples = 0L; levelled = false; startNanos = 0L
        levelNanos = 0L; levelX = 0f; levelY = 0f; levelZ = 0f
    }

    /**
     * Gyro-only update, for callers that have no accelerometer to hand; prefer one of the richer
     * overloads, which is the only way pitch and roll get an absolute reference.
     */
    fun accumulate(gxDegSec: Float, gyDegSec: Float, gzDegSec: Float, tNanos: Long) {
        update(gxDegSec, gyDegSec, gzDegSec, 0f, 0f, 0f, false, 0f, 0f, 0f, false, tNanos)
    }

    /**
     * Gyro + accelerometer update. Accelerometer in g, same body axes as the gyro; the correction
     * is skipped automatically whenever the reading is not dominated by gravity (see
     * [ACCEL_REJECT_G]).
     */
    fun accumulate(
        gxDegSec: Float, gyDegSec: Float, gzDegSec: Float,
        axG: Float, ayG: Float, azG: Float,
        tNanos: Long,
    ) {
        update(gxDegSec, gyDegSec, gzDegSec, axG, ayG, azG, true, 0f, 0f, 0f, false, tNanos)
    }

    /** Full update from a decoded report — gyro, accelerometer and (if enabled) magnetometer. */
    fun accumulate(sample: XrealImuSample) {
        update(
            sample.gxDegSec, sample.gyDegSec, sample.gzDegSec,
            sample.axG, sample.ayG, sample.azG, true,
            sample.mx, sample.my, sample.mz, sample.magValid,
            sample.hostNanos,
        )
    }

    private fun update(
        gxIn: Float, gyIn: Float, gzIn: Float,
        axG: Float, ayG: Float, azG: Float, haveAccel: Boolean,
        mx: Float, my: Float, mz: Float, haveMag: Boolean,
        tNanos: Long,
    ) {
        if (haveAccel && !levelled) {
            // No pose until there is a true one: whoever reads the first takes it as straight ahead.
            if (!level(gxIn, gyIn, gzIn, axG, ayG, azG, tNanos)) return
            levelled = true
        }
        samples++
        val prev = lastNanos
        lastNanos = tNanos
        if (prev == 0L) return
        val dt = (tNanos - prev) / 1_000_000_000f
        // A gap this long means the stream stalled (thread descheduled, USB hiccup); integrating
        // across it would fling the orientation, so the sample only re-seeds the clock.
        if (dt <= 0f || dt > 0.25f) return

        if (learnGyroBias) gyroBias.add(gxIn, gyIn, gzIn, axG, ayG, azG, dt)
        var gx = gxIn - gyroBias.x
        var gy = gyIn - gyroBias.y
        var gz = gzIn - gyroBias.z
        val gyroLean = gy * dt

        var kp = accelGainKp
        // A non-finite reading (a garbled report) would poison the attitude for good: skip it.
        if (haveAccel && axG.isFinite() && ayG.isFinite() && azG.isFinite()) {
            steadyGravity(axG, ayG, azG, dt)
            gravityError(steadyX, steadyY, steadyZ)
            // In rough air the accelerometer is mostly reporting the vehicle, so lean on the gyro.
            kp *= 1f - SHAKY_GAIN_CUT * shakeLevel
            // …and stop learning gyro bias from it: a jolt is not a zero-rate offset, and what
            // is learnt here takes half a minute to unlearn.
            val ki = accelGainKi * (1f - shakeLevel)
            if (ki > 0f) {
                integralX = (integralX + ki * errX * dt).coerceIn(-INTEGRAL_LIMIT, INTEGRAL_LIMIT)
                integralY = (integralY + ki * errY * dt).coerceIn(-INTEGRAL_LIMIT, INTEGRAL_LIMIT)
                integralZ = (integralZ + ki * errZ * dt).coerceIn(-INTEGRAL_LIMIT, INTEGRAL_LIMIT)
            }
            // The gains are in rad/s per unit error; the rates here are deg/s.
            gx += (kp * errX + integralX) * RAD_TO_DEG
            gy += (kp * errY + integralY) * RAD_TO_DEG
            gz += (kp * errZ + integralZ) * RAD_TO_DEG
        }
        if (haveMag && magYawCorrection) {
            magneticError(mx, my, mz)
            gx += magGainKp * errX * RAD_TO_DEG
            gy += magGainKp * errY * RAD_TO_DEG
            gz += magGainKp * errZ * RAD_TO_DEG
        }

        integrate(gx, gy, gz, dt)
        val rollBefore = rollDeg
        publishEuler()
        val rolled = rollDeg - rollBefore
        // A jump is the angle wrapping round, not a movement.
        val lean = when {
            abs(pitchDeg) >= LEAN_BY_GRAVITY_DEG || abs(rolled) >= 20f -> gyroLean
            rolled * gyroLean <= 0f -> 0f
            else -> if (abs(rolled) < abs(gyroLean)) rolled else gyroLean
        }
        if (lean.isFinite()) leanTravelDeg += lean
    }

    /**
     * Collects the readings the starting tilt is taken from: [LEVEL_NS] of them without a knock or
     * a turn, or, when the head does not keep still, whatever there is after [LEVEL_WAIT_NS]. One
     * reading alone is off by two degrees from the glasses' own speakers and by far more from a push.
     *
     * @return true when there is a pose to go on with.
     */
    private fun level(gx: Float, gy: Float, gz: Float, ax: Float, ay: Float, az: Float, tNanos: Long): Boolean {
        if (startNanos == 0L) { startNanos = tNanos; levelNanos = tNanos }
        if (ax == 0f && ay == 0f && az == 0f) return true // no accelerometer: nothing to wait for
        val late = tNanos - startNanos >= LEVEL_WAIT_NS
        val norm = sqrt(ax * ax + ay * ay + az * az)
        val calm = norm.isFinite() && abs(norm - 1f) < ACCEL_REJECT_G &&
            abs(gx) + abs(gy) + abs(gz) < LEVEL_TURN_DEG_SEC
        if (!calm) {
            if (!late) { levelNanos = tNanos; levelX = 0f; levelY = 0f; levelZ = 0f; return false }
            // Turning is no obstacle to seeing gravity, a knock is.
            if (abs(norm - 1f) < ACCEL_REJECT_G) levelFrom(ax, ay, az)
            return true
        }
        levelX += ax; levelY += ay; levelZ += az
        if (tNanos - levelNanos < LEVEL_NS && !late) return false
        levelFrom(levelX, levelY, levelZ)
        return true
    }

    /**
     * Takes the starting tilt from the direction of gravity. Starting from level instead and
     * leaving the rest to the gentle correction took about ten seconds, in which a pinned screen
     * left the view, and the correction learnt a gyro bias that was not there.
     */
    private fun levelFrom(ax: Float, ay: Float, az: Float) {
        val norm = sqrt(ax * ax + ay * ay + az * az)
        if (!norm.isFinite() || norm < 1e-4f) return
        // Pitch and roll as [publishEuler] defines them, with no yaw: q = Rx(pitch) * Ry(roll).
        val pitch = asin((ay / norm).coerceIn(-1f, 1f))
        val roll = atan2(-ax, az)
        val cp = cos(pitch / 2); val sp = sin(pitch / 2)
        val cr = cos(roll / 2); val sr = sin(roll / 2)
        qw = cp * cr; qx = sp * cr; qy = cp * sr; qz = sp * sr
        publishEuler()
    }

    /**
     * The accelerometer reading with a moving vehicle taken out of it, left in
     * [steadyX]/[steadyY]/[steadyZ] (body axes, g) for [gravityError].
     *
     * In a car, a train or an aircraft in rough air the accelerometer measures gravity *plus* the
     * vehicle being thrown about. Sideways jolts barely change the reading's length, so the
     * magnitude gate lets them through, and each one looks like "down has moved": the filter
     * dutifully tilts the picture toward it and then tilts it back, a couple of degrees at a time,
     * which the viewer sees as the screen twitching to correct itself.
     *
     * Those jolts average to nothing; gravity does not. So the reading is averaged — but in the
     * *world* frame, where gravity is a constant and turning the head does not move it, which a
     * body-frame average would smear. How hard it is averaged follows how rough things are:
     *
     *  - calm: hardly at all ([CALM_TAU_SEC]), so a still or ordinarily moving head levels exactly
     *    as it did before this existed;
     *  - rough: over about two seconds ([SHAKE_REF_TAU_SEC]), and the correction gain drops too
     *    ([SHAKY_GAIN_CUT]), so the picture rides on the gyro and is only eased level.
     *
     * "Rough" ([shakeLevel]) is how far the reading keeps straying from its own two-second
     * average, with a fast attack and a slow release so one bump switches it on at once and it
     * does not flicker off between bumps. It is ignored while that average itself is far from
     * level: that is the filter still finding which way is down — start-up, or straight after a
     * re-centre — and it must be allowed to get there quickly.
     */
    private fun steadyGravity(axG: Float, ayG: Float, azG: Float, dt: Float) {
        // Body → world by the current estimate: v' = v + 2·q⃗ × (q⃗ × v + w·v).
        var cx = qy * azG - qz * ayG + qw * axG
        var cy = qz * axG - qx * azG + qw * ayG
        var cz = qx * ayG - qy * axG + qw * azG
        val wx = axG + 2f * (qy * cz - qz * cy)
        val wy = ayG + 2f * (qz * cx - qx * cz)
        val wz = azG + 2f * (qx * cy - qy * cx)

        // Non-finite input would poison the averages for good (nothing but reset() clears them).
        if (!(wx + wy + wz).isFinite()) {
            steadyX = axG; steadyY = ayG; steadyZ = azG
            return
        }

        if (!steadyValid) {
            steadyValid = true
            avgX = wx; avgY = wy; avgZ = wz
            refX = wx; refY = wy; refZ = wz
        }

        // A knock or free fall is not a reading of gravity at all; keep it out of the averages
        // the same way the magnitude gate keeps it out of the correction.
        val rawNorm = sqrt(wx * wx + wy * wy + wz * wz)
        val admit = (1f - abs(rawNorm - 1f) / ACCEL_REJECT_G).coerceIn(0f, 1f)

        // While the average is far from level the filter is still finding down (see below), and the
        // reading moves because the estimate does: let the average follow it at once, otherwise it
        // lags two seconds behind and the gap is mistaken for a rough ride when it arrives.
        val refOffLevel = sqrt(refX * refX + refY * refY) /
            sqrt(refX * refX + refY * refY + refZ * refZ).coerceAtLeast(1e-4f)
        // Only in the first seconds after a start or re-centre: later, a push above 0.14 g is the
        // vehicle (take-off roll, hard braking, a gust), and the average must not chase it, or
        // the roughest air would be the one it cannot see.
        if (acquireWindowSec > 0f) acquireWindowSec -= dt
        val acquiring = acquireWindowSec > 0f
        val tauRef = if (acquiring && refOffLevel > ACQUIRING_SIN) CALM_TAU_SEC else SHAKE_REF_TAU_SEC
        val kRef = (dt / tauRef).coerceAtMost(1f) * admit
        refX += (wx - refX) * kRef; refY += (wy - refY) * kRef; refZ += (wz - refZ) * kRef

        val dx = wx - refX
        val dy = wy - refY
        val dz = wz - refZ
        val stray = sqrt(dx * dx + dy * dy + dz * dz).coerceAtMost(SHAKE_HIGH_G * 2f)
        val tauEnv = if (stray > shakeEnvelope) SHAKE_ATTACK_SEC else SHAKE_RELEASE_SEC
        shakeEnvelope += (stray - shakeEnvelope) * (dt / tauEnv).coerceAtMost(1f)

        // sin of the angle between the two-second average and straight down.
        val refNorm = sqrt(refX * refX + refY * refY + refZ * refZ).coerceAtLeast(1e-4f)
        val offLevel = sqrt(refX * refX + refY * refY) / refNorm
        // While the filter is still finding down, the reading moves because the *estimate* is
        // moving, not because the ride is rough: do not let that charge the envelope, or a calm
        // start-up on a tilted head would be judged rough for seconds afterwards.
        if (acquiring && offLevel > ACQUIRING_SIN) acquireHoldSec = ACQUIRE_HOLD_SEC
        else if (acquireHoldSec > 0f) acquireHoldSec -= dt
        if (acquireHoldSec > 0f) shakeEnvelope = 0f
        val level = if (offLevel > ACQUIRING_SIN) 0f else {
            val t = ((shakeEnvelope - SHAKE_LOW_G) / (SHAKE_HIGH_G - SHAKE_LOW_G)).coerceIn(0f, 1f)
            t * t * (3f - 2f * t)
        }
        shakeLevel = level

        val k = (dt / CALM_TAU_SEC).coerceAtMost(1f) * admit
        avgX += (wx - avgX) * k; avgY += (wy - avgY) * k; avgZ += (wz - avgZ) * k
        // Calm: the near-instant reading. Rough: the two-second average, which the bump that
        // raised the alarm has hardly touched yet — so the picture is not left chasing it.
        val sx = avgX + (refX - avgX) * level
        val sy = avgY + (refY - avgY) * level
        val sz = avgZ + (refZ - avgZ) * level

        // World → body (the inverse rotation: same formula with q⃗ negated). A rejected sample is
        // handed on as it came, so gravityError's own gate still sees it and throws it out.
        if (admit <= 0f) {
            steadyX = axG; steadyY = ayG; steadyZ = azG
            return
        }
        cx = -qy * sz + qz * sy + qw * sx
        cy = -qz * sx + qx * sz + qw * sy
        cz = -qx * sy + qy * sx + qw * sz
        steadyX = sx + 2f * (-qy * cz + qz * cy)
        steadyY = sy + 2f * (-qz * cx + qx * cz)
        steadyZ = sz + 2f * (-qx * cy + qy * cx)
    }

    /**
     * Mahony's gravity correction: compare the measured specific force against where the current
     * estimate says "down" is, and turn the mismatch into a rotation-rate nudge.
     *
     * Motion rejection: the comparison is only meaningful when the accelerometer is measuring
     * gravity and not the user's head accelerating. A magnitude gate handles this — the further
     * `‖a‖` is from 1 g the less the sample is trusted, fading linearly to nothing at
     * [ACCEL_REJECT_G]. A hard cut-off alone would make the correction switch on and off audibly
     * during motion; the ramp keeps it smooth.
     */
    private fun gravityError(axG: Float, ayG: Float, azG: Float) {
        errX = 0f; errY = 0f; errZ = 0f
        val norm = sqrt(axG * axG + ayG * ayG + azG * azG)
        if (norm < 1e-4f) return
        val trust = 1f - (abs(norm - 1f) / ACCEL_REJECT_G)
        if (trust <= 0f) return

        val ax = axG / norm
        val ay = ayG / norm
        val az = azG / norm

        // Gravity direction as the current estimate sees it, in body coordinates: R^T · (0,0,1),
        // i.e. the third row of the body→world rotation matrix.
        val vx = 2f * (qx * qz - qw * qy)
        val vy = 2f * (qy * qz + qw * qx)
        val vz = qw * qw - qx * qx - qy * qy + qz * qz

        // Error = measured × estimated. Zero when they agree; its direction is the axis to rotate
        // about to bring them together, and its sign is such that adding it to the body rate
        // shrinks the error.
        errX = (ay * vz - az * vy) * trust
        errY = (az * vx - ax * vz) * trust
        errZ = (ax * vy - ay * vx) * trust
    }

    /**
     * Heading error from the magnetometer, in the same measured-×-expected form as [gravityError]
     * so the sign convention carries over unchanged.
     *
     * The XREAL mag is in unknown units through an unknown rotation, so absolute north is not on
     * the table. What *is* usable is relative: the world-frame direction of the field should not
     * change while the headset is still, so the direction captured on the first sample becomes the
     * reference and any later disagreement is yaw drift. That anchors yaw to wherever the user was
     * looking when tracking started — precisely what a re-centred head pointer wants — without
     * pretending to be a compass. Tilt is handled implicitly: the reference keeps the field's
     * vertical component and only its horizontal part is re-pointed.
     */
    private fun magneticError(mx: Float, my: Float, mz: Float) {
        errX = 0f; errY = 0f; errZ = 0f
        val norm = sqrt(mx * mx + my * my + mz * mz)
        if (norm < 1e-6f) return
        val bx = mx / norm
        val by = my / norm
        val bz = mz / norm

        // Body→world rotation matrix rows we need.
        val r00 = 1f - 2f * (qy * qy + qz * qz)
        val r01 = 2f * (qx * qy - qw * qz)
        val r02 = 2f * (qx * qz + qw * qy)
        val r10 = 2f * (qx * qy + qw * qz)
        val r11 = 1f - 2f * (qx * qx + qz * qz)
        val r12 = 2f * (qy * qz - qw * qx)
        val r20 = 2f * (qx * qz - qw * qy)
        val r21 = 2f * (qy * qz + qw * qx)
        val r22 = 1f - 2f * (qx * qx + qy * qy)

        // Measured field in world coordinates: h = R · b.
        val hx = r00 * bx + r01 * by + r02 * bz
        val hy = r10 * bx + r11 * by + r12 * bz
        val hz = r20 * bx + r21 * by + r22 * bz

        val hNorm = sqrt(hx * hx + hy * hy)
        // Field almost vertical ⇒ no horizontal component to take a heading from.
        if (hNorm < 0.1f) return
        if (!magRefValid) {
            magRefX = hx / hNorm; magRefY = hy / hNorm; magRefValid = true
            return
        }

        // Where the field *should* be in world coordinates: same magnitude and same vertical part,
        // but pointing along the reference heading.
        val refX = magRefX * hNorm
        val refY = magRefY * hNorm
        // ...and what that would look like from the body: w = R^T · ref.
        val wx = r00 * refX + r10 * refY + r20 * hz
        val wy = r01 * refX + r11 * refY + r21 * hz
        val wz = r02 * refX + r12 * refY + r22 * hz

        errX = by * wz - bz * wy
        errY = bz * wx - bx * wz
        errZ = bx * wy - by * wx
    }

    /**
     * Advance the quaternion by [dt] under body rates [gx], [gy], [gz] (deg/s).
     *
     * Exact exponential map rather than the usual `q += ½·q⊗ω·dt` first-order step: it is one extra
     * `sin`/`cos` per sample and it makes a pure yaw rotation reproduce the old `yaw += gz·dt`
     * arithmetic to floating-point precision, so the compatibility test can assert a tight
     * tolerance instead of an approximate one.
     */
    private fun integrate(gx: Float, gy: Float, gz: Float, dt: Float) {
        val wx = gx * DEG_TO_RAD
        val wy = gy * DEG_TO_RAD
        val wz = gz * DEG_TO_RAD
        val omega = sqrt(wx * wx + wy * wy + wz * wz)
        val theta = omega * dt
        if (theta < 1e-12f) return

        val half = theta * 0.5f
        val s = sin(half) / omega
        val dw = cos(half)
        val dx = wx * s
        val dy = wy * s
        val dz = wz * s

        // q = q ⊗ dq (body-frame rotation composes on the right).
        val nw = qw * dw - qx * dx - qy * dy - qz * dz
        val nx = qw * dx + qx * dw + qy * dz - qz * dy
        val ny = qw * dy - qx * dz + qy * dw + qz * dx
        val nz = qw * dz + qx * dy - qy * dx + qz * dw

        val n = sqrt(nw * nw + nx * nx + ny * ny + nz * nz)
        if (n < 1e-9f) return
        qw = nw / n; qx = nx / n; qy = ny / n; qz = nz / n
    }

    /**
     * Quaternion → the Euler triple this class has always published, using the `Rz(yaw) · Rx(pitch)
     * · Ry(roll)` decomposition. Pitch comes straight out of `asin` (so it is naturally in ±90°,
     * matching the old clamp); roll and yaw come from `atan2` and keep the old clamp/wrap.
     */
    private fun publishEuler() {
        val r21 = 2f * (qy * qz + qw * qx)
        val r20 = 2f * (qx * qz - qw * qy)
        val r22 = 1f - 2f * (qx * qx + qy * qy)
        val r01 = 2f * (qx * qy - qw * qz)
        val r11 = 1f - 2f * (qx * qx + qz * qz)

        pitchDeg = (asin(r21.coerceIn(-1f, 1f)) * RAD_TO_DEG).coerceIn(-90f, 90f)
        rollDeg = (atan2(-r20, r22) * RAD_TO_DEG).coerceIn(-90f, 90f)
        var yaw = atan2(-r01, r11) * RAD_TO_DEG
        if (yaw > 180f) yaw -= 360f else if (yaw < -180f) yaw += 360f
        yawDeg = yaw
    }

    private companion object {
        /** Pitched further than this, roll and yaw become one and [rollDeg] means little. */
        const val LEAN_BY_GRAVITY_DEG = 65f
        const val DEG_TO_RAD = 0.017453292f
        const val RAD_TO_DEG = 57.295780f

        /**
         * How far `‖a‖` may stray from 1 g before the sample carries no weight at all. 0.15 g is
         * the same order as x-io Fusion's 10° acceleration rejection, expressed as a magnitude
         * instead of an angle; ordinary head movement stays well inside it, a knock does not.
         */
        const val ACCEL_REJECT_G = 0.15f

        /** How long a start waits for a reading of gravity alone before it goes on from level. */
        const val LEVEL_WAIT_NS = 500_000_000L
        const val LEVEL_NS = 60_000_000L
        private const val LEVEL_TURN_DEG_SEC = 30f

        /** Averaging of the accelerometer when the ride is calm: short enough to change nothing. */
        const val CALM_TAU_SEC = 0.03f

        /** Share of the correction gain given up at full roughness. */
        const val SHAKY_GAIN_CUT = 0.75f

        /** The slow average roughness is measured against — and the one used while it is rough:
         *  long enough that jolts a second or so apart cancel out. */
        const val SHAKE_REF_TAU_SEC = 2f

        /** One bump is enough to call it rough; it takes a few quiet seconds to call it calm. */
        const val SHAKE_ATTACK_SEC = 0.02f
        const val SHAKE_RELEASE_SEC = 3f

        /** Straying this little is a head at rest; this much is a vehicle in rough air. */
        const val SHAKE_LOW_G = 0.02f
        const val SHAKE_HIGH_G = 0.08f

        /** Beyond this (sin of ~8°) the filter is still finding level and is left to hurry. */
        const val ACQUIRING_SIN = 0.14f
        /** How long the filter is left to settle after it last found itself far from level. */
        const val ACQUIRE_HOLD_SEC = 6f
        /** The start-up window: the hold may be re-armed only this long after a reset. */
        const val ACQUIRE_WINDOW_SEC = 12f

        /** Cap on the learnt gyro bias, rad/s (≈10 deg/s). Far above any real zero-rate offset,
         *  low enough that a pathological accel stream cannot wind the filter up into a spin. */
        const val INTEGRAL_LIMIT = 0.1745f
    }
}
