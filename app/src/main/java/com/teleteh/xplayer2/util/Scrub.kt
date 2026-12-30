package com.teleteh.xplayer2.util

/**
 * Takes file names, paths and addresses out of the words of errors before they are reported. It
 * errs on the side of removing: from the first path on a line, the rest of the line goes.
 */
object Scrub {
    private const val GONE = "…"

    /** Where a path or an address starts. A path of the app or the system itself says nothing about the user. */
    private val FROM_HERE = Regex(
        """[a-zA-Z][a-zA-Z0-9+.\-]*://|\b(?:content|file|smb):|(?<![\w.])/(?:storage|sdcard|mnt|data/user|data/data|data/media|document|tree)\b|\\\\"""
    )

    /** A bare file name may have spaces, so the whole line goes. */
    private val FILE_NAME = Regex(
        """\.(?:mkv|mp4|m4v|mov|avi|ts|m2ts|mts|webm|flv|wmv|mpg|mpeg|3gp|iso|m3u8|mpd|mp3|m4a|flac|vob|ogv|ogm|ogg|wav|m3u|rmvb|srt|ass|ssa|vtt|sub|smi|sami)\b""",
        RegexOption.IGNORE_CASE
    )
    private val HOST = listOf(
        // A certificate that does not fit: the name, and on the same line or the next the names it has.
        Regex("""(?<=Hostname )\S+(?= not )"""),
        Regex("""(?<=\b(?:DN|subjectAltNames): ).*"""),
        Regex("""(?<=host )"[^"]*""""),
        Regex("""(?<=connect to )\S+"""),
        Regex("""[\w\-.]*/(?:\d{1,3}\.){3}\d{1,3}(?::\d+)?"""),
        Regex("""\b(?:\d{1,3}\.){3}\d{1,3}(?::\d+)?\b"""),
        Regex("""\[?(?:[0-9a-fA-F]{1,4}:){4,}[0-9a-fA-F:]*\]?(?:%\w+)?"""),
        // The short form, with "::" for the zeros.
        Regex("""(?<!\w)(?:[0-9a-fA-F]{1,4}:)+:(?:[0-9a-fA-F]{1,4}(?::[0-9a-fA-F]{1,4})*)?(?:%\w+)?(?!\w|:\w)"""),
    )
    private val ERRNO = Regex("""\bE[A-Z]{2,}\b""")

    fun text(text: String): String = text.split('\n').joinToString("\n", transform = ::line)

    private fun line(line: String): String {
        // The kind of the failure is kept from the part that goes.
        val cut = FROM_HERE.find(line)?.range?.first
        var out = if (cut == null) line else {
            val errno = ERRNO.find(line, cut)?.value
            line.substring(0, cut) + GONE + (errno?.let { " $it" } ?: "")
        }
        if (FILE_NAME.containsMatchIn(out)) return GONE
        for (host in HOST) out = host.replace(out, GONE)
        return out
    }

    /**
     * [error] itself where its words name nothing, else a copy with the same traces and clean words.
     * The copy says in its message what kind the original was.
     */
    fun throwable(error: Throwable): Throwable {
        val chain = generateSequence(error) { it.cause }.take(MAX_CAUSES).toList().distinct()
        if (chain.all { e -> e.message.let { it == null || text(it) == it } }) return error
        var cause: Throwable? = null
        for (e in chain.asReversed()) {
            val words = e.message?.let(::text)
            cause = Scrubbed(if (words == null) e.javaClass.name else "${e.javaClass.name}: $words", cause)
                .also { it.stackTrace = e.stackTrace }
        }
        return cause!!
    }

    private const val MAX_CAUSES = 8

    class Scrubbed(message: String, cause: Throwable?) : RuntimeException(message, cause)

    /** Crash reports go out with clean words. Called once, after Crashlytics has set its handler. */
    fun guardCrashReports() {
        val next = Thread.getDefaultUncaughtExceptionHandler() ?: return
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            // Nothing may stop the report itself.
            val clean = try { throwable(error) } catch (_: Throwable) { error }
            next.uncaughtException(thread, clean)
        }
    }
}
