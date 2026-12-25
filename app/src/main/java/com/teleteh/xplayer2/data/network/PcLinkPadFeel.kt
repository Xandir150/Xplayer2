package com.teleteh.xplayer2.data.network

import kotlin.math.abs
import kotlin.math.roundToInt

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

/** Makes the events that the PC asked for out of the many samples of a controller. One thread only. */
class PcPadMotionMeter(hz: Int) {
    private val interval = 1.0 / hz.coerceAtLeast(1)
    private val sum = DoubleArray(3)
    private var count = 0
    private var force: DoubleArray? = null
    private var isSteady = true
    private var stillSince: Double? = null
    private var isStill = false
    private var due = Double.NEGATIVE_INFINITY

    /** The newest acceleration, in the units and axes of [PcPadMotion]. */
    fun force(x: Double, y: Double, z: Double) {
        val now = doubleArrayOf(x, y, z)
        if (!now.all(Double::isFinite)) return
        force?.let { last -> if (now.indices.any { abs(now[it] - last[it]) >= STEADY_FORCE }) isSteady = false }
        force = now
    }

    /** A sample of the rotation at [time] seconds. An event if one is due. */
    fun turn(x: Double, y: Double, z: Double, time: Double): PcPadMotion? {
        val now = doubleArrayOf(x, y, z)
        val force = force ?: return null
        if (!now.all(Double::isFinite)) return null
        val isQuiet = isSteady && now.all { abs(it) < STEADY_TURN }
        isSteady = true
        for (i in 0..2) sum[i] += now[i]
        count++
        stillSince = if (isQuiet) stillSince ?: time else null
        val wasStill = isStill
        isStill = stillSince?.let { time - it >= STILLNESS_S } == true
        // At once when it comes to rest, and when it moves again.
        val changed = isStill != wasStill
        if (!changed && time < due) return null
        val step = if (isStill) STILL_INTERVAL_S else interval
        due = if (changed || time - due > step) time + step else due + step
        val mean = if (isStill) listOf(0, 0, 0) else sum.map { whole(it / count) }
        sum.fill(0.0)
        count = 0
        return PcPadMotion(mean, force.map(::whole))
    }

    private fun whole(value: Double): Int = value.coerceIn(-1_000_000.0, 1_000_000.0).roundToInt()

    private companion object {
        /** So long without a movement is still, and then one event in a second is enough. */
        const val STILLNESS_S = 2.0
        const val STILL_INTERVAL_S = 1.0
        const val STEADY_TURN = 100
        const val STEADY_FORCE = 20
    }
}
