package com.teleteh.xplayer2.player

/**
 * How evenly pictures pass one point on the way from a PC to the glasses, for
 * `scripts/check_smoothness.sh pc`. Only counts: nothing here changes when a picture is shown.
 *
 * [mark] is called by one thread at a time; [report] may be called by any other.
 */
internal class PictureSteps(private val name: String, private val wallMillis: () -> Long = System::currentTimeMillis) {
    private val limits = longArrayOf(8, 25, 42, 75)
    private val steps = LongArray(limits.size + 1)
    private val longOnes = ArrayDeque<String>()
    private var count = 0L
    private var first = 0L
    private var last = 0L

    @Synchronized
    fun mark(nanos: Long = System.nanoTime()) {
        if (count++ > 0) {
            val step = (nanos - last) / 1_000_000L
            val at = limits.indexOfFirst { step < it }
            steps[if (at < 0) limits.size else at]++
            if (step >= LONG_MS) {
                if (longOnes.size == KEPT) longOnes.removeFirst()
                longOnes.addLast("$step@${wallMillis()}")
            }
        } else {
            first = nanos
        }
        last = nanos
    }

    /** `name=count` of the counter that began at `from`, both times in ms, `steps=under 8/8-24/25-41/42-74/75 ms and more`, `long=ms@clock,…` */
    @Synchronized
    fun report(nanos: Long = System.nanoTime()): String =
        "$name=$count from=${first / 1_000_000L} now=${nanos / 1_000_000L} steps=${steps.joinToString("/")} long=${longOnes.joinToString(",")}"

    private companion object {
        const val LONG_MS = 42L
        /** A desktop that stands still makes four a second, a scroll of half a minute a few. */
        const val KEPT = 40
    }
}
