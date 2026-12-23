package com.teleteh.xplayer2.data

import java.net.URLDecoder

/**
 * A film's own name, for a link that says nothing: a DLNA server calls a film `24.mkv`.
 *
 * Android's metadata reader does not report the title of a Matroska file, so it is read here from
 * the first bytes: Segment > Info > Title. The bytes come from the network and are not trusted.
 */
internal object MatroskaTitle {

    /** @property more the title may still come in the bytes after the ones given. */
    data class Result(val title: String?, val more: Boolean)

    private const val INFO = 0x1549A966L
    private const val TITLE = 0x7BA9L
    private const val MAX_TITLE_BYTES = 2048L

    private val NOTHING = Result(null, more = false)
    private val CUT = Result(null, more = true)

    fun find(bytes: ByteArray, length: Int = bytes.size): Result {
        val end = length.coerceIn(0, bytes.size)
        val head = Ebml.element(bytes, 0, end) ?: return if (end < 4) CUT else NOTHING
        if (head.id != Ebml.HEAD || head.size < 0) return NOTHING
        var at = head.next
        while (true) {
            if (at >= end) return CUT
            val e = Ebml.element(bytes, at.toInt(), end) ?: return CUT
            when (e.id) {
                Ebml.SEGMENT, INFO -> at = e.start.toLong() // look inside
                TITLE -> {
                    if (e.size !in 1..MAX_TITLE_BYTES) return NOTHING
                    if (e.next > end) return CUT
                    val text = String(bytes, e.start, e.size.toInt(), Charsets.UTF_8).trimEnd('\u0000').trim()
                    return Result(text.takeIf { it.isNotEmpty() }, more = false)
                }
                Ebml.CLUSTER -> return NOTHING // the film itself: everything named comes before it
                else -> {
                    if (e.size < 0) return NOTHING
                    at = e.next
                }
            }
        }
    }
}

private val SITE = Regex("""(?i)(^|\s)(https?://|www\.)|^\S+\.(com|net|org|info|ru|to|me|cc|tv|io|biz|xyz)$""")
private val EMPTY_TITLES = setOf("untitled", "no title", "title", "video", "movie", "film")

/** A title tag worth showing: many files carry the address of the site they came from, or nothing. */
internal fun usefulTitle(tag: String?): String? {
    val t = tag?.replace(Regex("""\s+"""), " ")?.trim()?.take(512) ?: return null
    if (t.length < 2 || t.none { it.isLetterOrDigit() }) return null
    if (SITE.containsMatchIn(t) || t.lowercase() in EMPTY_TITLES) return null
    return t
}

/** The file name a server gives with a download, from its Content-Disposition header. */
internal fun fileNameFromDisposition(header: String?): String? {
    if (header == null) return null
    val extended = Regex("""(?i)filename\*\s*=\s*UTF-8''([^;]+)""").find(header)?.groupValues?.get(1)
        ?.let { encoded ->
            // URLDecoder is for forms: there "+" is a space, here it is a plus.
            runCatching { URLDecoder.decode(encoded.trim().trim('"').replace("+", "%2B"), "UTF-8") }.getOrNull()
        }
    val name = extended
        ?: Regex("""(?i)filename\s*=\s*"((?:[^"\\]|\\.)*)"""").find(header)?.groupValues?.get(1)
            ?.replace(Regex("""\\(.)"""), "$1")
        ?: Regex("""(?i)filename\s*=\s*([^;"]+)""").find(header)?.groupValues?.get(1)
    return name?.substringAfterLast('/')?.substringAfterLast('\\')
        ?.filterNot { it.isISOControl() }?.trim()?.take(512)?.takeIf { it.isNotEmpty() }
}
