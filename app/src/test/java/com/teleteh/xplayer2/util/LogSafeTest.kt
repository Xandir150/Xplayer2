package com.teleteh.xplayer2.util

import org.junit.Assert.assertEquals
import org.junit.Test

class LogSafeTest {
    @Test fun onlyServiceSurvivesCredentialsSubdomainPathQueryAndFragment() {
        assertEquals("ok.ru", redactUrl("https://user:SECRET@SECRET.ok.ru/video/SECRET?sig=SECRET#SECRET"))
        assertEquals("cloud.mail.ru", redactUrl("https://cloud.mail.ru/public/SECRET/file"))
        assertEquals("disk.yandex.ru", redactUrl("https://disk.yandex.ru/d/SECRET"))
        assertEquals("vk.com", redactUrl("https://M.VK.COM/videoSECRET"))
    }

    @Test fun noFallbackToRawInputOrUnknownHosts() {
        assertEquals("unknown", redactUrl("smb://user:SECRET@nas/share/SECRET.mkv"))
        assertEquals("unknown", redactUrl("https://SECRETok.ru/video/1"))
        assertEquals("unknown", redactUrl("https://ok.ru.SECRET.example/"))
        assertEquals("unknown", redactUrl("not a URL: SECRET"))
        assertEquals("unknown", redactUrl(null as String?))
    }
}
