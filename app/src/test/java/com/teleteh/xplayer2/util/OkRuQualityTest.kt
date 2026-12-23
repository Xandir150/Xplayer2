package com.teleteh.xplayer2.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OkRuQualityTest {
    @Test
    fun ultraIs4KAndQuadIsBelowIt() {
        assertEquals("2160p", OkRuQuality.label("ultra"))
        assertEquals("1440p", OkRuQuality.label("quad"))
        assertEquals(
            listOf("ultra", "quad", "full", "hd", "sd", "low", "lowest", "mobile"),
            listOf("mobile", "full", "quad", "sd", "ultra", "low", "hd", "lowest").sortedBy { OkRuQuality.rank(it) }
        )
    }

    @Test
    fun anUnknownNameGoesLastUnderItsOwnName() {
        assertEquals("new", OkRuQuality.label("new"))
        assertTrue(OkRuQuality.rank("new") > OkRuQuality.rank("mobile"))
    }
}
