package com.teleteh.xplayer2.ui.util

import org.junit.Assert.assertEquals
import org.junit.Test

class SceneryDrawableTest {
    @Test fun aFilmKeepsItsColours() {
        val key = "content://media/external/video/42"
        assertEquals(SceneryDrawable.paletteIndex(key), SceneryDrawable.paletteIndex(String(key.toCharArray())))
    }

    @Test fun filmsComeInSeveralColours() {
        val used = (1..40).map { SceneryDrawable.paletteIndex("content://media/external/video/$it") }.toSet()
        assertEquals(setOf(0, 1, 2, 3), used)
    }
}
