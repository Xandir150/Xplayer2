package com.teleteh.xplayer2.data.depth

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class DepthModelUpdateTest {
    @get:Rule val folder = TemporaryFolder()

    private val old = byteArrayOf(1, 2, 3, 4)
    private val sameSize = byteArrayOf(4, 3, 2, 1)

    /** A server with one file, and what the app remembers about it. */
    private inner class Server(var file: ByteArray?) {
        var statesHash = true
        var reachable = true
        var downloads = 0
        var broken = false
        var rejected: String? = null
        var fetched: String? = null
        var served: ByteArray? = null
        var now = 1_000L
        val target: File = folder.newFile("model.tflite").apply { writeBytes(old) }

        fun update() = DepthModelUpdate(
            target = target,
            publishedSha256 = { if (reachable && statesHash) sha256Of(file!!) else null },
            remoteLength = { if (reachable) file!!.size.toLong() else -1L },
            download = { into ->
                downloads++
                val bytes = served ?: file
                if (bytes != null) into.writeBytes(bytes)
                bytes != null
            },
            loads = { !broken },
            rejected = { rejected },
            reject = { rejected = it },
            fetched = { fetched },
            remember = { fetched = it },
            now = { now },
        ).run()

        fun leftovers() = target.parentFile!!.list()!!.filter { it.endsWith(".part") }
    }

    private fun sha256Of(bytes: ByteArray): String =
        sha256(folder.newFile().apply { writeBytes(bytes) })

    @Test fun aNewModelOfTheSameSizeReplacesTheOld() {
        val server = Server(sameSize)
        assertEquals(DepthModelUpdate.Result.Updated, server.update())
        assertArrayEquals(sameSize, server.target.readBytes())
        assertEquals(emptyList<String>(), server.leftovers())
    }

    @Test fun theSameModelIsNotDownloadedAgain() {
        val server = Server(old)
        assertEquals(DepthModelUpdate.Result.UpToDate, server.update())
        assertEquals(0, server.downloads)
    }

    @Test fun withoutAPublishedHashTheSizeDecides() {
        val same = Server(sameSize).apply { statesHash = false }
        assertEquals(DepthModelUpdate.Result.UpToDate, same.update())
        assertEquals(0, same.downloads)
    }

    @Test fun withoutAPublishedHashAnotherSizeIsDownloaded() {
        val server = Server(byteArrayOf(9, 9, 9, 9, 9)).apply { statesHash = false }
        assertEquals(DepthModelUpdate.Result.Updated, server.update())
        assertEquals(5L, server.target.length())
    }

    @Test fun anUnreachableServerIsToBeAskedAgain() {
        val server = Server(sameSize).apply { reachable = false }
        assertEquals(DepthModelUpdate.Result.Unreachable, server.update())
        assertEquals(0, server.downloads)
        assertArrayEquals(old, server.target.readBytes())
    }

    @Test fun aFailedDownloadKeepsTheOldModel() {
        val server = Server(sameSize)
        val result = DepthModelUpdate(
            target = server.target,
            publishedSha256 = { sha256Of(sameSize) },
            remoteLength = { 4L },
            download = { into -> into.writeBytes(byteArrayOf(4)); false },
            loads = { true },
            rejected = { null },
            reject = {},
            fetched = { null },
            remember = {},
        ).run()
        assertEquals(DepthModelUpdate.Result.Failed, result)
        assertArrayEquals(old, server.target.readBytes())
        assertEquals(emptyList<String>(), server.leftovers())
    }

    private val day = 24L * 60 * 60 * 1000

    @Test fun aNewModelTheServerWasLateWithIsFetchedADayLater() {
        val server = Server(sameSize).apply { served = byteArrayOf(7, 7, 7, 7) }
        assertEquals(DepthModelUpdate.Result.Updated, server.update())
        server.served = null
        server.now += day - 1
        assertEquals(DepthModelUpdate.Result.UpToDate, server.update())
        assertEquals(1, server.downloads)
        server.now += 1
        assertEquals(DepthModelUpdate.Result.Updated, server.update())
        assertArrayEquals(sameSize, server.target.readBytes())
    }

    @Test fun theSameOtherFileADayLaterWaitsAnotherDay() {
        val server = Server(sameSize).apply { served = byteArrayOf(7, 7, 7, 7) }
        server.update()
        server.now += day
        server.update()
        assertEquals(DepthModelUpdate.Result.UpToDate, server.update())
        assertEquals(2, server.downloads)
    }

    @Test fun aBrokenOtherFileADayLaterAlsoWaitsAnotherDay() {
        val server = Server(sameSize).apply { served = byteArrayOf(7, 7, 7, 7) }
        server.update()
        server.now += day
        server.served = byteArrayOf(8, 8, 8, 8)
        server.broken = true
        server.update()
        assertEquals(DepthModelUpdate.Result.UpToDate, server.update())
        assertEquals(2, server.downloads)
    }

    @Test fun aMemoryWithoutATimeIsCheckedOnceMore() {
        // As the released app wrote it.
        val server = Server(sameSize).apply { served = old }
        server.fetched = "${sha256Of(sameSize)} ${sha256Of(old)}"
        server.update()
        assertEquals(DepthModelUpdate.Result.UpToDate, server.update())
        assertEquals(1, server.downloads)
    }

    @Test fun aFileOtherThanTheAnnouncedOneIsUsedAndNotFetchedAgain() {
        val other = byteArrayOf(7, 7, 7, 7)
        val server = Server(sameSize).apply { served = other }
        assertEquals(DepthModelUpdate.Result.Updated, server.update())
        assertArrayEquals(other, server.target.readBytes())
        assertEquals(DepthModelUpdate.Result.UpToDate, server.update())
        assertEquals(1, server.downloads)
    }

    @Test fun goingBackToAnEarlierModelIsFetchedAfterAMixUp() {
        val server = Server(sameSize).apply { served = byteArrayOf(7, 7, 7, 7) }
        server.update()
        // The cache was filled again by another path, then the announced model is the same.
        server.target.writeBytes(old)
        server.served = null
        assertEquals(DepthModelUpdate.Result.Updated, server.update())
        assertArrayEquals(sameSize, server.target.readBytes())
    }

    @Test fun theOldFileServedAgainIsNotTakenForTheAnnouncedOne() {
        val server = Server(sameSize).apply { served = old }
        assertEquals(DepthModelUpdate.Result.Failed, server.update())
        server.served = null
        // Not at the next start: the large file is not fetched again for a day.
        assertEquals(DepthModelUpdate.Result.UpToDate, server.update())
        assertEquals(1, server.downloads)
        server.now += 24L * 60 * 60 * 1000
        assertEquals(DepthModelUpdate.Result.Updated, server.update())
        assertArrayEquals(sameSize, server.target.readBytes())
    }

    @Test fun anUnannouncedFileThatDoesNotLoadIsNotRemembered() {
        val server = Server(sameSize).apply { served = byteArrayOf(7, 7, 7, 7); broken = true }
        assertEquals(DepthModelUpdate.Result.Failed, server.update())
        assertNull(server.rejected)
        assertArrayEquals(old, server.target.readBytes())
        assertEquals(emptyList<String>(), server.leftovers())
    }

    @Test fun withoutAModelABrokenOtherFileIsNotFetchedAtEachStart() {
        val server = Server(sameSize).apply { target.delete(); served = byteArrayOf(7, 7, 7, 7); broken = true }
        assertEquals(DepthModelUpdate.Result.Failed, server.update())
        assertEquals(DepthModelUpdate.Result.Failed, server.update())
        assertEquals(1, server.downloads)
    }

    @Test fun theCachedModelStaysReadableUntilTheReplacementLoads() {
        val server = Server(sameSize)
        val result = DepthModelUpdate(
            target = server.target,
            publishedSha256 = { sha256Of(sameSize) },
            remoteLength = { error("a known hash needs no second request") },
            download = { into ->
                assertArrayEquals(old, server.target.readBytes())
                into.writeBytes(sameSize)
                true
            },
            loads = {
                assertArrayEquals(old, server.target.readBytes())
                assertArrayEquals(sameSize, it.readBytes())
                true
            },
            rejected = { null },
            reject = {},
            fetched = { null },
            remember = {},
        ).run()
        assertEquals(DepthModelUpdate.Result.Updated, result)
        assertArrayEquals(sameSize, server.target.readBytes())
        assertEquals(emptyList<String>(), server.leftovers())
    }

    @Test fun aModelThatDoesNotLoadKeepsTheOldOneAndIsNotFetchedTwice() {
        val server = Server(sameSize).apply { broken = true }
        assertEquals(DepthModelUpdate.Result.Rejected, server.update())
        assertEquals(DepthModelUpdate.Result.Rejected, server.update())
        assertEquals(1, server.downloads)
        assertArrayEquals(old, server.target.readBytes())
        assertEquals(emptyList<String>(), server.leftovers())
    }

    @Test fun theNextPublishedModelIsFetchedAfterABrokenOne() {
        val server = Server(sameSize).apply { broken = true }
        server.update()
        server.broken = false
        server.file = byteArrayOf(5, 5, 5, 5)
        assertEquals(DepthModelUpdate.Result.Updated, server.update())
    }

    @Test fun theFirstCopyIsFetchedAndRemembersAModelThatDoesNotLoad() {
        val server = Server(sameSize).apply { broken = true }
        server.target.delete()
        assertEquals(DepthModelUpdate.Result.Rejected, server.update())
        assertEquals(DepthModelUpdate.Result.Rejected, server.update())
        assertEquals(1, server.downloads)
        assertFalse(server.target.exists())

        server.file = byteArrayOf(5, 5, 5, 5)
        server.broken = false
        assertEquals(DepthModelUpdate.Result.Updated, server.update())
    }

    @Test fun aBrokenModelStaysRememberedWhenTheHashCannotBeRead() {
        val server = Server(byteArrayOf(9, 9, 9, 9, 9)).apply { broken = true }
        server.update()
        server.statesHash = false
        assertEquals(DepthModelUpdate.Result.Rejected, server.update())
        server.statesHash = true
        assertEquals(DepthModelUpdate.Result.Rejected, server.update())
        assertEquals(1, server.downloads)
    }

    @Test fun aTransferThatThrowsLeavesTheOldModelAndNoLeftovers() {
        val server = Server(sameSize)
        val thrown = runCatching {
            DepthModelUpdate(
                target = server.target,
                publishedSha256 = { sha256Of(sameSize) },
                remoteLength = { 4L },
                download = { into -> into.writeBytes(byteArrayOf(4)); throw IOException("reset") },
                loads = { true },
                rejected = { null },
                reject = {},
                fetched = { null },
                remember = {},
            ).run()
        }
        assertTrue(thrown.exceptionOrNull() is IOException)
        assertArrayEquals(old, server.target.readBytes())
        assertEquals(emptyList<String>(), server.leftovers())
    }

    @Test fun readsTheHashOfTheAssetWithThatName() {
        val hex = "ab".repeat(32)
        val json = """{"assets":[{"name":"other","digest":"sha256:${"cd".repeat(32)}"},
            {"name":"model.tflite","digest":"sha256:$hex"}]}"""
        assertEquals(hex, publishedSha256(json, "model.tflite"))
    }

    @Test fun anAnswerWithoutAUsableHashGivesNone() {
        assertNull(publishedSha256("""{"message":"API rate limit exceeded"}""", "m"))
        assertNull(publishedSha256("<html>", "m"))
        assertNull(publishedSha256("""{"assets":[{"name":"m","digest":null}]}""", "m"))
        assertNull(publishedSha256("""{"assets":[{"name":"m","digest":"md5:abc"}]}""", "m"))
        assertNull(publishedSha256("""{"assets":[{"name":"m","digest":"sha256:abc"}]}""", "m"))
        assertFalse(publishedSha256("""{"assets":[]}""", "m") != null)
    }
}
