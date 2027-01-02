package com.teleteh.xplayer2.data.depth

import java.nio.ByteBuffer
import kotlin.math.abs

/** One run of the model on a made-up picture, and what makes a GPU's run unfit. */
internal class GpuTrial(val depth: FloatArray, val ms: Float) {

    enum class Fault { NO_NUMBERS, OTHER_DEPTH, SLOWER }

    /** [cpu] is the same run on the CPU, where the GPU has to earn trust; null where it has it. */
    fun fault(cpu: GpuTrial?): Fault? = when {
        !areNumbers(depth) -> Fault.NO_NUMBERS
        cpu == null -> null
        !agrees(depth, cpu.depth) -> Fault.OTHER_DEPTH
        ms > cpu.ms -> Fault.SLOWER
        else -> null
    }

    companion object {
        /** How far the two may be apart on average, as a part of the range of the CPU's depth. */
        private const val TOLERANCE = 0.1f

        fun areNumbers(depth: FloatArray): Boolean = depth.all { it.isFinite() }

        /** Whether the [pixels] of a picture are all about one colour. */
        fun isFlat(pixels: IntArray): Boolean {
            val first = pixels.firstOrNull() ?: return true
            return pixels.all { pixel ->
                (0..16 step 8).all { abs((pixel shr it and 0xFF) - (first shr it and 0xFF)) <= FLAT }
            }
        }

        private const val FLAT = 4

        fun agrees(gpu: FloatArray, cpu: FloatArray): Boolean {
            if (gpu.size != cpu.size || cpu.isEmpty()) return false
            var min = cpu[0]
            var max = cpu[0]
            var apart = 0.0
            for (i in cpu.indices) {
                min = minOf(min, cpu[i])
                max = maxOf(max, cpu[i])
                apart += abs(gpu[i] - cpu[i])
            }
            return apart / cpu.size <= (max - min) * TOLERANCE + 1e-3f
        }

        /**
         * Writes a picture of [size] x [size] into [out]: a slope from top to bottom with a block
         * in front of it, grained all over. Not a flat one: half-precision drivers divide zero by
         * zero on it.
         */
        fun picture(size: Int, out: ByteBuffer) {
            val block = size / 4 until size * 3 / 4
            for (y in 0 until size) for (x in 0 until size) {
                val grain = (x * 31 + y * 17) % 13 / 26f
                val value = y * 2f / size - 1f + grain + if (x in block && y in block) 1f else 0f
                repeat(3) { out.putFloat(value) }
            }
        }
    }
}
