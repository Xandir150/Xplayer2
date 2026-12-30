package com.teleteh.xplayer2.data.depth

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.net.SocketTimeoutException
import java.io.IOException
import java.util.concurrent.CancellationException

class DepthModelFirstDownloadTest {
    @get:Rule val folder = TemporaryFolder()

    private val old = byteArrayOf(1, 2, 3, 4)
    private val fresh = byteArrayOf(4, 3, 2, 1)

    private inner class Fixture(val consent: Boolean) {
        val target = File(folder.root, "model.tflite")
        val hash = sha256(folder.newFile().apply { writeBytes(fresh) })
        var expected: String? = hash
        var data = fresh
        var complete = true
        var loadable = true
        var cancelAfter: String? = null
        val calls = mutableListOf<String>()
        var loaded = 0

        fun publish() = publishFirstDepthModel(
            target = target,
            allowMetered = consent,
            transfer = { file, allowed ->
                assertEquals(consent, allowed)
                calls += "transfer"
                file.writeBytes(data)
                complete
            },
            publishedSha256 = { allowed ->
                assertEquals(consent, allowed)
                calls += "metadata"
                expected
            },
            loads = {
                calls += "load"
                loaded++
                assertArrayEquals(data, it.readBytes())
                loadable
            },
            checkCancelled = {
                if (cancelAfter != null && calls.lastOrNull() == cancelAfter) {
                    throw CancellationException("cancelled")
                }
            }
        )

        fun noPart() = assertFalse(File(target.parentFile, target.name + ".part").exists())
    }

    @Test fun aMatchingModelUsesTheSamePermissionForTransferAndMetadata() {
        for (consent in listOf(false, true)) {
            val f = Fixture(consent)
            assertTrue(f.publish())
            assertEquals(listOf("transfer", "metadata", "load"), f.calls)
            assertArrayEquals(fresh, f.target.readBytes())
            f.noPart()
            f.target.delete()
        }
    }

    @Test fun aKnownMismatchNeverReachesTheLoaderOrTheTarget() {
        for (consent in listOf(false, true)) {
            val f = Fixture(consent).apply { data = old }
            assertFalse(f.publish())
            assertEquals(listOf("transfer", "metadata"), f.calls)
            assertEquals(0, f.loaded)
            assertFalse(f.target.exists())
            f.noPart()
        }
    }

    @Test fun anIncompleteTransferNeverMakesTheMetadataRequest() {
        val f = Fixture(false).apply { complete = false }
        assertFalse(f.publish())
        assertEquals(listOf("transfer"), f.calls)
        assertFalse(f.target.exists())
        f.noPart()
    }

    @Test fun unavailableMetadataRetainsTheCompatibilityFallback() {
        val f = Fixture(true).apply { expected = null }
        assertTrue(f.publish())
        assertEquals(listOf("transfer", "metadata", "load"), f.calls)
        assertArrayEquals(fresh, f.target.readBytes())
        f.noPart()
    }

    @Test fun anInvalidModelStillFailsWithNoMetadata() {
        val f = Fixture(false).apply { expected = null; loadable = false }
        assertFalse(f.publish())
        assertEquals(listOf("transfer", "metadata", "load"), f.calls)
        assertFalse(f.target.exists())
        f.noPart()
    }

    @Test fun cancellationAfterTransferMetadataOrLoadingDoesNotPublish() {
        for (step in listOf("transfer", "metadata", "load")) {
            val f = Fixture(false).apply { cancelAfter = step }
            assertTrue(runCatching { f.publish() }.exceptionOrNull() is CancellationException)
            assertFalse(f.target.exists())
            f.noPart()
        }
    }

    @Test fun thePriorFileRemainsDuringTransferAndValidation() {
        val target = File(folder.root, "model.tflite").apply { writeBytes(old) }
        val digest = sha256(folder.newFile().apply { writeBytes(fresh) })
        val ok = publishFirstDepthModel(
            target, false,
            transfer = { tmp, _ ->
                assertArrayEquals(old, target.readBytes())
                tmp.writeBytes(fresh)
                true
            },
            publishedSha256 = {
                assertArrayEquals(old, target.readBytes())
                digest
            },
            loads = {
                assertArrayEquals(old, target.readBytes())
                assertArrayEquals(fresh, it.readBytes())
                true
            },
            checkCancelled = {}
        )
        assertTrue(ok)
        assertArrayEquals(fresh, target.readBytes())
        assertFalse(File(target.parentFile, target.name + ".part").exists())
    }

    @Test fun anExceptionCleansPartAndLeavesPriorFile() {
        val target = File(folder.root, "model.tflite").apply { writeBytes(old) }
        val thrown = runCatching {
            publishFirstDepthModel(
                target, false,
                transfer = { tmp, _ -> tmp.writeBytes(fresh); throw IOException("interrupted") },
                publishedSha256 = { error("metadata should not run") },
                loads = { error("loader should not run") },
                checkCancelled = {}
            )
        }
        assertTrue(thrown.exceptionOrNull() is IOException)
        assertArrayEquals(old, target.readBytes())
        assertFalse(File(target.parentFile, target.name + ".part").exists())
    }

    @Test fun metadataRejectsAnnouncedOrStreamedOversizeWithoutReadingTheRest() {
        val over = MODEL_METADATA_MAX_BYTES + 1
        var readBytes = 0
        val endless = object : InputStream() {
            override fun read(): Int = error("bulk only")
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                readBytes += len
                return len
            }
        }
        assertNull(readModelMetadata(endless, over.toLong(), 0, nowNs = { 0 }))
        assertEquals(0, readBytes)
        assertNull(readModelMetadata(endless, -1, 0, nowNs = { 0 }))
        assertEquals(over, readBytes)
    }

    @Test fun validChunkedMetadataAndExactLimitAreReadButIncompleteIsUnavailable() {
        val hex = "ab".repeat(32)
        val json = """{"assets":[{"name":"model.tflite","digest":"sha256:$hex"}]}"""
        val bytes = json.toByteArray()
        val chunked = object : ByteArrayInputStream(bytes) {
            override fun read(b: ByteArray, off: Int, len: Int) = super.read(b, off, minOf(len, 3))
        }
        assertEquals(hex, publishedSha256(readModelMetadata(chunked, -1, 0, nowNs = { 0 })!!, "model.tflite"))
        assertNull(readModelMetadata(ByteArrayInputStream(bytes), bytes.size + 1L, 0, nowNs = { 0 }))
        val max = ByteArray(MODEL_METADATA_MAX_BYTES) { ' '.code.toByte() }
        assertEquals(max.size, readModelMetadata(ByteArrayInputStream(max), max.size.toLong(), 0, nowNs = { 0 })!!.length)
    }

    @Test fun slowChunksCannotKeepExtendingTheElapsedDeadline() {
        var time = 0L
        var reads = 0
        val slow = object : InputStream() {
            override fun read(): Int = error("bulk only")
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                reads++
                time += 3_000_000_000L
                return 1
            }
        }
        assertNull(readModelMetadata(slow, -1, 0, nowNs = { time }))
        assertEquals(4, reads)
        assertEquals(12_000_000_000L, time)
    }

    @Test fun socketTimeoutMakesMetadataUnavailable() {
        val timeout = object : InputStream() {
            override fun read(): Int = throw SocketTimeoutException("read timeout")
        }
        assertNull(readModelMetadata(timeout, -1, 0, nowNs = { 0 }))
    }

    @Test fun metadataCancellationAfterAChunkPropagatesAndCleansPartInBothConsentModes() {
        for (consent in listOf(false, true)) {
            val f = Fixture(consent)
            var cancelled = false
            var reads = 0
            val target = f.target
            val result = runCatching {
                publishFirstDepthModel(
                    target, consent,
                    transfer = { tmp, allowed ->
                        assertEquals(consent, allowed)
                        tmp.writeBytes(fresh)
                        true
                    },
                    publishedSha256 = { allowed ->
                        assertEquals(consent, allowed)
                        val stream = object : InputStream() {
                            override fun read(): Int = error("bulk only")
                            override fun read(b: ByteArray, off: Int, len: Int): Int {
                                reads++
                                cancelled = true
                                return 1
                            }
                        }
                        readModelMetadata(stream, -1, 0, nowNs = { 0 }) {
                            if (cancelled) throw CancellationException("cancelled")
                        }
                    },
                    loads = { error("cancelled metadata must not load") },
                    checkCancelled = { if (cancelled) throw CancellationException("cancelled") }
                )
            }
            assertTrue(result.exceptionOrNull() is CancellationException)
            assertEquals(1, reads)
            assertFalse(target.exists())
            f.noPart()
        }
    }

}
