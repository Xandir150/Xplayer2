package com.teleteh.xplayer2.util

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Test

class YaDiskStreamsTest {
    private val answer = JSONArray(
        """[{"dimension":"480p","url":"https://h/480.m3u8","size":{"height":480}},
            {"dimension":"adaptive","url":"https://h/master.m3u8","size":{}},
            {"dimension":"1080p","url":"https://h/1080.m3u8","size":{"height":1080}},
            {"dimension":"","url":"https://h/x.m3u8"}]"""
    )

    @Test
    fun theAdaptiveMasterComesFirstAsAutoThenTheHighest() {
        assertEquals(listOf("Auto", "1080p", "480p"), YaDiskStreams.parse(answer).map { it.label })
        assertEquals("https://h/master.m3u8", YaDiskStreams.parse(answer).first().url)
    }

    @Test
    fun anAnswerWithoutAMasterKeepsTheFixedQualities() {
        val fixed = JSONArray("""[{"dimension":"720p","url":"https://h/720.m3u8","size":{"height":720}}]""")
        assertEquals(listOf("720p"), YaDiskStreams.parse(fixed).map { it.label })
    }
}
