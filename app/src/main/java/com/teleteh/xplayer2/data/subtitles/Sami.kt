package com.teleteh.xplayer2.data.subtitles

/**
 * SAMI (.smi), the subtitle format common in Korea, which the player's decoders do not read. It is
 * turned into SubRip, one for each language the file holds.
 */
object Sami {
    /** [language] is a tag like "ko-KR", when the file says it; [name] is what the file calls it. */
    data class Track(val language: String?, val name: String?, val srt: String)

    private class Cue(val start: Long, val text: String)

    private const val NO_CLASS = ""

    /** The last line of a track has nothing after it to end it. */
    private const val LAST_MS = 5_000L

    private const val MOST_CUES = 20_000

    fun convert(sami: String): List<Track> {
        // The style sheet is above the body; a file without one is looked through at its start.
        val classes = classes(sami.take(bodyStart(sami).takeIf { it > 0 } ?: 8192))
        val body = COMMENT.replace(sami.substring(bodyStart(sami)), "")

        val cues = LinkedHashMap<String, MutableList<Cue>>()
        var total = 0
        val syncs = SYNC.findAll(body).toList()
        for ((i, sync) in syncs.withIndex()) {
            val start = sync.groupValues[1].toLongOrNull() ?: continue
            val block = body.substring(sync.range.last + 1, syncs.getOrNull(i + 1)?.range?.first ?: body.length)
            for ((name, html) in paragraphs(block)) {
                if (++total > MOST_CUES) break
                cues.getOrPut(name) { mutableListOf() }.add(Cue(start, text(html)))
            }
        }
        return cues.entries.mapNotNull { (name, list) ->
            val srt = srt(list)
            if (srt.isEmpty()) return@mapNotNull null
            val known = classes[name.lowercase()]
            Track(known?.first ?: languageByName(name), known?.second, srt)
        }
    }

    private fun bodyStart(sami: String): Int =
        sami.indexOf("<body", ignoreCase = true).coerceAtLeast(0)

    /** The parts of one SYNC by their class. A SYNC without a P is one part of no class. */
    private fun paragraphs(block: String): List<Pair<String, String>> {
        val marks = PARAGRAPH.findAll(block).toList()
        if (marks.isEmpty()) return listOf(NO_CLASS to block)
        return marks.mapIndexed { i, mark ->
            val name = CLASS.find(mark.value)?.groupValues?.get(1).orEmpty()
            val end = marks.getOrNull(i + 1)?.range?.first ?: block.length
            name.uppercase() to block.substring(mark.range.last + 1, end)
        }
    }

    /** The class rules of the style sheet: class -> language and name. */
    private fun classes(head: String): Map<String, Pair<String?, String?>> =
        RULE.findAll(head).mapNotNull { rule ->
            val body = rule.groupValues[2]
            val language = LANG.find(body)?.groupValues?.get(1)
            val name = NAME.find(body)?.groupValues?.get(1)?.trim()?.ifEmpty { null }
            if (language == null && name == null) null
            else rule.groupValues[1].lowercase() to (language to name)
        }.toMap()

    private fun languageByName(name: String): String? {
        val start = name.uppercase()
        return when {
            start.startsWith("KR") || start.startsWith("KO") -> "ko"
            start.startsWith("EN") -> "en"
            start.startsWith("JP") || start.startsWith("JA") -> "ja"
            start.startsWith("CN") || start.startsWith("ZH") -> "zh"
            start.startsWith("RU") -> "ru"
            else -> null
        }
    }

    /** The text of a part: the line breaks and the few styles SubRip knows are kept. */
    private fun text(html: String): String {
        val lines = BREAK.replace(html.replace('\r', ' ').replace('\n', ' '), "\n")
        val kept = TAG.replace(lines) { tag ->
            val closing = tag.groupValues[1] == "/"
            when (tag.groupValues[2].lowercase()) {
                "i", "b", "u" -> (if (closing) "</" else "<") + tag.groupValues[2].lowercase() + ">"
                "font" -> if (closing) "</font>" else colour(tag.value)
                else -> ""
            }
        }
        return kept.split('\n')
            .map { SPACES.replace(it.replace("&nbsp;", " ", ignoreCase = true).replace("&nbsp", " ", ignoreCase = true), " ").trim() }
            .filter { TAG.replace(it, "").isNotBlank() }
            .joinToString("\n")
    }

    private fun colour(tag: String): String {
        val value = COLOR.find(tag)?.groupValues?.get(1) ?: return "<font>"
        val colour = if (value.length == 6 && value.all { it.lowercaseChar() in "0123456789abcdef" }) "#$value" else value
        return "<font color=\"$colour\">"
    }

    private fun srt(cues: List<Cue>): String {
        // Some files are written out of order.
        val sorted = cues.sortedBy { it.start }
        val out = StringBuilder()
        var number = 0
        for ((i, cue) in sorted.withIndex()) {
            if (cue.text.isEmpty()) continue
            val next = (i + 1 until sorted.size).firstOrNull { sorted[it].start > cue.start }
            val end = next?.let { sorted[it].start } ?: (cue.start + LAST_MS)
            out.append(++number).append('\n')
                .append(time(cue.start)).append(" --> ").append(time(end)).append('\n')
                .append(cue.text).append("\n\n")
        }
        return out.toString()
    }

    private fun time(ms: Long): String = String.format(
        java.util.Locale.ROOT, "%02d:%02d:%02d,%03d",
        ms / 3_600_000, ms / 60_000 % 60, ms / 1000 % 60, ms % 1000
    )

    private val COMMENT = Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL)
    private val SYNC = Regex("<sync[^>]*?\\bstart\\s*=\\s*[\"']?\\s*(\\d+)[^>]*>", RegexOption.IGNORE_CASE)
    private val PARAGRAPH = Regex("<p(\\s[^>]*)?>", RegexOption.IGNORE_CASE)
    private val CLASS = Regex("\\bclass\\s*=\\s*[\"']?([\\w-]+)", RegexOption.IGNORE_CASE)
    private val RULE = Regex("\\.([\\w-]+)\\s*\\{([^}]*)\\}")
    private val LANG = Regex("\\blang\\s*:\\s*([A-Za-z]{2,3}(?:-[A-Za-z0-9]+)*)", RegexOption.IGNORE_CASE)
    private val NAME = Regex("\\bname\\s*:\\s*([^;}]+)", RegexOption.IGNORE_CASE)
    private val BREAK = Regex("<\\s*br\\s*/?\\s*>", RegexOption.IGNORE_CASE)
    private val TAG = Regex("<\\s*(/?)\\s*([A-Za-z][A-Za-z0-9]*)[^<>]*>")
    private val COLOR = Regex("\\bcolor\\s*=\\s*[\"']?(#?[A-Za-z0-9]+)", RegexOption.IGNORE_CASE)
    private val SPACES = Regex("[ \\t\\u00A0]+")
}
