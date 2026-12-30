package com.teleteh.xplayer2.data.depth

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream

/**
 * Publish the first complete model without touching any previous cache until it is usable.
 * A successful transfer is required before asking for release metadata, using the same network
 * permission for both requests. Missing metadata retains the existing compatibility fallback.
 */
internal fun publishFirstDepthModel(
    target: File,
    allowMetered: Boolean,
    transfer: (File, Boolean) -> Boolean,
    publishedSha256: (Boolean) -> String?,
    loads: (File) -> Boolean,
    checkCancelled: () -> Unit,
): Boolean {
    val tmp = File(target.parentFile, target.name + ".part")
    try {
        checkCancelled()
        val complete = transfer(tmp, allowMetered)
        checkCancelled()
        if (!complete) return false
        val published = publishedSha256(allowMetered)
        checkCancelled()
        if (published != null) {
            val downloaded = sha256(tmp)
            checkCancelled()
            if (downloaded != published) return false
        }
        val loadable = loads(tmp)
        checkCancelled()
        if (!loadable) return false
        return tmp.renameTo(target)
    } finally {
        tmp.delete()
    }
}

internal const val MODEL_METADATA_MAX_BYTES = 1024 * 1024
internal const val MODEL_METADATA_TIMEOUT_NS = 10_000_000_000L
internal const val MODEL_METADATA_READ_TIMEOUT_MS = 5_000

/**
 * Metadata is optional, but must not consume unbounded memory or hold the model lock indefinitely.
 * The caller sets a socket timeout as well: the elapsed deadline is checked between reads, so an
 * in-flight read can overrun it by at most one read timeout. No bytes are written to disk.
 */
internal fun readModelMetadata(
    input: InputStream,
    expectedLength: Long,
    startedAtNs: Long,
    nowNs: () -> Long = System::nanoTime,
    checkCancelled: () -> Unit = {},
): String? {
    checkCancelled()
    if (expectedLength > MODEL_METADATA_MAX_BYTES) return null
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(8 * 1024)
    return try {
        while (true) {
            checkCancelled()
            if (nowNs() - startedAtNs >= MODEL_METADATA_TIMEOUT_NS) return null
            // At the limit read only one byte, to distinguish exact length from overflow.
            val count = input.read(buffer, 0, minOf(buffer.size, MODEL_METADATA_MAX_BYTES - output.size() + 1))
            checkCancelled()
            if (nowNs() - startedAtNs >= MODEL_METADATA_TIMEOUT_NS) return null
            if (count < 0) break
            if (count > MODEL_METADATA_MAX_BYTES - output.size()) return null
            output.write(buffer, 0, count)
        }
        if (expectedLength >= 0 && output.size().toLong() != expectedLength) null
        else output.toString(Charsets.UTF_8.name())
    } catch (_: IOException) {
        checkCancelled()
        null
    }
}
