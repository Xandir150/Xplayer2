package com.teleteh.xplayer2.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class PcDecoderStartTest {

    private val asked = mutableListOf<Boolean>()

    @Test
    fun aDecoderThatTakesTheSwitchesIsStartedOnce() {
        val got = withLowLatencyFallback { low -> asked += low; "codec" }
        assertEquals("codec", got)
        assertEquals(listOf(true), asked)
    }

    @Test
    fun aDecoderThatRefusesThemIsStartedWithoutThem() {
        val got = withLowLatencyFallback { low ->
            asked += low
            check(!low) { "unsupported" }
            "plain"
        }
        assertEquals("plain", got)
        assertEquals(listOf(true, false), asked)
    }

    @Test
    fun aDecoderThatDoesNotStartAtAllReportsBothReasons() {
        val error = assertThrows(IllegalStateException::class.java) {
            withLowLatencyFallback<String> { low -> asked += low; error("busy $low") }
        }
        assertEquals("busy false", error.message)
        assertEquals("busy true", error.suppressed.single().message)
        assertEquals(listOf(true, false), asked)
    }
}
