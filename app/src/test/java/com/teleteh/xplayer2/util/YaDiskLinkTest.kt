package com.teleteh.xplayer2.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class YaDiskLinkTest {

    private val share = "https://disk.yandex.ru/d/_tj5jTusnb0CEQ"

    @Test fun aLinkToAShareIsKeptAsItIs() {
        for (url in listOf(
            share, "$share/", "$share?uid=1", "https://yadi.sk/i/abc", "https://yadi.sk/d/abc",
            "https://disk.yandex.ru/i/abc/anything", "https://disk.yandex.ru/public/?hash=K%3A/a.mp4",
        )) assertEquals(YaDiskLink(url, null), YaDiskLink.parse(url))
    }

    @Test fun aLinkIntoAShareIsTheShareAndThePath() {
        assertEquals(YaDiskLink(share, "/Videos/lec07.mp4"), YaDiskLink.parse("$share/Videos/lec07.mp4"))
        assertEquals(YaDiskLink(share, "/Videos"), YaDiskLink.parse("$share/Videos/?source=share#top"))
        assertEquals(
            YaDiskLink(share, "/Мой фильм + 100%.mkv"),
            YaDiskLink.parse("$share/%D0%9C%D0%BE%D0%B9%20%D1%84%D0%B8%D0%BB%D1%8C%D0%BC%20+%20100%25.mkv"),
        )
    }

    @Test fun aPathThatIsNotEncodedIsTakenAsItIs() {
        assertEquals(YaDiskLink(share, "/100%.mkv"), YaDiskLink.parse("$share/100%.mkv"))
        assertEquals(YaDiskLink(share, "/Мой фильм.mkv"), YaDiskLink.parse("$share/Мой фильм.mkv"))
    }

    @Test fun theAddressOfAFileLeadsBackToIt() {
        for (path in listOf("/a.mp4", "/Мой фильм + 100%.mkv", "/one/two #3?/x&y=z;[1].mp4", "/a%20b.mp4")) {
            val url = YaDiskLink.toFile(share, path)!!
            assertEquals(url, YaDiskLink(share, path), YaDiskLink.parse(url))
        }
        assertEquals("$share/Videos/a%20b%2Bc.mp4", YaDiskLink.toFile(share, "/Videos/a b+c.mp4"))
    }

    /** The history must know the film again, whichever way its folder was opened. */
    @Test fun theAddressIsTheSameFromEveryLinkToTheShare() {
        for (link in listOf(share, "$share/", "$share?uid=1", "$share/Videos", "$share/Videos?x#y")) {
            assertEquals("$share/Videos/a.mp4", YaDiskLink.toFile(link, "/Videos/a.mp4"))
        }
    }

    @Test fun aLinkFromTheBrowserIsKeptAsTheFolderWouldKeepIt() {
        val kept = YaDiskLink.toFile(share, "/Фильм (2020)!.mkv")
        for (link in listOf("$share/Фильм (2020)!.mkv", "$share/%D0%A4%D0%B8%D0%BB%D1%8C%D0%BC%20(2020)!.mkv?uid=1", kept!!)) {
            assertEquals(kept, YaDiskLink.lasting(link))
        }
        for (link in listOf("https://yadi.sk/i/abc", "https://disk.yandex.ru/i/abc?uid=1")) assertEquals(link, YaDiskLink.lasting(link))
    }

    @Test fun whatIsNoFolderHasNoAddressesOfFiles() {
        assertNull(YaDiskLink.toFile("https://yadi.sk/i/abc", "/a.mp4"))
        assertNull(YaDiskLink.toFile("https://disk.yandex.ru/public/?hash=K", "/a.mp4"))
        assertNull(YaDiskLink.toFile(share, "/"))
        assertNull(YaDiskLink.toFile(share, ""))
    }
}
