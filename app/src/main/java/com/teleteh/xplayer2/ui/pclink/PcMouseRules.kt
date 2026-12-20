package com.teleteh.xplayer2.ui.pclink

/**
 * The speed of a captured mouse on the PC's desktop, in fixed steps.
 *
 * A captured mouse reports raw counts with no acceleration, and how many counts a hand movement
 * makes depends on the mouse (its DPI) and on the phone. One fixed gain was too slow for some
 * Bluetooth mice: the user had to sweep the mouse across the desk to cross the desktop. The steps
 * are geometric, so each one feels like the same change, and the middle step is the old gain.
 */
object PcMouseSpeed {

    /** Gain per step. [DEFAULT_STEP] is 1.0, the gain before the slider existed. */
    val GAINS = floatArrayOf(0.25f, 0.35f, 0.5f, 0.7f, 1.0f, 1.4f, 2.0f, 2.8f, 4.0f)

    const val DEFAULT_STEP = 4

    val MAX_STEP = GAINS.size - 1

    /** A stored or slider step, kept inside the table. */
    fun clampStep(step: Int): Int = step.coerceIn(0, MAX_STEP)

    fun gainOf(step: Int): Float = GAINS[clampStep(step)]

    /** The figure next to the slider: "×1.0", "×0.35", "×4.0". */
    fun label(step: Int): String {
        val text = String.format(java.util.Locale.ROOT, "%.2f", gainOf(step))
        return "×" + if (text.endsWith("0")) text.dropLast(1) else text
    }
}

/**
 * When the remote must leave the mouse alone because the user is typing.
 *
 * Pointer capture is requested on a focused view. While the PC keyboard is up the hidden text view
 * has focus, and taking capture would pull focus off it and close the keyboard. But the text view
 * keeps focus after the keyboard goes away (the user closes it with the system Back or a swipe, so
 * this screen is not told), and the old rule "text view focused = keep away" then kept the mouse
 * uncaptured for the rest of the session. The keyboard being on screen is the real condition.
 *
 * [msSinceKeyboardAsked] covers the short time between asking for the keyboard and the keyboard
 * being on screen: without it, the one-second tick could take focus back before the keyboard opens.
 */
object PcCaptureRule {

    const val KEYBOARD_OPENING_MS = 1_500L

    fun yieldsToKeyboard(textFocused: Boolean, imeVisible: Boolean, msSinceKeyboardAsked: Long): Boolean {
        if (!textFocused) return false
        if (imeVisible) return true
        return msSinceKeyboardAsked in 0 until KEYBOARD_OPENING_MS
    }
}
