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

    @Test
    fun thePageGivesTheNameAndThePreviewOfItsVideo() {
        val options = """{"flashvars":{"metadata":{"movie":{"title":"A film","poster":"https://host/preview?id=1"},
            "videos":[{"name":"hd","url":"https://host/hd"}],"hlsManifestUrl":"https://host/video.m3u8"}}}"""
        val stream = VideoStreamExtractor.okRuStream("<div data-options=\"${options.replace("\"", "&quot;")}\">")!!
        assertEquals("A film", stream.title)
        assertEquals("https://host/preview?id=1", stream.posterUrl)
        assertEquals("https://host/video.m3u8", stream.url)
    }

    @Test
    fun theStreamOfAllQualitiesIsFoundUnderEitherName() {
        fun first(names: String): String {
            val options = """{"flashvars":{"metadata":{"videos":[{"name":"ultra","url":"https://host/4k"}]$names}}}"""
            return VideoStreamExtractor.okRuStream("<div data-options=\"${options.replace("\"", "&quot;")}\">")!!.url
        }
        assertEquals("https://host/new", first(""","ondemandHls":"https://host/new""""))
        assertEquals("https://host/old", first(""","hlsManifestUrl":"https://host/old","ondemandHls":"https://host/new""""))
        assertEquals("https://host/new", first(""","hlsManifestUrl":"","ondemandHls":"https://host/new""""))
        assertEquals("https://host/4k", first(""))
    }
}
