package com.teleteh.xplayer2.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ContainerTitleTest {

    private fun hex(s: String) = s.replace(" ", "").chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    /** An element with an 8 byte size, as mkvmerge writes the big ones. */
    private fun element(id: String, body: ByteArray): ByteArray {
        val size = ByteArray(8) { i -> (body.size.toLong() shr (8 * (7 - i))).toByte() }
        size[0] = 1
        return hex(id) + size + body
    }

    private val ebml = element("1A45DFA3", hex("4286 81 01"))
    private val title = element("7BA9", "Гадкий я 3 / Despicable Me 3 (2017) в 3Д".toByteArray())
    private val info = element("1549A966", element("2AD7B1", hex("0F4240")) + title)
    private val void = element("EC", ByteArray(4000))
    private val film = ebml + element("18538067", element("114D9B74", ByteArray(50)) + void + info)

    @Test
    fun `finds the title after the seek table and the padding`() {
        assertEquals("Гадкий я 3 / Despicable Me 3 (2017) в 3Д", MatroskaTitle.find(film).title)
    }

    @Test
    fun `a segment of unknown size is read too`() {
        val live = ebml + hex("18538067 01FFFFFFFFFFFFFF") + info
        assertEquals("Гадкий я 3 / Despicable Me 3 (2017) в 3Д", MatroskaTitle.find(live).title)
    }

    @Test
    fun `any cut of the file asks for more and never fails`() {
        for (length in 0 until film.size) {
            val r = MatroskaTitle.find(film, length)
            assertNull("at $length", r.title)
            if (length > 12) assertTrue("at $length", r.more)
        }
    }

    @Test
    fun `a file without a title stops at the film itself`() {
        val untitled = ebml + element("18538067",
            element("1549A966", element("2AD7B1", hex("0F4240"))) + element("1F43B675", ByteArray(10)) + info)
        val r = MatroskaTitle.find(untitled)
        assertNull(r.title)
        assertFalse(r.more)
    }

    @Test
    fun `other files and damaged ones give nothing`() {
        assertNull(MatroskaTitle.find("ftypisom and so on, an MP4".toByteArray()).title)
        assertFalse(MatroskaTitle.find("ftypisom and so on, an MP4".toByteArray()).more)
        assertNull(MatroskaTitle.find(ByteArray(64)).title)
        assertNull(MatroskaTitle.find(ByteArray(64) { 0xFF.toByte() }).title)
        // A title that says it is huge.
        assertNull(MatroskaTitle.find(ebml + hex("18538067 01FFFFFFFFFFFFFF 7BA9 08FFFFFFFF") + ByteArray(50)).title)
        val random = java.util.Random(7)
        repeat(2000) {
            val junk = film.copyOf()
            repeat(6) { junk[random.nextInt(junk.size)] = random.nextInt(256).toByte() }
            MatroskaTitle.find(junk)
        }
    }

    @Test
    fun `site addresses and empty words are not titles`() {
        assertEquals("Indiana Jones and the Temple of Doom (1984)", usefulTitle(" Indiana Jones and  the Temple of Doom (1984) "))
        assertEquals("The Mandalorian & Grogu.2026.WEBRip.H264.DD51", usefulTitle("The Mandalorian & Grogu.2026.WEBRip.H264.DD51"))
        assertEquals("1917", usefulTitle("1917"))
        for (junk in listOf(null, "", " ", "-", "www.films.example", "Downloaded from https://a.example/x", "torrents.org", "Untitled"))
            assertNull("$junk", usefulTitle(junk))
    }

    @Test
    fun `file name from the server's header`() {
        assertEquals("Film 1.mkv", fileNameFromDisposition("attachment; filename=\"Film 1.mkv\""))
        assertEquals("Film.mkv", fileNameFromDisposition("attachment; filename=Film.mkv; size=3"))
        assertEquals("Фильм+1.mkv", fileNameFromDisposition(
            "attachment; filename=\"x.mkv\"; filename*=UTF-8''%D0%A4%D0%B8%D0%BB%D1%8C%D0%BC+1.mkv"))
        assertEquals("passwd", fileNameFromDisposition("attachment; filename=\"../../etc/passwd\""))
        assertEquals("a\"b.mkv", fileNameFromDisposition("attachment; filename=\"a\\\"b.mkv\""))
        assertNull(fileNameFromDisposition("inline"))
        assertNull(fileNameFromDisposition(null))
    }
}
