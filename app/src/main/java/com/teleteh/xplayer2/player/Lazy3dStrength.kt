package com.teleteh.xplayer2.player

/** The depth of a converted 2D film, in percent of the default. It can only be made stronger. */
internal object Lazy3dStrength {
    /** The default is the end stop: "less" pressed a few times always leads back to it. */
    const val MIN = 100
    /** Twice the default: already more than a film made in 3D, and torn edges begin to show. */
    const val MAX = 200
    private const val STEP = 25

    fun sane(value: Int): Int = value.coerceIn(MIN, MAX)

    fun step(value: Int, steps: Int): Int = sane(value + steps * STEP)
}
