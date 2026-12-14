package com.teleteh.xplayer2.player

/** Shared by the direct video surface and the per-eye GL renderer. */
internal fun getTargetAspectRatio(mode: Int, fallbackAspect: Float): Float = when (mode) {
    1 -> 16f / 9f
    2 -> 4f / 3f
    3 -> 21f / 9f
    4 -> 32f / 9f
    5 -> 1f / 1f
    6 -> 2.39f
    else -> fallbackAspect
}
