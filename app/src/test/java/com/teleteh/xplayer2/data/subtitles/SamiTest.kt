package com.teleteh.xplayer2.data.subtitles

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SamiTest {
    private val two = """
        <SAMI><HEAD><STYLE TYPE="text/css"><!--
        P { margin-left:8pt; font-family: sans-serif; }
        .KRCC { Name:한국어; lang:ko-KR; SAMIType:CC; }
        .ENCC { Name:English; lang:en-US; SAMIType:CC; }
        --></STYLE></HEAD><BODY>
        <SYNC Start=1000><P Class=KRCC>안녕<br>하세요
        <P Class=ENCC><i>Hello</i>
        <SYNC Start=2500><P Class=KRCC>&nbsp;
        <P Class=ENCC>&nbsp;
        <SYNC Start=3723004><P Class=ENCC><font color="ffff00">Yellow</font> &amp; <span>more</span>
        </BODY></SAMI>
    """.trimIndent()

    @Test
    fun `each language becomes a track of its own`() {
        val tracks = Sami.convert(two)
        assertEquals(listOf("ko-KR", "en-US"), tracks.map { it.language })
        assertEquals(listOf("한국어", "English"), tracks.map { it.name })
        assertEquals("1\n00:00:01,000 --> 00:00:02,500\n안녕\n하세요\n\n", tracks[0].srt)
    }

    @Test
    fun `a blank sync ends the line and the last one lasts a while`() {
        assertEquals(
            "1\n00:00:01,000 --> 00:00:02,500\n<i>Hello</i>\n\n" +
                "2\n01:02:03,004 --> 01:02:08,004\n<font color=\"#ffff00\">Yellow</font> &amp; more\n\n",
            Sami.convert(two)[1].srt
        )
    }

    @Test
    fun `a file without style classes or paragraphs is one track`() {
        val tracks = Sami.convert("<SAMI><BODY><SYNC Start=\"0\">One<SYNC Start=10>Two</BODY></SAMI>")
        assertEquals(1, tracks.size)
        assertTrue(tracks[0].srt.startsWith("1\n00:00:00,000 --> 00:00:00,010\nOne\n"))
    }

    @Test
    fun `what is not sami gives nothing`() {
        assertEquals(emptyList<Sami.Track>(), Sami.convert(""))
        assertEquals(emptyList<Sami.Track>(), Sami.convert("just some text"))
        assertEquals(emptyList<Sami.Track>(), Sami.convert("<SAMI><BODY><SYNC Start=99999999999999999999>x</BODY>"))
    }
}
