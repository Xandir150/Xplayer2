package com.teleteh.xplayer2.util

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoStreamExtractorTest {
    @Test fun takesVideosFromEveryVkDomain() {
        for (host in listOf("vk.com", "m.vk.com", "vk.ru", "m.vk.ru", "vkvideo.ru")) {
            assertTrue(host, VideoStreamExtractor.isVkVideo(host, "/video-225720479_456239202"))
        }
    }

    @Test fun lookalikeHostsAndOtherPagesAreNotVideos() {
        for (host in listOf("notvk.ru", "vk.ru.evil.com", "xvkvideo.ru", "example.com")) {
            assertFalse(host, VideoStreamExtractor.isVkVideo(host, "/video-1_2"))
        }
        assertFalse(VideoStreamExtractor.isVkVideo("vk.ru", "/feed"))
        assertFalse(VideoStreamExtractor.isVkVideo("vk.ru", null))
    }
}
