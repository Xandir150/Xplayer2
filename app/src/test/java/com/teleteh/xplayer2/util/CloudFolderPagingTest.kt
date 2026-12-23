package com.teleteh.xplayer2.util

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A folder of which a later page failed must not look complete. */
class CloudFolderPagingTest {
    private fun files(from: Int, n: Int) = JSONArray().apply {
        for (i in from until from + n) put(JSONObject().put("type", "file").put("name", "$i.mp4"))
    }

    private fun ya(from: Int, n: Int, total: Int) = JSONObject().put("name", "Films")
        .put("_embedded", JSONObject().put("total", total).put("items", files(from, n)))

    private fun mail(from: Int, n: Int) = JSONObject().put("name", "Films").put("list", files(from, n))

    @Test fun yandexReadsAllPages() {
        val res = YaDiskApi.readFolder(ya(0, 200, 450)) { ya(it, minOf(200, 450 - it), 450) }
        assertEquals(450, res.entries.size)
        assertEquals("Films", res.folderName)
        assertFalse(res.truncated)
    }

    @Test fun yandexFlagsAFailedLaterPage() {
        for (bad in listOf(null, JSONObject())) {
            val res = YaDiskApi.readFolder(ya(0, 200, 450)) { if (it == 200) ya(it, 200, 450) else bad }
            assertEquals(400, res.entries.size)
            assertTrue(res.truncated)
        }
    }

    @Test fun mailReadsAllPages() {
        val res = MailCloudApi.readFolder(mail(0, 500)) { mail(it, 20) }
        assertEquals(520, res.entries.size)
        assertFalse(res.truncated)
    }

    @Test fun mailFlagsAFailedLaterPage() {
        for (bad in listOf(null, JSONObject())) {
            val res = MailCloudApi.readFolder(mail(0, 500)) { bad }
            assertEquals(500, res.entries.size)
            assertTrue(res.truncated)
        }
    }

    @Test
    fun theFilmsPictureIsTheLargeOneOfTheListsPreview() {
        assertEquals("https://host/p?uid=0&size=XL&crop=0", YaDiskApi.largePreview("https://host/p?uid=0&size=S&crop=0"))
        assertEquals("https://host/p", YaDiskApi.largePreview("https://host/p"))
    }
}
