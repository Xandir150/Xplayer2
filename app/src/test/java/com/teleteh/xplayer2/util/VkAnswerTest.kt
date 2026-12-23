package com.teleteh.xplayer2.util

import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VkAnswerTest {
    private fun answered(json: String) = VideoStreamExtractor.vkAnswered(JSONObject(json))

    @Test
    fun `an empty or missing list is an answer`() {
        assertTrue(answered("""{"payload":[0,[{"playlist_-999":{"list":[],"count":0}},null]]}"""))
        assertTrue(answered("""{"payload":[0,[]]}"""))
        assertTrue(answered("""{"payload":["0",[]]}"""))
    }

    @Test
    fun `any other code or shape is a refusal`() {
        assertFalse(answered("""{"payload":["2",["\"123\"","0"]]}"""))
        assertFalse(answered("""{"payload":[]}"""))
        assertFalse(answered("""{"error":"x"}"""))
    }
}
