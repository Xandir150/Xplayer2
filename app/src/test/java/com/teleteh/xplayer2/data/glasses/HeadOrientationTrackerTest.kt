package com.teleteh.xplayer2.data.glasses

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Behavioural tests for the gyro/accelerometer/magnetometer fusion.
 *
 * These are simulations, not captures: a synthetic sensor stream is generated for a *known* true
 * orientation and the filter is asked to recover it. That is the only way to assert the properties
 * that actually matter — "pitch stops drifting", "a knock doesn't tilt the horizon" — since a
 * recording can only ever show what one headset did on one day.
 *
 * Sample rates match the hardware: the XREAL Air family sends gyro, accelerometer and magnetometer
 * together in a single report at roughly 1 kHz (`nrealAirLinuxDriver` initialises its bias filter
 * at 1000 Hz). Tests that simulate minutes of drift run at 500 Hz to stay quick; nothing in the
 * filter depends on the rate, only on each sample's timestamp.
 */
class HeadOrientationTrackerTest {

    private companion object {
        const val HZ_1K = 1_000_000L        // 1 kHz, in nanoseconds per sample
        const val HZ_500 = 2_000_000L       // 500 Hz
        const val DEG = 0.017453292f
    }

    /** Specific force a motionless headset reports at the given attitude, in g. */
    private fun gravityAt(pitchDeg: Float, rollDeg: Float): FloatArray {
        val p = pitchDeg * DEG
        val r = rollDeg * DEG
        return floatArrayOf(-sin(r) * cos(p), sin(p), cos(r) * cos(p))
    }

    @Test
    fun `a turn with the head bowed is not a lean, a lean is`() {
        val tracker = HeadOrientationTracker()
        var t = 0L
        val pitch = 35f
        val g = gravityAt(pitch, 0f)
        repeat(3_000) { t += HZ_1K; tracker.accumulate(0f, 0f, 0f, g[0], g[1], g[2], t) }
        val before = tracker.leanByGravityDeg
        // 45 degrees about the vertical, as the glasses feel it.
        repeat(1_000) {
            t += HZ_1K
            tracker.accumulate(0f, 45f * sin(pitch * DEG), 45f * cos(pitch * DEG), g[0], g[1], g[2], t)
        }
        assertEquals(before, tracker.leanByGravityDeg, 3f)
        val gyroBefore = tracker.leanByGyroDeg
        repeat(500) { i ->
            t += HZ_1K
            val a = gravityAt(pitch, 50f * (i + 1) / 1_000f)
            tracker.accumulate(0f, 50f, 0f, a[0], a[1], a[2], t)
        }
        assertEquals(25f, tracker.leanByGravityDeg - before, 4f)
        assertEquals(25f, tracker.leanByGyroDeg - gyroBefore, 4f)
    }

    @Test
    fun `a turn on a reclined trunk is not a lean`() {
        for (pitch in listOf(30f, 45f, 60f)) {
            val tracker = HeadOrientationTracker()
            var t = 0L
            val g = gravityAt(pitch, 0f)
            repeat(3_000) { t += HZ_1K; tracker.accumulate(0f, 0f, 0f, g[0], g[1], g[2], t) }
            val before = tracker.leanByGyroDeg
            // 40 degrees about the head's own upright axis; gravity swings round it the other way.
            repeat(1_000) { i ->
                t += HZ_1K
                val a = 40f * (i + 1) / 1_000f * DEG
                tracker.accumulate(
                    0f, 0f, 40f,
                    g[0] * cos(a) + g[1] * sin(a), -g[0] * sin(a) + g[1] * cos(a), g[2], t
                )
            }
            assertEquals("pitch $pitch", before, tracker.leanByGyroDeg, 3f)
        }
    }

    @Test
    fun `a lean counts for someone lying on their back`() {
        val tracker = HeadOrientationTracker()
        var t = 0L
        val g = gravityAt(85f, 0f)
        repeat(3_000) { t += HZ_1K; tracker.accumulate(0f, 0f, 0f, g[0], g[1], g[2], t) }
        val before = tracker.leanByGravityDeg
        repeat(500) { t += HZ_1K; tracker.accumulate(0f, 50f, 0f, g[0], g[1], g[2], t) }
        assertEquals(25f, tracker.leanByGravityDeg - before, 4f)
    }

    // ---------------------------------------------------------------- (a) gyro alone

    /** The old offset estimate took a turn for an offset: half of it was lost, then taken back. */
    @Test
    fun `a turn is reported in full and is not taken back afterwards`() {
        val tracker = HeadOrientationTracker()
        var t = 0L
        repeat(100) { t += HZ_1K; tracker.accumulate(0f, 0f, 0f, 0f, 0f, 1f, t) }
        repeat(3_000) { t += HZ_1K; tracker.accumulate(0f, 0f, 20f, 0f, 0f, 1f, t) }
        assertEquals(60f, tracker.yawDeg, 0.1f)
        repeat(20_000) { t += HZ_1K; tracker.accumulate(0f, 0f, 0f, 0f, 0f, 1f, t) }
        assertEquals(60f, tracker.yawDeg, 0.1f)
    }

    @Test
    fun `small turns about all three axes add up`() {
        val tracker = HeadOrientationTracker()
        var t = 0L
        var pitch = 0f; var roll = 0f; var yaw = 0f
        repeat(4_000) { i ->
            t += HZ_1K
            val phase = i * 0.004f
            val gx = 15f * sin(phase)
            val gy = 10f * sin(phase * 0.7f)
            val gz = 20f * sin(phase * 1.3f)
            tracker.accumulate(gx, gy, gz, t)
            if (i > 0) { pitch += gx * 0.001f; roll += gy * 0.001f; yaw += gz * 0.001f }
        }
        // Small-angle sums and the quaternion agree to first order; over a few degrees of coupled
        // motion the second-order difference is the only gap.
        assertEquals(pitch, tracker.pitchDeg, 0.8f)
        assertEquals(roll, tracker.rollDeg, 0.8f)
        assertEquals(yaw, tracker.yawDeg, 0.8f)
    }

    @Test
    fun `yaw wraps at plus-minus 180 exactly as before`() {
        val tracker = HeadOrientationTracker()
        var t = 0L
        repeat(2_500) {
            t += HZ_1K
            tracker.accumulate(0f, 0f, 100f, t)   // 100 deg/s for 2.5 s = 250 deg
        }
        assertEquals(-110f, tracker.yawDeg, 0.2f)
    }

    // ------------------------------------------------------- (b) gravity anchors pitch and roll

    /**
     * The headline improvement. A constant 2 deg/s gyro offset with the head perfectly still walks
     * gyro-only pitch off by 60 degrees over half a minute; the accelerometer holds it at level.
     */
    @Test
    fun `a constant gyro bias no longer drifts pitch away from level`() {
        val fused = HeadOrientationTracker(learnGyroBias = false)
        val gyroOnly = HeadOrientationTracker(learnGyroBias = false)
        val level = gravityAt(0f, 0f)
        var t = 0L
        repeat(15_000) {   // 30 s at 500 Hz
            t += HZ_500
            fused.accumulate(2f, 0f, 0f, level[0], level[1], level[2], t)
            gyroOnly.accumulate(2f, 0f, 0f, t)
        }
        assertTrue("gyro-only should have run away: ${gyroOnly.pitchDeg}", gyroOnly.pitchDeg > 55f)
        assertTrue("fused pitch should stay level, was ${fused.pitchDeg}", abs(fused.pitchDeg) < 2f)
    }

    @Test
    fun `roll is anchored too`() {
        val fused = HeadOrientationTracker(learnGyroBias = false)
        val level = gravityAt(0f, 0f)
        var t = 0L
        repeat(15_000) {
            t += HZ_500
            fused.accumulate(0f, -1.5f, 0f, level[0], level[1], level[2], t)
        }
        assertTrue("fused roll should stay level, was ${fused.rollDeg}", abs(fused.rollDeg) < 2f)
    }

    /**
     * Convergence from a wrong starting attitude, with the integral term switched off so the
     * response is the clean first-order one the [HeadOrientationTracker.accelGainKp] doc claims:
     * time constant ~1/Kp, i.e. ~1.7 s at the default gain.
     */
    @Test
    fun `accelerometer pulls a wrong attitude onto the true tilt`() {
        val tracker = HeadOrientationTracker(accelGainKi = 0f)
        val truth = gravityAt(20f, -15f)
        var t = HZ_1K
        tracker.accumulate(0f, 0f, 0f, 0f, 0f, 1f, t)   // starts level
        repeat(10_000) {   // 10 s at 1 kHz ≈ 6 time constants
            t += HZ_1K
            tracker.accumulate(0f, 0f, 0f, truth[0], truth[1], truth[2], t)
        }
        assertEquals(20f, tracker.pitchDeg, 0.5f)
        assertEquals(-15f, tracker.rollDeg, 0.5f)
    }

    @Test
    fun `the correction is gentle rather than a snap`() {
        val tracker = HeadOrientationTracker()
        val truth = gravityAt(20f, 0f)
        var t = 0L
        repeat(100) { t += HZ_1K; tracker.accumulate(0f, 0f, 0f, 0f, 0f, 1f, t) }   // starts level
        // After a second the filter should have moved, but nowhere near all the way —
        // an instant jump would read as a glitch on a head-tracked pointer.
        repeat(1_000) {
            t += HZ_1K
            tracker.accumulate(0f, 0f, 0f, truth[0], truth[1], truth[2], t)
        }
        assertTrue("expected some movement, got ${tracker.pitchDeg}", tracker.pitchDeg > 0.5f)
        assertTrue("expected no snap, got ${tracker.pitchDeg}", tracker.pitchDeg < 8f)
    }

    @Test
    fun `a constant yaw offset is learnt at rest, survives a reset and stops the drift`() {
        val tracker = HeadOrientationTracker()
        var t = 0L
        repeat(3_000) { t += HZ_1K; tracker.accumulate(0.57f, 0.14f, 0.25f, 0f, 0f, 1f, t) }
        assertTrue(tracker.gyroBias.known)
        assertEquals(0.25f, tracker.gyroBias.z, 0.01f)
        tracker.reset()
        assertTrue("the offset belongs to the glasses", tracker.gyroBias.known)
        repeat(60_000) { t += HZ_1K; tracker.accumulate(0.57f, 0.14f, 0.25f, 0f, 0f, 1f, t) }
        assertEquals("drift in a minute", 0f, tracker.yawDeg, 0.1f)
        assertEquals(0f, tracker.pitchDeg, 0.1f)
    }

    // --------------------------------------------------- gyro/accelerometer frame agreement

    /**
     * The decisive frame-consistency check, and the one thing the other tests here genuinely could
     * not catch.
     *
     * Every earlier gravity test either holds the attitude still or starts from a wrong one, so
     * [gravityAt] — which is the third row of this class's own rotation matrix — is only ever
     * compared against itself. This test instead rotates for real: the gyro is told the headset is
     * rolling at a constant rate while the accelerometer is fed the gravity vector for the attitude
     * that rotation *should* be producing, sample by sample. The two inputs are only consistent if
     * the gyro model and the accelerometer model agree about which way `gy` turns the headset.
     *
     * If they disagreed, the correction would fight the integration the whole way and a held tilt
     * would settle at the negated roll — a far nastier failure than a sign that is merely flipped,
     * because it is rate-dependent. Roll is the axis at issue: yaw and pitch are corroborated by
     * the shipped head-gesture code, roll is not.
     *
     * Note what this does *not* settle: which physical direction `gy` positive corresponds to. That
     * is a property of the hardware, not of this code, and stays an on-device check.
     */
    @Test
    fun `gyro and gravity agree on the direction of roll`() {
        val tracker = HeadOrientationTracker(learnGyroBias = false)
        val rate = 6f
        var t = 0L
        repeat(10_000) { i ->      // 10 s at 1 kHz ⇒ 60 deg of roll
            t += HZ_1K
            val g = gravityAt(0f, rate * i / 1000f)
            tracker.accumulate(0f, rate, 0f, g[0], g[1], g[2], t)
        }
        assertEquals("roll must follow the gyro, not fight it", 60f, tracker.rollDeg, 0.3f)
        assertEquals("a pure roll must not leak into pitch", 0f, tracker.pitchDeg, 0.3f)
        assertEquals(0f, tracker.yawDeg, 0.3f)
    }

    /** Same construction for pitch, as the control: this axis is already corroborated on-device. */
    @Test
    fun `gyro and gravity agree on the direction of pitch`() {
        val tracker = HeadOrientationTracker(learnGyroBias = false)
        val rate = 4f
        var t = 0L
        repeat(10_000) { i ->
            t += HZ_1K
            val g = gravityAt(rate * i / 1000f, 0f)
            tracker.accumulate(rate, 0f, 0f, g[0], g[1], g[2], t)
        }
        assertEquals(40f, tracker.pitchDeg, 0.3f)
        assertEquals(0f, tracker.rollDeg, 0.3f)
    }

    /**
     * Sharper version of the same idea: the gyro under-reports the roll rate by 20%, so the
     * accelerometer has to actively supply the missing rotation rather than merely agreeing with
     * it. Gyro alone would reach 48 degrees. A correction with the sign wrong would drag it *below*
     * that, not up toward the truth.
     */
    @Test
    fun `gravity makes up the difference when the roll gyro under-reports`() {
        val tracker = HeadOrientationTracker(learnGyroBias = false)
        val trueRate = 6f
        var t = 0L
        repeat(10_000) { i ->
            t += HZ_1K
            val g = gravityAt(0f, trueRate * i / 1000f)
            tracker.accumulate(0f, trueRate * 0.8f, 0f, g[0], g[1], g[2], t)
        }
        assertTrue(
            "accelerometer should have pulled roll up from the gyro's 48 deg, got ${tracker.rollDeg}",
            tracker.rollDeg > 55f,
        )
        assertTrue("...but not overshoot the truth, got ${tracker.rollDeg}", tracker.rollDeg < 62f)
    }

    // ------------------------------------------------------------------ (c) magnetometer on yaw

    /**
     * Yaw is the one axis gravity cannot see. With the magnetometer enabled, a constant yaw-rate
     * offset is pulled back toward the heading captured at start instead of integrating forever.
     */
    @Test
    fun `magnetometer correction bounds yaw drift`() {
        val withMag = tracker(magOn = true)
        val withoutMag = tracker(magOn = false)
        var t = 0L
        repeat(60_000) {   // 120 s at 500 Hz
            t += HZ_500
            feed(withMag, gz = 0.2f, t = t)
            feed(withoutMag, gz = 0.2f, t = t)
        }
        assertTrue("unaided yaw should drift: ${withoutMag.yawDeg}", withoutMag.yawDeg > 20f)
        assertTrue("mag-aided yaw should stay bounded: ${withMag.yawDeg}", abs(withMag.yawDeg) < 8f)
    }

    /**
     * The magnetometer cannot carry the same handedness bug as the accelerometer, and this pins
     * that down rather than leaving it to be argued about.
     *
     * [HeadOrientationTracker.magneticError] compares the measured field against where the estimate
     * says that same field should be, both expressed in the body frame — so it never has to know
     * which physical direction the mag's axes point. Any fixed vector works as a heading reference,
     * including ones with axes swapped or negated relative to the gyro's. If a handedness
     * assumption had been baked in, at least one of these would diverge instead of bounding drift.
     */
    @Test
    fun `mag correction does not assume any particular mag axis handedness`() {
        val fields = listOf(
            floatArrayOf(0.1f, 0.95f, -0.2f),      // the nominal orientation
            floatArrayOf(-0.1f, -0.95f, 0.2f),     // fully negated
            floatArrayOf(0.95f, 0.1f, -0.2f),      // x/y swapped: opposite handedness
            floatArrayOf(-0.95f, 0.1f, 0.2f),      // swapped and negated
        )
        for (field in fields) {
            val tracker = tracker(magOn = true)
            var t = 0L
            repeat(30_000) {   // 60 s at 500 Hz
                t += HZ_500
                val sample = XrealImuSample().apply {
                    gxDegSec = 0f; gyDegSec = 0f; gzDegSec = 0.2f
                    axG = 0f; ayG = 0f; azG = 1f
                    mx = field[0]; my = field[1]; mz = field[2]
                    magValid = true; calibrated = true; hostNanos = t
                }
                tracker.accumulate(sample)
            }
            // Unaided this would be 12 deg and climbing.
            assertTrue(
                "field (${field[0]}, ${field[1]}, ${field[2]}) drifted to ${tracker.yawDeg}",
                abs(tracker.yawDeg) < 8f,
            )
        }
    }

    /**
     * The flip side of the test above, and the reason it uses fields with a real horizontal
     * component: heading information lives entirely in the field's horizontal part, so a nearly
     * vertical field simply cannot correct yaw. (Same reason a compass is useless near the magnetic
     * poles.) What matters is that this degrades — drift is merely uncorrected, as if the
     * magnetometer were off — rather than the filter latching onto a meaningless heading and
     * actively steering yaw somewhere wrong.
     */
    @Test
    fun `a nearly vertical field leaves yaw uncorrected rather than steering it wrong`() {
        val tracker = tracker(magOn = true)
        var t = 0L
        repeat(30_000) {
            t += HZ_500
            val sample = XrealImuSample().apply {
                gxDegSec = 0f; gyDegSec = 0f; gzDegSec = 0.2f
                axG = 0f; ayG = 0f; azG = 1f
                mx = -0.02f; my = 0.01f; mz = 0.999f
                magValid = true; calibrated = true; hostNanos = t
            }
            tracker.accumulate(sample)
        }
        // 60 s of 0.2 deg/s, essentially unaided — and crucially still the *right* direction.
        assertEquals(12f, tracker.yawDeg, 1.5f)
    }

    @Test
    fun `magnetometer correction is off unless asked for`() {
        val tracker = HeadOrientationTracker(learnGyroBias = false)
        assertFalse(tracker.magYawCorrection)
        var t = 0L
        repeat(30_000) {
            t += HZ_500
            feed(tracker, gz = 0.2f, t = t)
        }
        // 60 s of 0.2 deg/s with no correction is 12 deg — the mag data was present and ignored.
        assertEquals(12f, tracker.yawDeg, 1f)
    }

    @Test
    fun `an invalid magnetometer reading is ignored even when correction is enabled`() {
        val tracker = HeadOrientationTracker(learnGyroBias = false).apply {
            magYawCorrection = true
        }
        var t = 0L
        repeat(30_000) {
            t += HZ_500
            feed(tracker, gz = 0.2f, t = t, magValid = false)
        }
        assertEquals(12f, tracker.yawDeg, 1f)
    }

    // ------------------------------------------------------------------- (d) motion rejection

    /**
     * A knock or a hard nod makes the accelerometer read something that is not gravity. Trusting it
     * would yank the horizon; the magnitude gate throws it out.
     */
    @Test
    fun `an accelerometer spike does not yank pitch`() {
        val tracker = HeadOrientationTracker()
        val level = gravityAt(0f, 0f)
        var t = 0L
        repeat(1_000) {
            t += HZ_1K
            tracker.accumulate(0f, 0f, 0f, level[0], level[1], level[2], t)
        }
        val settled = tracker.pitchDeg

        // 0.5 s of a 1.27 g reading tilted ~45 deg: direction says "pitched over", magnitude says
        // "this is not gravity".
        repeat(500) {
            t += HZ_1K
            tracker.accumulate(0f, 0f, 0f, 0f, 0.9f, 0.9f, t)
        }
        assertEquals("spike moved pitch to ${tracker.pitchDeg}", settled, tracker.pitchDeg, 0.05f)
    }

    @Test
    fun `the same direction at one g is trusted`() {
        // Control for the test above: identical direction, plausible magnitude, and now the filter
        // does follow it — so the rejection is about magnitude, not about being inert.
        val tracker = HeadOrientationTracker()
        var t = 0L
        val unit = 0.70710677f
        repeat(1_500) {
            t += HZ_1K
            tracker.accumulate(0f, 0f, 0f, 0f, unit, unit, t)
        }
        assertTrue("expected pitch to follow, got ${tracker.pitchDeg}", tracker.pitchDeg > 10f)
    }

    @Test
    fun `free fall and a hard knock are both rejected`() {
        val tracker = HeadOrientationTracker()
        var t = 0L
        repeat(2_000) {
            t += HZ_1K
            tracker.accumulate(0f, 0f, 0f, 0f, 0.05f, 0.05f, t)      // ~0.07 g: free fall
        }
        assertEquals(0f, tracker.pitchDeg, 0.02f)
        repeat(2_000) {
            t += HZ_1K
            tracker.accumulate(0f, 0f, 0f, 0f, 2.5f, 2.5f, t)        // 3.5 g: impact
        }
        assertEquals(0f, tracker.pitchDeg, 0.02f)
    }

    @Test
    fun `an all-zero accelerometer sample degrades to gyro-only instead of exploding`() {
        val tracker = HeadOrientationTracker()
        var t = 0L
        repeat(1_000) {
            t += HZ_1K
            tracker.accumulate(0f, 0f, 10f, 0f, 0f, 0f, t)
        }
        assertEquals(10f, tracker.yawDeg, 0.1f)
        assertFalse(tracker.pitchDeg.isNaN())
        assertEquals(0f, tracker.pitchDeg, 1e-3f)
    }

    // ---------------------------------------------------------------------- (e) reset / re-centre

    @Test
    fun `reset zeroes the orientation and every learnt bias`() {
        val tracker = HeadOrientationTracker()
        val tilted = gravityAt(25f, 10f)
        var t = 0L
        repeat(5_000) {
            t += HZ_1K
            tracker.accumulate(3f, 0f, 30f, tilted[0], tilted[1], tilted[2], t)
        }
        assertTrue(tracker.hasSamples())
        assertTrue(abs(tracker.yawDeg) > 5f)

        tracker.reset()
        assertEquals(0f, tracker.yawDeg, 0f)
        assertEquals(0f, tracker.pitchDeg, 0f)
        assertEquals(0f, tracker.rollDeg, 0f)
        assertFalse("reset must look like a fresh tracker", tracker.hasSamples())

        // ...and the clock is re-seeded, so the first sample after a reset moves nothing.
        t += HZ_1K
        tracker.accumulate(0f, 0f, 90f, t)
        assertEquals(0f, tracker.yawDeg, 0f)
        assertTrue(tracker.hasSamples())
        // The one after it accumulates from zero, not from wherever we were before the reset.
        t += HZ_1K
        tracker.accumulate(0f, 0f, 90f, t)
        assertEquals(0.09f, tracker.yawDeg, 0.005f)
    }

    @Test
    fun `re-centring mid-stream restarts the magnetometer reference`() {
        val tracker = tracker(magOn = true)
        var t = 0L
        repeat(5_000) { t += HZ_1K; feed(tracker, gz = 0f, t = t) }
        tracker.reset()
        // After the reset the next valid magnetometer sample becomes the new heading reference, so
        // yaw stays put rather than being dragged back to the pre-reset heading.
        repeat(5_000) { t += HZ_1K; feed(tracker, gz = 0f, t = t) }
        assertEquals(0f, tracker.yawDeg, 0.5f)
    }

    @Test
    fun `hasSamples flips on the very first sample`() {
        val tracker = HeadOrientationTracker()
        assertFalse(tracker.hasSamples())
        tracker.accumulate(0f, 0f, 0f, HZ_1K)
        assertTrue(tracker.hasSamples())
    }

    /**
     * A pinned screen takes its "straight ahead" from the first pose. When the tilt was only found
     * over the next seconds, the screen left the view and came back leaning.
     */
    @Test
    fun `the first pose already has the true tilt and then stays put`() {
        for ((pitch, roll) in listOf(0f to 0f, 25f to 10f, -40f to 0f, 60f to -20f, -85f to 0f)) {
            val tracker = HeadOrientationTracker()
            val g = gravityAt(pitch, roll)
            var t = 0L
            while (!tracker.hasSamples()) {
                t += HZ_1K
                tracker.accumulate(0f, 0f, 0f, g[0], g[1], g[2], t)
            }
            assertTrue("no pose for ${t / HZ_1K} ms", t <= 100 * HZ_1K)
            assertEquals("pitch $pitch", pitch, tracker.pitchDeg, 0.1f)
            assertEquals("roll at $pitch", roll, tracker.rollDeg, 0.5f)
            val yaw = tracker.yawDeg
            repeat(20_000) {
                t += HZ_1K
                tracker.accumulate(0f, 0f, 0f, g[0], g[1], g[2], t)
                assertEquals("pitch $pitch moved", pitch, tracker.pitchDeg, 0.2f)
            }
            assertEquals("yaw at $pitch moved", yaw, tracker.yawDeg, 0.5f)
        }
    }

    @Test
    fun `a knock at the start is not taken for gravity`() {
        val tracker = HeadOrientationTracker()
        val g = gravityAt(30f, 0f)
        tracker.accumulate(0f, 0f, 0f, 1.5f, 0f, 1f, HZ_1K)
        assertFalse("no pose yet", tracker.hasSamples())
        tracker.accumulate(0f, 0f, 0f, Float.NaN, 0f, 1f, 2 * HZ_1K)
        assertFalse("no pose yet", tracker.hasSamples())
        for (i in 3L..100L) tracker.accumulate(0f, 0f, 0f, g[0], g[1], g[2], i * HZ_1K)
        assertTrue(tracker.hasSamples())
        assertEquals(30f, tracker.pitchDeg, 0.1f)
    }

    @Test
    fun `glasses that never read one g still get a pose`() {
        val tracker = HeadOrientationTracker()
        var t = 0L
        repeat(1_000) { t += HZ_1K; tracker.accumulate(0f, 0f, 0f, 0f, 0f, 1.4f, t) }
        assertTrue(tracker.hasSamples())
    }

    // --------------------------------------------------------------------------- housekeeping

    @Test
    fun `a stalled stream re-seeds the clock instead of integrating across the gap`() {
        val tracker = HeadOrientationTracker()
        var t = 1_000_000L
        tracker.accumulate(0f, 0f, 90f, t)
        t += 1_000_000_000L                     // 1 s gap, well past the 0.25 s limit
        tracker.accumulate(0f, 0f, 90f, t)
        assertEquals("a 1 s gap must not fling yaw 90 deg", 0f, tracker.yawDeg, 1e-4f)
        t += HZ_1K
        tracker.accumulate(0f, 0f, 90f, t)
        assertEquals(0.09f, tracker.yawDeg, 0.005f)
    }

    @Test
    fun `a non-advancing timestamp is ignored`() {
        val tracker = HeadOrientationTracker()
        tracker.accumulate(0f, 0f, 90f, 1_000_000L)
        tracker.accumulate(0f, 0f, 90f, 1_000_000L)
        tracker.accumulate(0f, 0f, 90f, 500_000L)
        assertEquals(0f, tracker.yawDeg, 0f)
    }

    @Test
    fun `the sample overload feeds the fusion and picks up the calibration flag`() {
        val tracker = HeadOrientationTracker()
        val level = gravityAt(0f, 0f)
        val sample = XrealImuSample()
        var t = 0L
        repeat(15_000) {
            t += HZ_500
            sample.gxDegSec = 2f; sample.gyDegSec = 0f; sample.gzDegSec = 0f
            sample.axG = level[0]; sample.ayG = level[1]; sample.azG = level[2]
            sample.magValid = false
            sample.calibrated = true
            sample.hostNanos = t
            tracker.accumulate(sample)
        }
        assertTrue("was ${tracker.pitchDeg}", abs(tracker.pitchDeg) < 2f)
    }

    @Test
    fun `pitch and roll stay inside the published range`() {
        val tracker = HeadOrientationTracker()
        var t = 0L
        repeat(20_000) {
            t += HZ_1K
            tracker.accumulate(30f, 30f, 0f, t)
        }
        assertTrue(tracker.pitchDeg in -90f..90f)
        assertTrue(tracker.rollDeg in -90f..90f)
        assertTrue(tracker.yawDeg in -180f..180f)
    }

    // --- helpers ---

    private fun tracker(magOn: Boolean) = HeadOrientationTracker(learnGyroBias = false).apply {
        magYawCorrection = magOn
    }

    /**
     * One synthetic report for a headset held level and still, apart from the gyro reporting [gz].
     * The magnetic field is mostly horizontal, which is what makes it informative about heading.
     */
    private fun feed(
        tracker: HeadOrientationTracker,
        gz: Float,
        t: Long,
        magValid: Boolean = true,
    ) {
        val sample = XrealImuSample().apply {
            gxDegSec = 0f; gyDegSec = 0f; gzDegSec = gz
            axG = 0f; ayG = 0f; azG = 1f
            mx = 0.1f; my = 0.95f; mz = -0.2f
            this.magValid = magValid
            calibrated = true
            hostNanos = t
        }
        tracker.accumulate(sample)
    }

    // ------------------------------------------------------------------ vehicle in rough air

    /**
     * A level, motionless head in a vehicle: two seconds of smooth ride, then thrown about
     * sideways and fore-aft by overlapping sways of around 0.1 g each, as in moderate turbulence,
     * for [seconds]. Returns the furthest pitch or roll strayed from level at any moment from the
     * first bump on, and leaves [tracker] in its final state; the clock ends at
     * `(2 + seconds)` s.
     */
    private fun roughAir(tracker: HeadOrientationTracker, seconds: Int): Float {
        var t = 0L
        repeat(2_000) {
            t += HZ_1K
            tracker.accumulate(0f, 0f, 0f, 0f, 0f, 1f, t)
        }
        var worst = 0f
        repeat(seconds * 1_000) { i ->
            t += HZ_1K
            val sec = i / 1000.0
            val side = (0.12 * sin(2 * Math.PI * 0.4 * sec) + 0.07 * sin(2 * Math.PI * 1.3 * sec)).toFloat()
            val fore = (0.09 * sin(2 * Math.PI * 0.55 * sec + 1.0)).toFloat()
            tracker.accumulate(0f, 0f, 0f, side, fore, 1f, t)
            worst = maxOf(worst, kotlin.math.abs(tracker.pitchDeg), kotlin.math.abs(tracker.rollDeg))
        }
        return worst
    }

    @Test
    fun `rough air does not make a level picture twitch`() {
        val tracker = HeadOrientationTracker()
        val worst = roughAir(tracker, seconds = 30)
        // Each sway on its own reads as 5-7 degrees of tilt; chasing them at the calm gain moves
        // the picture by a couple of degrees, back and forth. A fraction of a degree is not seen.
        assertTrue("picture strayed $worst deg in rough air", worst < 0.5f)
        assertTrue("should have noticed the ride is rough, was ${tracker.shakeLevel}", tracker.shakeLevel > 0.8f)
    }

    @Test
    fun `a still head is not mistaken for rough air`() {
        val tracker = HeadOrientationTracker()
        val level = gravityAt(0f, 0f)
        var t = 0L
        repeat(5_000) {
            t += HZ_1K
            tracker.accumulate(0f, 0f, 0f, level[0], level[1], level[2], t)
        }
        assertEquals(0f, tracker.shakeLevel, 0.001f)
    }

    @Test
    fun `a calm start on a tilted head is never judged rough`() {
        val tracker = HeadOrientationTracker()
        val tilted = gravityAt(25f, 0f)
        var t = 0L
        var worst = 0f
        repeat(8_000) {
            t += HZ_1K
            tracker.accumulate(0f, 0f, 0f, tilted[0], tilted[1], tilted[2], t)
            worst = maxOf(worst, tracker.shakeLevel)
        }
        assertTrue("calm start read as rough ($worst)", worst < 0.1f)
    }

    @Test
    fun `strong one-sided jolts after start-up are still seen as rough`() {
        val tracker = HeadOrientationTracker()
        var t = 0L
        repeat(14_000) { t += HZ_1K; tracker.accumulate(0f, 0f, 0f, 0f, 0f, 1f, t) }
        var worst = 0f
        repeat(10_000) { i ->
            t += HZ_1K
            val ax = 0.3f + 0.25f * sin(2f * Math.PI.toFloat() * 1.5f * i / 1000f)
            tracker.accumulate(0f, 0f, 0f, ax, 0f, 1f, t)
            worst = maxOf(worst, tracker.shakeLevel)
        }
        assertTrue("jolts above 0.14 g hid the rough ride ($worst)", worst > 0.5f)
    }

    @Test
    fun `a non-finite accelerometer reading does not poison the filter`() {
        val tracker = HeadOrientationTracker()
        val level = gravityAt(0f, 0f)
        var t = 0L
        repeat(2_000) { t += HZ_1K; tracker.accumulate(0f, 0f, 0f, level[0], level[1], level[2], t) }
        t += HZ_1K
        tracker.accumulate(0f, 0f, 0f, Float.NaN, 0f, 1f, t)
        repeat(2_000) { t += HZ_1K; tracker.accumulate(0f, 0f, 0f, level[0], level[1], level[2], t) }
        assertTrue(tracker.shakeLevel.isFinite())
        assertTrue(tracker.pitchDeg.isFinite() && tracker.rollDeg.isFinite())
        assertEquals(0f, tracker.shakeLevel, 0.01f)
    }

    @Test
    fun `it calms down again once the air does`() {
        val tracker = HeadOrientationTracker()
        roughAir(tracker, seconds = 10)
        var t = 12_000L * HZ_1K
        repeat(15_000) {
            t += HZ_1K
            tracker.accumulate(0f, 0f, 0f, 0f, 0f, 1f, t)
        }
        assertEquals(0f, tracker.shakeLevel, 0.01f)
    }

    @Test
    fun `a real tilt is still found in rough air, only more slowly`() {
        // The aircraft settles into a 10 degree bank while the bumps go on: "down" really has
        // moved, and the picture should come level with it rather than hang where it was.
        val tracker = HeadOrientationTracker()
        roughAir(tracker, seconds = 5)
        val banked = gravityAt(0f, 10f)
        var t = 7_000L * HZ_1K
        repeat(40_000) { i ->
            t += HZ_1K
            val sec = i / 1000.0
            val bump = (0.08 * sin(2 * Math.PI * 0.6 * sec)).toFloat()
            tracker.accumulate(0f, 0f, 0f, banked[0], banked[1] + bump, banked[2], t)
        }
        assertEquals(10f, tracker.rollDeg, 1.5f)
    }
}
