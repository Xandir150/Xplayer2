package com.teleteh.xplayer2.data

import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/**
 * Guesses how bytes that do not say their encoding were written: subtitle files and the names on
 * an old file server. UTF is known for certain; an 8-bit or East Asian page is told by what the
 * text turns into, and by the language of the phone when the bytes can be read either way.
 */
object TextCharset {

    fun decode(bytes: ByteArray, language: String): String {
        bom(bytes)?.let { (charset, skip) -> return String(bytes, skip, bytes.size - skip, charset) }
        utf16WithoutMark(bytes)?.let { return String(bytes, it) }
        strict(bytes, Charsets.UTF_8)?.let { return it }
        return String(bytes, guess(bytes, language))
    }

    private fun bom(bytes: ByteArray): Pair<Charset, Int>? {
        fun at(i: Int) = if (i < bytes.size) bytes[i].toInt() and 0xFF else -1
        return when {
            at(0) == 0xEF && at(1) == 0xBB && at(2) == 0xBF -> Charsets.UTF_8 to 3
            at(0) == 0xFF && at(1) == 0xFE -> Charsets.UTF_16LE to 2
            at(0) == 0xFE && at(1) == 0xFF -> Charsets.UTF_16BE to 2
            else -> null
        }
    }

    /** Half of the bytes of mostly Latin text in UTF-16 are zeros, all on the same side. */
    private fun utf16WithoutMark(bytes: ByteArray): Charset? {
        val n = minOf(bytes.size, SAMPLE) / 2 * 2
        if (n < 8) return null
        var even = 0
        var odd = 0
        for (i in 0 until n) if (bytes[i] == 0.toByte()) if (i % 2 == 0) even++ else odd++
        return when {
            odd > n / 5 && even < n / 50 -> Charsets.UTF_16LE
            even > n / 5 && odd < n / 50 -> Charsets.UTF_16BE
            else -> null
        }
    }

    private fun strict(bytes: ByteArray, charset: Charset): String? = try {
        charset.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes)).toString()
    } catch (_: java.nio.charset.CharacterCodingException) {
        null
    }

    private fun guess(bytes: ByteArray, language: String): Charset {
        val sample = bytes.copyOf(minOf(bytes.size, SAMPLE))
        var high = 0
        var paired = 0
        var cyrillic = 0
        var small = 0
        for (i in sample.indices) {
            val b = sample[i].toInt() and 0xFF
            if (b < 0x80) continue
            high++
            if (i > 0 && sample[i - 1] < 0 || i + 1 < sample.size && sample[i + 1] < 0) paired++
            if (b >= 0xC0 || b == 0xA8 || b == 0xB8) cyrillic++
            if (b >= 0xE0) small++
        }
        // Cyrillic words are runs of letters, nearly all small; accents of Latin stand alone.
        val words = high > 0 && paired * 2 > high
        if (words && cyrillic * 20 > high * 19 && small * 2 > high) return named(CYRILLIC)
        if (words) eastAsian(sample, language)?.let { return it }
        return byLanguage(language)
    }

    private fun eastAsian(sample: ByteArray, language: String): Charset? {
        data class Way(val names: List<String>, val share: Double, val marks: (Char) -> Boolean)

        val ways = listOf(
            Way(KOREAN, 0.7) { it in '가'..'힣' },
            Way(JAPANESE, 0.25) { it in '぀'..'ヿ' },
            Way(JAPANESE_UNIX, 0.25) { it in '぀'..'ヿ' },
            Way(CHINESE, 0.12) { it in COMMON_SIMPLIFIED },
            Way(TRADITIONAL, 0.12) { it in COMMON_TRADITIONAL },
        )
        val fits = ways.mapNotNull { way ->
            val charset = way.names.firstNotNullOfOrNull { name -> runCatching { Charset.forName(name) }.getOrNull() }
                ?: return@mapNotNull null
            val text = String(sample, charset)
            var wide = 0
            var marked = 0
            var broken = 0
            for (c in text) {
                // Punctuation says nothing: it is shared by these pages.
                if (c.code < 0x80 || c in '　'..'〿' || c in '＀'..'／') continue
                wide++
                if (c == '�') broken++
                if (way.marks(c)) marked++
            }
            if (wide == 0 || broken * 50 > wide) return@mapNotNull null
            val share = marked.toDouble() / wide
            if (share < way.share) null else charset to share / way.share
        }
        // The language of the phone settles what two pages both read well.
        val own = byLanguage(language)
        return fits.firstOrNull { it.first == own }?.first ?: fits.maxByOrNull { it.second }?.first
    }

    private fun byLanguage(language: String): Charset = named(
        when (language.lowercase().substringBefore('-').substringBefore('_')) {
            "ru", "uk", "be", "bg", "sr", "mk", "kk", "ky", "tg", "mn" -> CYRILLIC
            "pl", "cs", "sk", "hu", "hr", "sl", "ro", "bs", "sq" -> listOf("windows-1250")
            "tr", "az" -> listOf("windows-1254")
            "el" -> listOf("windows-1253")
            "he", "iw" -> listOf("windows-1255")
            "ar", "fa", "ur" -> listOf("windows-1256")
            "lt", "lv", "et" -> listOf("windows-1257")
            "vi" -> listOf("windows-1258")
            "th" -> listOf("x-windows-874", "windows-874", "TIS-620")
            "ko" -> KOREAN
            "ja" -> JAPANESE
            "zh" -> if (traditional(language)) TRADITIONAL else CHINESE
            else -> listOf("windows-1252")
        }
    )

    private fun traditional(language: String): Boolean =
        listOf("tw", "hk", "mo", "hant").any { it in language.lowercase() }

    private fun named(names: List<String>): Charset =
        names.firstNotNullOfOrNull { runCatching { Charset.forName(it) }.getOrNull() } ?: Charsets.ISO_8859_1

    private const val SAMPLE = 64 * 1024

    private val CYRILLIC = listOf("windows-1251")

    // Each with the names Java and Android give it.
    private val KOREAN = listOf("x-windows-949", "windows-949", "EUC-KR")
    private val JAPANESE = listOf("windows-31j", "Shift_JIS")
    private val JAPANESE_UNIX = listOf("EUC-JP")
    private val CHINESE = listOf("GB18030", "GBK")
    private val TRADITIONAL = listOf("x-windows-950", "Big5")

    private const val COMMON_SIMPLIFIED =
        "的一是不了在人有我他这个们中来上大为和国地到以说时要就出会可也你对生能而子那得于着下自之年过发后作里用道行所然家种事成方多经么去法学如都同现当没动面起看定天分还进好小部其些主样理心她本前开但因只从想实"
    private const val COMMON_TRADITIONAL =
        "的一是不了在人有我他這個們中來上大為和國地到以說時要就出會可也你對生能而子那得於著下自之年過發後作裡用道行所然家種事成方多經麼去法學如都同現當沒動面起看定天分還進好小部其些主樣理心她本前開但因只從想實"
}
