package com.teleteh.xplayer2.player

import org.junit.Assert.assertArrayEquals
import org.junit.Test

/** The audio languages a film is asked for ([PreferredAudio]). */
class PreferredAudioTest {

    @Test
    fun `the app language leads and the phone's others follow`() {
        assertArrayEquals(arrayOf("tr", "en"), PreferredAudio.languages(listOf("tr-TR", "en-US")))
    }

    @Test
    fun `regions collapse and repeats are dropped`() {
        assertArrayEquals(arrayOf("en", "tr"), PreferredAudio.languages(listOf("en-US", "en-GB", "tr", "TR_tr")))
    }

    @Test
    fun `the language picked last leads`() {
        assertArrayEquals(arrayOf("ru", "en"), PreferredAudio.languages(listOf("en-US"), "ru"))
        assertArrayEquals(arrayOf("ru", "en"), PreferredAudio.languages(listOf("en-US", "ru-RU"), "ru"))
        assertArrayEquals(arrayOf("en"), PreferredAudio.languages(listOf("en-US"), null))
    }

    @Test
    fun `nothing usable asks for nothing`() {
        assertArrayEquals(emptyArray<String>(), PreferredAudio.languages(listOf("", "und")))
        assertArrayEquals(emptyArray<String>(), PreferredAudio.languages(emptyList()))
    }
}
