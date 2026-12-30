package com.teleteh.xplayer2.ui.fold

/** Window coordinates in, local coordinates out. Zero-width folds are valid. */
internal object FoldGeometry {
    data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        val width get() = right - left
        val height get() = bottom - top
    }
    data class Panes(val first: Box, val second: Box)

    fun transportGap(span: Int, buttons: Int, maxGap: Int, gaps: Int = 2): Int =
        ((span - buttons) / gaps).coerceIn(0, maxGap)

    // When the keyboard leaves only a sliver past the hinge, put the whole UI
    // in the remaining pane. Do not regain space by spanning the obstruction.
    fun browser(panes: Panes, horizontal: Boolean, minimum: Int): Pair<Box, Box?> {
        fun extent(box: Box) = if (horizontal) box.height else box.width
        val a = extent(panes.first)
        val b = extent(panes.second)
        if (minOf(a, b) < minimum) return (if (a >= b) panes.first else panes.second) to null
        return panes.first to panes.second
    }

    fun split(content: Box, fold: Box, horizontal: Boolean, includeEdge: Boolean = false): Panes? {
        if (content.width <= 0 || content.height <= 0) return null
        return if (horizontal) {
            // IME may end inside the hinge. Retain the usable pane and a zero-height strip.
            if (includeEdge && fold.left <= content.left && fold.right >= content.right &&
                fold.top in (content.top + 1) until content.bottom && fold.bottom >= content.bottom) {
                return Panes(content.copy(bottom = fold.top), content.copy(top = content.bottom))
            }
            if (fold.left > content.left || fold.right < content.right ||
                fold.top <= content.top || fold.bottom >= content.bottom) return null
            Panes(Box(content.left, content.top, content.right, fold.top),
                Box(content.left, fold.bottom, content.right, content.bottom))
        } else {
            if (fold.top > content.top || fold.bottom < content.bottom ||
                fold.left <= content.left || fold.right >= content.right) return null
            Panes(Box(content.left, content.top, fold.left, content.bottom),
                Box(fold.right, content.top, content.right, content.bottom))
        }
    }
}
