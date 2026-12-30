package com.teleteh.xplayer2.data

import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.charset.Charset

class TextCharsetTest {
    private fun check(text: String, charset: String, phone: String) =
        assertEquals(text, TextCharset.decode(text.toByteArray(Charset.forName(charset)), phone))

    private val russian = "Привет, это субтитры к фильму. Они написаны по-русски."
    private val korean = "안녕하세요. 이것은 영화의 자막입니다. 잘 보세요."
    private val japanese = "こんにちは。これは映画の字幕です。よろしくお願いします。"
    private val chinese = "你好，这是电影的字幕。我们在这里等你，时间还有很多。"
    private val taiwanese = "你好，這是電影的字幕。我們在這裡等你，時間還有很多。"

    @Test
    fun `utf is known whatever the phone speaks`() {
        check(russian, "UTF-8", "en-US")
        check(korean, "UTF-8", "ru-RU")
        assertEquals("Hi", TextCharset.decode(byteArrayOf(-17, -69, -65, 72, 105), "ru"))
        assertEquals("Hi", TextCharset.decode(byteArrayOf(-1, -2, 72, 0, 105, 0), "ru"))
        check("Plain English subtitle line, no mark at all.", "UTF-16LE", "en")
        check("Plain English subtitle line, no mark at all.", "UTF-16BE", "en")
    }

    @Test
    fun `cyrillic is told on a phone of another language`() = check(russian, "windows-1251", "en-US")

    @Test
    fun `korean is told on a phone of another language`() {
        check(korean, "x-windows-949", "en-US")
        check(korean, "x-windows-949", "ko-KR")
    }

    @Test
    fun `japanese is told in both of its pages`() {
        check(japanese, "windows-31j", "en-US")
        check(japanese, "EUC-JP", "en-US")
    }

    @Test
    fun `chinese is told in both of its pages`() {
        check(chinese, "GB18030", "en-US")
        check(taiwanese, "Big5", "zh-TW")
        check(taiwanese, "Big5", "en-US")
    }

    @Test
    fun `accents of latin follow the phone`() {
        check("Été à la plage, très joli. Ça va ?", "windows-1252", "fr-FR")
        check("Zażółć gęślą jaźń, to wszystko na dziś.", "windows-1250", "pl-PL")
        check("Été à la plage, très joli. Ça va ?", "windows-1252", "en-US")
    }
}
