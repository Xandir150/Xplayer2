package com.teleteh.xplayer2.data.glasses

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/**
 * The gyro's zero-rate offset: what it reports while nothing turns.
 *
 * Gravity corrects pitch and roll, but nothing measures yaw, so an offset left in the yaw rate
 * turns a pinned screen for as long as the film runs: an Air 2 Pro reads 0.25 deg/s at rest, which
 * is 15 degrees a minute. The offset also changes as the glasses warm up, so the factory value
 * alone is not enough.
 *
 * The offset must be told from a real turn. An average over the last seconds cannot do that: it
 * takes every turn of the head for an offset and moves the picture back after it. So it is learnt
 * only when the head is known not to turn:
 *
 *  - **still**: glasses lying down, or a moment without any movement. The readings hardly vary for
 *    [FIRST_WINDOWS] half-seconds, and their mean is the offset. A slow, even turn varies little
 *    too, so a reading far from the known offset has to last for [CHANGE_WINDOWS].
 *  - **watching**: worn, the head is never quite still, but it turns now and then and rests in
 *    between. The middle half of [WATCH_WINDOWS] half-second rates leaves the turns out. It may move
 *    an offset that is [sure] only by [WATCH_STEP], so no way of moving the head can carry it off.
 *
 * Fed on the IMU reader thread; the offset may be read from any.
 */
internal class GyroBias {

    /** deg/s, in the gyro's axes. */
    @Volatile var x = 0f; private set
    @Volatile var y = 0f; private set
    @Volatile var z = 0f; private set

    /** An offset has been measured, or was remembered from the last time. */
    @Volatile var known = false; private set

    /** The offset has been seen on these glasses now, at rest or in several windows that agree. */
    private var sure = false

    /** Starts from an offset measured earlier on the same glasses. A better one may still replace it. */
    fun start(x: Float, y: Float, z: Float) {
        reset()
        if (!(abs(x) <= MAX_OFFSET && abs(y) <= MAX_OFFSET && abs(z) <= MAX_OFFSET)) return
        this.x = x; this.y = y; this.z = z
        known = true
    }

    fun reset() {
        x = 0f; y = 0f; z = 0f
        known = false
        sure = false
        watched = 0
        guesses = 0
        clearStill()
        hasLast = false
        clearWatch()
    }

    // The current still window: count, time, sums and sums of squares of gyro (0..2) and accel (3..5).
    private var n = 0
    private var stillSec = 0f
    private val sum = DoubleArray(6)
    private val square = DoubleArray(6)

    // Means of the window before, if that one was still, and how many in a row agreed.
    private var hasLast = false
    private var agreed = 0
    private var lastX = 0f
    private var lastY = 0f
    private var lastZ = 0f
    private val lastDown = FloatArray(3)

    // Rates of the last half-seconds, whether still or not, for each axis. Yaw is not enough: with
    // the head tilted back, in bed, it is mostly the roll axis that turns the picture sideways.
    private val rates = Array(3) { FloatArray(WATCH_WINDOWS) }
    private var rateCount = 0
    private val seen = FloatArray(3)
    private var watched = 0
    private var guesses = 0

    /** One raw sample: gyro in deg/s, accelerometer in g (zeros when there is none). */
    fun add(gx: Float, gy: Float, gz: Float, ax: Float, ay: Float, az: Float, dt: Float) {
        if (!(gx + gy + gz + ax + ay + az).isFinite()) {
            clearStill(); hasLast = false; clearWatch()
            return
        }
        put(0, gx); put(1, gy); put(2, gz); put(3, ax); put(4, ay); put(5, az)
        n++
        stillSec += dt
        if (stillSec >= STILL_SEC) {
            if (n >= MIN_SAMPLES) {
                watch()
                closeStill()
            } else hasLast = false
            clearStill()
        }
    }

    private fun watch() {
        for (i in 0..2) rates[i][rateCount] = mean(i)
        if (++rateCount < WATCH_WINDOWS) return
        rateCount = 0
        val quarter = WATCH_WINDOWS / 4
        var agree = watched > 0
        var restless = false
        var complete = true
        for (i in 0..2) {
            val r = rates[i]
            r.sort()
            // Half of the time the head hardly turned, or the middle says little.
            if (r[3 * quarter] - r[quarter] > WATCH_SPREAD) restless = true
            var middle = 0f
            for (k in quarter until 3 * quarter) middle += r[k]
            middle /= 2 * quarter
            if (abs(middle - offset(i)) > MAX_WATCHED) {
                // This axis is really turning, or its offset is out of reach. The others still learn.
                agree = false
                complete = false
                seen[i] = offset(i)
                continue
            }
            if (abs(middle - seen[i]) > WATCH_AGREE) agree = false
            seen[i] = middle
        }
        if (restless) {
            // Little is better than nothing: without any offset the picture turns all the time.
            if (!known) {
                guesses++
                x += (seen[0] - x) / guesses
                y += (seen[1] - y) / guesses
                z += (seen[2] - z) / guesses
            }
            watched = 0
            return
        }
        watched = if (agree) watched + 1 else 1
        val step = if (sure) WATCH_STEP else if (known) WATCH_STEP_UNSURE else MAX_WATCHED
        x += (seen[0] - x).coerceIn(-step, step)
        y += (seen[1] - y).coerceIn(-step, step)
        z += (seen[2] - z).coerceIn(-step, step)
        // An axis that was left out is not measured, and must not be saved as if it were.
        if (complete) known = true
        // Measurements that agree are not enough: the offset must have got there, or the small step
        // would hold it back for minutes.
        if (watched >= SURE_WINDOWS && reached(seen[0], seen[1], seen[2])) sure = true
    }

    private fun offset(i: Int) = when (i) { 0 -> x; 1 -> y; else -> z }

    private fun reached(mx: Float, my: Float, mz: Float) =
        abs(mx - x) < WATCH_AGREE && abs(my - y) < WATCH_AGREE && abs(mz - z) < WATCH_AGREE

    private fun closeStill() {
        val still = spread(0) < STILL_DEG_SEC && spread(1) < STILL_DEG_SEC && spread(2) < STILL_DEG_SEC &&
            spread(3) < STILL_G && spread(4) < STILL_G && spread(5) < STILL_G
        if (!still) {
            hasLast = false
            agreed = 0
            return
        }
        val mx = mean(0); val my = mean(1); val mz = mean(2)
        // Two windows in a row must agree, also about which way is down: an even, slow turn varies
        // little too.
        val steady = hasLast && abs(mx - lastX) < AGREE_DEG_SEC &&
            abs(my - lastY) < AGREE_DEG_SEC && abs(mz - lastZ) < AGREE_DEG_SEC &&
            (0..2).all { abs(mean(3 + it) - lastDown[it]) < AGREE_G }
        // The speakers spoil a window now and then: that costs two, not the whole row. A jump is
        // something else, a turn that begins or ends, and starts a new row.
        val jump = !hasLast || abs(mx - lastX) > JUMP_DEG_SEC || abs(my - lastY) > JUMP_DEG_SEC ||
            abs(mz - lastZ) > JUMP_DEG_SEC
        agreed = if (steady) agreed + 1 else if (jump) 1 else (agreed - 2).coerceAtLeast(1)
        hasLast = true
        lastX = mx; lastY = my; lastZ = mz
        for (i in 0..2) lastDown[i] = mean(3 + i)
        if (abs(mx) > MAX_OFFSET || abs(my) > MAX_OFFSET || abs(mz) > MAX_OFFSET) return
        // Once an offset is known, it moves by hundredths as the glasses warm up.
        val near = known && abs(mx - x) < KNOWN_CHANGE && abs(my - y) < KNOWN_CHANGE &&
            abs(mz - z) < KNOWN_CHANGE
        val needed = if (near) 2 else if (known) CHANGE_WINDOWS else FIRST_WINDOWS
        if (!steady || agreed < needed) return
        val share = if (near) STILL_SHARE else 1f
        x += (mx - x) * share
        y += (my - y) * share
        z += (mz - z) * share
        known = true
        if (reached(mx, my, mz)) sure = true
        clearWatch()
    }

    private fun put(i: Int, v: Float) {
        sum[i] += v.toDouble()
        square[i] += v.toDouble() * v
    }

    private fun mean(i: Int) = (sum[i] / n).toFloat()

    private fun spread(i: Int): Float {
        val m = sum[i] / n
        return sqrt(max(0.0, square[i] / n - m * m)).toFloat()
    }

    private fun clearStill() {
        n = 0
        stillSec = 0f
        sum.fill(0.0)
        square.fill(0.0)
    }

    private fun clearWatch() {
        rateCount = 0
    }

    companion object {
        const val STILL_SEC = 0.5f
        private const val MIN_SAMPLES = 25

        /**
         * The glasses' own speakers shake them: the readings of an Air 2 Pro lying on a table with a
         * film running vary by up to 0.2 deg/s and 0.04 g. Their half-second means stay within
         * 0.006 deg/s, which no head does.
         */
        private const val STILL_DEG_SEC = 0.3f
        private const val STILL_G = 0.05f
        private const val AGREE_DEG_SEC = 0.03f
        private const val JUMP_DEG_SEC = 0.1f
        /** Half a degree of tilt in half a second. */
        private const val AGREE_G = 0.01f
        private const val STILL_SHARE = 0.3f
        private const val KNOWN_CHANGE = 0.3f
        const val FIRST_WINDOWS = 4
        const val CHANGE_WINDOWS = 20

        const val WATCH_WINDOWS = 40
        private const val WATCH_SPREAD = 0.6f
        /** deg/s in 20 seconds; warming up moves the offset of an Air 2 Pro far slower. */
        const val WATCH_STEP = 0.02f
        private const val WATCH_STEP_UNSURE = 0.1f
        private const val WATCH_AGREE = 0.06f
        private const val SURE_WINDOWS = 3
        /** Further than this from the offset, for ten seconds of twenty, is a vehicle in a bend. */
        private const val MAX_WATCHED = 1.2f

        /** Far above the offset of a working gyro. */
        const val MAX_OFFSET = 3f
    }
}
