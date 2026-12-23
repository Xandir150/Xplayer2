package com.teleteh.xplayer2.data

/** The cover attached to a Matroska file (`cover.jpg` and the like). */
internal object MatroskaCover {
    private const val SEEK_HEAD = 0x114D9B74L
    private const val SEEK = 0x4DBBL
    private const val SEEK_ID = 0x53ABL
    private const val SEEK_POSITION = 0x53ACL
    private const val ATTACHMENTS = 0x1941A469L
    private const val ATTACHED_FILE = 0x61A7L
    private const val FILE_NAME = 0x466EL
    private const val MIME = 0x4660L
    private const val DATA = 0x465CL

    private const val HEAD_BYTES = 64 * 1024
    private const val ENTRY_BYTES = 4 * 1024
    /** A film with fonts for its subtitles carries dozens of attachments. */
    private const val MAX_ENTRIES = 64
    const val MAX_COVER_BYTES = 8 * 1024 * 1024

    private class Entry(val name: String, val mime: String, val at: Long, val size: Int)

    /**
     * The picture's bytes, or null. [read] gives up to so many bytes from a place in the file, fewer
     * at its end, null when it cannot. Only the index, the attachments' headers and the picture
     * itself are read.
     */
    fun find(read: (Long, Int) -> ByteArray?): ByteArray? {
        val head = read(0, HEAD_BYTES) ?: return null
        val first = Ebml.element(head, 0) ?: return null
        if (first.id != Ebml.HEAD || first.size < 0 || first.next >= head.size) return null
        val segment = Ebml.element(head, first.next.toInt()) ?: return null
        if (segment.id != Ebml.SEGMENT) return null
        val at = attachmentsAt(head, segment.start, read) ?: return null
        val entries = entries(at, read)
        val best = entries.minByOrNull(::rank) ?: return null
        return read(best.at, best.size)?.takeIf { it.size == best.size }
    }

    /** Where the attachments are, by the index of the file or by meeting them on the way. */
    private fun attachmentsAt(head: ByteArray, start: Int, read: (Long, Int) -> ByteArray?): Long? {
        var at = start.toLong()
        var further: Long? = null
        while (at < head.size) {
            val e = Ebml.element(head, at.toInt()) ?: break
            when (e.id) {
                ATTACHMENTS -> return at
                Ebml.CLUSTER -> break
                SEEK_HEAD -> {
                    val places = places(head, e)
                    places[ATTACHMENTS]?.let { return start + it }
                    // The rest of a long index stands at the end of the file.
                    places[SEEK_HEAD]?.let { further = start + it }
                }
            }
            if (e.size < 0) break
            at = e.next
        }
        val place = further ?: return null
        val rest = read(place, HEAD_BYTES) ?: return null
        val index = Ebml.element(rest, 0)?.takeIf { it.id == SEEK_HEAD } ?: return null
        return places(rest, index)[ATTACHMENTS]?.let { start + it }
    }

    private fun places(b: ByteArray, index: Ebml.Element): Map<Long, Long> {
        val places = HashMap<Long, Long>()
        for (seek in children(b, index)) {
            if (seek.id != SEEK) continue
            var id = 0L
            var position = -1L
            for (part in children(b, seek)) {
                if (part.size !in 1..8 || part.next > b.size) continue
                val value = (part.start until part.next.toInt())
                    .fold(0L) { sum, i -> (sum shl 8) or (b[i].toLong() and 0xFF) }
                if (part.id == SEEK_ID) id = value
                if (part.id == SEEK_POSITION) position = value
            }
            if (position >= 0) places.putIfAbsent(id, position)
        }
        return places
    }

    private fun children(b: ByteArray, parent: Ebml.Element): Sequence<Ebml.Element> = sequence {
        val end = if (parent.size < 0) b.size.toLong() else minOf(parent.next, b.size.toLong())
        var at = parent.start.toLong()
        while (at < end) {
            val e = Ebml.element(b, at.toInt(), end.toInt()) ?: return@sequence
            yield(e)
            if (e.size < 0) return@sequence
            at = e.next
        }
    }

    private fun entries(attachments: Long, read: (Long, Int) -> ByteArray?): List<Entry> {
        val top = read(attachments, 16)?.let { Ebml.element(it, 0) } ?: return emptyList()
        if (top.id != ATTACHMENTS || top.size < 0) return emptyList()
        val found = mutableListOf<Entry>()
        var at = attachments + top.start
        val end = attachments + top.next
        repeat(MAX_ENTRIES) {
            if (at >= end) return found
            val b = read(at, ENTRY_BYTES) ?: return found
            val file = Ebml.element(b, 0) ?: return found
            if (file.size < 0) return found
            if (file.id == ATTACHED_FILE) {
                var name = ""
                var mime = ""
                for (part in children(b, file)) {
                    if (part.id == DATA) {
                        if (part.size in 1..MAX_COVER_BYTES && isPicture(name, mime)) {
                            val entry = Entry(name.lowercase(), mime, at + part.start, part.size.toInt())
                            found += entry
                            // Nothing after it can be better.
                            if (rank(entry) == 0) return found
                        }
                        break
                    }
                    if (part.size !in 1..1024 || part.next > b.size) continue
                    val text = String(b, part.start, part.size.toInt(), Charsets.UTF_8).trimEnd('\u0000')
                    if (part.id == FILE_NAME) name = text
                    if (part.id == MIME) mime = text
                }
            }
            at += file.next
        }
        return found
    }

    private fun isPicture(name: String, mime: String) = mime.startsWith("image/", ignoreCase = true) || isPictureName(name)

    /** Matroska's own names: `cover` for the upright one, `cover_land`, and the same with `small_`. */
    private fun rank(entry: Entry): Int = when {
        entry.name.startsWith("cover.") -> 0
        entry.name.startsWith("cover_land") -> 1
        entry.name.startsWith("small_") -> 4
        entry.name.contains("cover") || entry.name.contains("poster") -> 2
        else -> 3
    }
}

/** The picture that lies in the same folder as a film. */
internal object PictureBeside {
    private val AFTER_FILM_NAME = listOf("", "-poster", ".poster", "-cover", ".cover", "-fanart", "-thumb")
    private val FOR_THE_FOLDER = listOf("poster", "cover", "folder", "movie", "fanart")

    /**
     * Its name among [names], the files of the folder. One called after the film comes first. One
     * for the whole folder counts only where [film] is alone: among many films it is of none of them.
     */
    fun pick(film: String, names: List<String>, isFilm: (String) -> Boolean): String? {
        val pictures = names.filter(::isPictureName).groupBy { it.substringBeforeLast('.').lowercase() }
        val base = film.substringBeforeLast('.').lowercase()
        AFTER_FILM_NAME.firstNotNullOfOrNull { pictures[base + it] }?.let { return it.first() }
        if (names.count(isFilm) != 1) return null
        return FOR_THE_FOLDER.firstNotNullOfOrNull { pictures[it] }?.first()
    }
}

private val PICTURES = setOf("jpg", "jpeg", "png", "webp")

private fun isPictureName(name: String) = name.substringAfterLast('.', "").lowercase() in PICTURES
