package com.teleteh.xplayer2.data

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FilmCoverTest {
    private fun id(value: Long): ByteArray =
        (3 downTo 0).map { (value shr (8 * it)).toByte() }.dropWhile { it == 0.toByte() }.toByteArray()

    /** Always with an eight-byte size, so that a position can be put in afterwards. */
    private fun el(id: Long, vararg body: ByteArray): ByteArray {
        val content = body.fold(ByteArray(0)) { a, b -> a + b }
        val size = (0 until 8).map { ((content.size.toLong() or (1L shl 56)) shr (8 * (7 - it))).toByte() }.toByteArray()
        return id(id) + size + content
    }

    private fun number(value: Long) = (7 downTo 0).map { (value shr (8 * it)).toByte() }.toByteArray()

    private fun seek(target: Long, position: Long) =
        el(0x4DBB, el(0x53AB, id(target)), el(0x53AC, number(position)))

    private fun attached(name: String, mime: String, data: ByteArray) =
        el(0x61A7, el(0x466E, name.toByteArray()), el(0x4660, mime.toByteArray()), el(0x465C, data))

    private val head = el(0x1A45DFA3, ByteArray(20))
    private val film = el(0x1F43B675, ByteArray(300_000))
    private val upright = ByteArray(9000) { (it % 251).toByte() }
    private val other = ByteArray(50) { 7 }

    private class Reader(val file: ByteArray) {
        var bytes = 0
        fun read(from: Long, length: Int): ByteArray? {
            if (from < 0 || from > file.size) return null
            val part = file.copyOfRange(from.toInt(), minOf(file.size, from.toInt() + length))
            bytes += part.size
            return part
        }
    }

    private fun withIndex(attachments: ByteArray): ByteArray {
        val indexSize = el(0x114D9B74, seek(0x1941A469, 0)).size
        val index = el(0x114D9B74, seek(0x1941A469, (indexSize + film.size).toLong()))
        return head + el(0x18538067, index, film, attachments)
    }

    @Test
    fun coverAtTheEndIsFoundThroughTheIndexWithoutReadingTheFilm() {
        val file = Reader(withIndex(el(0x1941A469, attached("font.ttf", "font/ttf", ByteArray(70_000)), attached("cover.jpg", "image/jpeg", upright))))
        assertArrayEquals(upright, MatroskaCover.find(file::read))
        assertTrue("${file.bytes}", file.bytes < 64 * 1024 + upright.size + 3 * 4096 + 100)
    }

    @Test
    fun uprightCoverIsPreferred() {
        val file = Reader(withIndex(el(0x1941A469, attached("small_cover.jpg", "image/jpeg", other),
            attached("cover_land.jpg", "image/jpeg", other), attached("Cover.jpg", "image/jpeg", upright))))
        assertArrayEquals(upright, MatroskaCover.find(file::read))
    }

    @Test
    fun attachmentsBeforeTheFilmNeedNoIndex() {
        val file = Reader(head + el(0x18538067, el(0x1941A469, attached("poster.png", "", upright)), film))
        assertArrayEquals(upright, MatroskaCover.find(file::read))
    }

    @Test
    fun indexThatGoesOnElsewhereIsFollowed() {
        val first = el(0x114D9B74, seek(0x114D9B74, 0)).size.toLong()
        val second = el(0x114D9B74, seek(0x1941A469, 0)).size
        val index = el(0x114D9B74, seek(0x114D9B74, first + film.size))
        val rest = el(0x114D9B74, seek(0x1941A469, first + film.size + second))
        val file = Reader(head + el(0x18538067, index, film, rest, el(0x1941A469, attached("cover.jpg", "image/jpeg", upright))))
        assertArrayEquals(upright, MatroskaCover.find(file::read))
    }

    @Test
    fun noPictureOrDamageGivesNothing() {
        assertNull(MatroskaCover.find(Reader(withIndex(el(0x1941A469, attached("a.ttf", "font/ttf", other))))::read))
        assertNull(MatroskaCover.find(Reader(head + el(0x18538067, film))::read))
        assertNull(MatroskaCover.find(Reader("no film".toByteArray())::read))
        assertNull(MatroskaCover.find(Reader(ByteArray(0))::read))
        val whole = withIndex(el(0x1941A469, attached("cover.jpg", "image/jpeg", upright)))
        assertNull(MatroskaCover.find(Reader(whole.copyOf(whole.size - 10))::read))
        for (cut in 0..200) MatroskaCover.find(Reader(whole.copyOf(cut))::read)
    }

    @Test
    fun wildSizesAndPlacesEndTheSearch() {
        val far = el(0x114D9B74, seek(0x1941A469, Long.MAX_VALUE))
        assertNull(MatroskaCover.find(Reader(head + el(0x18538067, far, film))::read))
        val huge = id(0x465C) + byteArrayOf(1, 0x7F, -1, -1, -1, -1, -1, -2)
        assertNull(MatroskaCover.find(Reader(head + el(0x18538067, el(0x1941A469, el(0x61A7, el(0x466E, "cover.jpg".toByteArray()), huge))))::read))
        val many = Array(200) { attached("$it.ttf", "font/ttf", other) } + attached("cover.jpg", "image/jpeg", upright)
        assertNull(MatroskaCover.find(Reader(withIndex(el(0x1941A469, *many)))::read))
    }

    @Test
    fun addressBesideAFilmIsWrittenAsItIs() {
        assertEquals("smb://nas/films/Мой фильм #2 [100%].jpg",
            com.teleteh.xplayer2.data.network.SmbClient.beside("smb://nas/films/Film.mkv", "Мой фильм #2 [100%].jpg"))
    }

    private fun pick(film: String, vararg names: String) =
        PictureBeside.pick(film, listOf(film, *names)) { it.endsWith(".mkv") }

    @Test
    fun pictureNamedAfterTheFilmComesFirst() {
        assertEquals("Film.JPG", pick("Film.mkv", "poster.jpg", "Film.JPG", "Other.mkv"))
        assertEquals("film-poster.png", pick("Film.mkv", "film-poster.png", "folder.jpg"))
    }

    @Test
    fun picturesOfTheFolderCountOnlyForItsOnlyFilm() {
        assertEquals("folder.jpg", pick("Film.mkv", "folder.jpg", "Film.srt"))
        assertEquals("Poster.jpg", pick("Film.mkv", "folder.jpg", "Poster.jpg"))
        assertNull(pick("Film.mkv", "folder.jpg", "Second.mkv"))
        assertNull(pick("Film.mkv", "holiday.jpg"))
    }
}
