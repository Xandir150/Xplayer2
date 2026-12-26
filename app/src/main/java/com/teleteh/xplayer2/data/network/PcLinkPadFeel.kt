package com.teleteh.xplayer2.data.network

import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** What the PC wants of a controller until it says something else. */
data class PcPadWish(
    /** 0xRRGGBB, or null: the light is none of its business. */
    val light: Int? = null,
    /** The most events in a second about how it moves; 0 for none. */
    val motionHz: Int = 0
)

/** The fingers on a touchpad. Each keeps its place while it is down. */
data class PcPadTouch(val first: Finger? = null, val second: Finger? = null) {
    /** From the top left corner, 0..65535. */
    data class Finger(val x: Int, val y: Int)

    fun hasSamePlaces(other: PcPadTouch): Boolean =
        (first == null) == (other.first == null) && (second == null) == (other.second == null)

    companion object {
        val NONE = PcPadTouch()
    }
}

/**
 * How a controller moves. It lies flat, its light away from the player: X points to the right, Y up and Z
 * to the player.
 */
data class PcPadMotion(
    /** Hundredths of a degree per second about X, Y and Z, by the right-hand rule. */
    val turn: List<Int>,
    /** Thousandths of g; [0, 1000, 0] at rest. */
    val force: List<Int>
) {
    companion object {
        /** From radians per second, as Android has it. */
        const val TURN_UNIT = 18000 / Math.PI

        /** From m/s². */
        const val FORCE_UNIT = 1000 / 9.80665
    }
}

data class PcPadBattery(val percent: Int, val charging: Boolean)

/**
 * Finds out when a controller lies still, and what its sensors say then: a phone may hand them over
 * without the calibration of the controller, and then one on a table seems to turn.
 */
class PcPadRest(saved: String? = null) {
    /** Null until the first rest ever. */
    @Volatile
    var turn: DoubleArray? = null
        private set
    @Volatile
    var weight = 1000.0
        private set
    @Volatile
    var isStill = false
        private set

    private var center = DoubleArray(6)
    private var low = DoubleArray(6)
    private var high = DoubleArray(6)
    private var sum = DoubleArray(6)
    private var count = 0
    private var since = 0.0

    /** Whether [turn] is of this start of the app. What was saved before gives way at once. */
    private var isMeasured = false

    init {
        val numbers = saved?.split(' ')?.mapNotNull(String::toDoubleOrNull)?.filter(Double::isFinite).orEmpty()
        if (numbers.size == 4) {
            turn = numbers.take(3).toDoubleArray()
            weight = numbers[3].coerceIn(LEAST_WEIGHT, MOST_WEIGHT)
        }
    }

    /** For another start of the app. */
    fun toSave(): String? = turn?.let { (it.toList() + weight).joinToString(" ") }

    /** Turn and force together. Two screens may hand a controller over with both still listening. */
    @Synchronized
    fun add(sample: DoubleArray, time: Double) {
        if (count == 0 || time < since || time - since > 2 * WAIT_S) return restart(sample, time)
        if (isStill) {
            if (!sample.indices.all { abs(sample[it] - center[it]) <= spread(it) }) return restart(sample, time)
        } else {
            for (i in sample.indices) {
                low[i] = minOf(low[i], sample[i])
                high[i] = maxOf(high[i], sample[i])
            }
            if (!sample.indices.all { high[it] - low[it] <= spread(it) }) return restart(sample, time)
        }
        for (i in sample.indices) sum[i] += sample[i]
        count++
        if (time - since < if (isStill) 1.0 else WAIT_S) return
        val mean = DoubleArray(6) { sum[it] / count }
        center = if (isStill) near(center, mean) else mean
        val length = sqrt(mean[3] * mean[3] + mean[4] * mean[4] + mean[5] * mean[5])
        val old = turn.takeIf { isMeasured }
        turn = mean.copyOf(3).let { if (old == null) it else near(old, it) }
        // Nothing that is held or lies somewhere weighs less or more.
        weight = (if (old == null) length else weight + (length - weight) / 10).coerceIn(LEAST_WEIGHT, MOST_WEIGHT)
        isMeasured = true
        isStill = true
        begin(sample, time)
    }

    /** Slowly, or a long and even turn would be taken for the rest. */
    private fun near(old: DoubleArray, new: DoubleArray) = DoubleArray(old.size) { old[it] + (new[it] - old[it]) / 10 }

    private fun restart(sample: DoubleArray, time: Double) {
        isStill = false
        low = sample.copyOf()
        high = sample.copyOf()
        begin(sample, time)
    }

    private fun begin(sample: DoubleArray, time: Double) {
        sum = sample.copyOf()
        count = 1
        since = time
    }

    private companion object {
        const val WAIT_S = 2.0
        const val LEAST_WEIGHT = 500.0
        const val MOST_WEIGHT = 2000.0

        /** So close together are the samples of one that lies still. In a hand they are not. */
        fun spread(i: Int): Double = if (i < 3) 100.0 else 40.0
    }
}

/**
 * Makes the events that the PC asked for out of the many samples of a controller. One thread only.
 * [rest] outlives a pause.
 */
class PcPadMotionMeter(hz: Int, private val rest: PcPadRest = PcPadRest()) {
    private val interval = 1.0 / hz.coerceAtLeast(1)
    private val sum = DoubleArray(3)
    private var count = 0
    private var force: DoubleArray? = null
    private var due = Double.NEGATIVE_INFINITY

    /** The newest acceleration, in the units and axes of [PcPadMotion]. */
    fun force(x: Double, y: Double, z: Double) {
        doubleArrayOf(x, y, z).let { if (it.all(Double::isFinite)) force = it }
    }

    /** A sample of the rotation at [time] seconds. An event if one is due. */
    fun turn(x: Double, y: Double, z: Double, time: Double): PcPadMotion? {
        val now = doubleArrayOf(x, y, z)
        val force = force ?: return null
        if (!now.all(Double::isFinite)) return null
        val wasStill = rest.isStill
        rest.add(now + force, time)
        val isStill = rest.isStill
        // The stillness before it would make the start of a turn small.
        if (wasStill && !isStill) clear()
        for (i in 0..2) sum[i] += now[i]
        count++
        // At once when it comes to rest, and when it moves again.
        val changed = isStill != wasStill
        if (!changed && time < due) return null
        val step = if (isStill) STILL_INTERVAL_S else interval
        due = if (changed || time - due > step) time + step else due + step
        val zero = rest.turn
        val mean = List(3) { if (isStill || zero == null) 0 else whole(sum[it] / count - zero[it]) }
        clear()
        return PcPadMotion(mean, force.map { whole(it * 1000 / rest.weight) })
    }

    private fun clear() {
        sum.fill(0.0)
        count = 0
    }

    private fun whole(value: Double): Int = value.coerceIn(-1_000_000.0, 1_000_000.0).roundToInt()

    private companion object {
        /** While it lies still one event in a second is enough. */
        const val STILL_INTERVAL_S = 1.0
    }
}
