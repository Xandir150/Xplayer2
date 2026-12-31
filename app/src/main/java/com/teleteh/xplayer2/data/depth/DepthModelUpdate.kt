package com.teleteh.xplayer2.data.depth

import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * Decides if the published depth model differs from the cached one (or there is none), and
 * replaces it.
 *
 * GitHub states a SHA-256 for every release asset, so publishing a model needs no second file
 * and no app release. That hash only says that another file is there: it is no integrity check,
 * and no model is refused because of it. The size says it when the hash cannot be read.
 * The cached model stays until a complete new one that loads is there.
 */
internal class DepthModelUpdate(
    private val target: File,
    /** SHA-256 (lower-case hex) of the published file, or null when it cannot be read. */
    private val publishedSha256: () -> String?,
    /** Length of the published file, or -1 when unknown. Asked only without a hash. */
    private val remoteLength: () -> Long,
    /** Writes the whole published file into the given file. False for an incomplete one. */
    private val download: (File) -> Boolean,
    /** True when the app can run this file. A throw means it could not be tried. */
    private val loads: (File) -> Boolean,
    /** "hash length" of the published file that did not load, so it is not fetched on every start. */
    private val rejected: () -> String?,
    private val reject: (String) -> Unit,
    /** "announced-hash file-hash time" of the last file that was not the announced one. */
    private val fetched: () -> String?,
    private val remember: (String) -> Unit,
    private val now: () -> Long = System::currentTimeMillis,
) {
    enum class Result {
        UpToDate,
        Updated,

        /** The published model does not load. Nothing to do until another one is published. */
        Rejected,

        /** The transfer or the new file failed. The next process tries again. */
        Failed,

        /** The server did not answer and nothing was transferred. Worth another try soon. */
        Unreachable,
    }

    private companion object {
        const val ASK_AGAIN_MS = 24L * 60 * 60 * 1000
    }

    fun run(): Result {
        val published = publishedSha256()
        var cached: String? = null
        if (published != null) {
            if (target.exists()) {
                cached = sha256(target)
                if (published == cached) return Result.UpToDate
            }
            // This file, or the lack of one, has been met with this announced hash before.
            val memory = fetched()?.split(' ')
            if (memory != null && memory.take(2) == listOf(published, cached.toString())) {
                // The server may have caught up since: asked again a day later, not for good.
                val age = memory.getOrNull(2)?.toLongOrNull()?.let { now() - it }
                if (age != null && age in 0 until ASK_AGAIN_MS) {
                    return if (cached != null) Result.UpToDate else Result.Failed
                }
            }
            if (rejected()?.startsWith("$published ") == true) return Result.Rejected
        } else {
            val length = remoteLength()
            if (length <= 0) return Result.Unreachable
            if (DepthModelManager.isTooLarge(length)) return Result.Failed
            if (length == target.length()) return Result.UpToDate
            // The hash cannot be read this time: the length stands for the file.
            if (rejected()?.endsWith(" $length") == true) return Result.Rejected
        }

        // Not the ".part" file of a first download: the two must never write into one file.
        val tmp = File(target.parentFile, target.name + ".update.part")
        try {
            if (!download(tmp)) return Result.Failed
            val downloaded = sha256(tmp)
            val announced = published == null || published == downloaded
            // Whatever the server hands out that is no use, it is asked for again a day later, not at each start:
            // the file is large.
            val waitAnotherDay = { remember("$published $cached ${now()}") }
            // The server still hands out the old file: nothing to take over, ask again later.
            if (!announced && downloaded == cached) {
                waitAnotherDay()
                return Result.Failed
            }
            if (!loads(tmp)) {
                // Another file than the announced one may be the server's mix-up: ask again later.
                if (!announced) {
                    waitAnotherDay()
                    return Result.Failed
                }
                reject("$downloaded ${tmp.length()}")
                return Result.Rejected
            }
            // One step over the old file: there is no moment without a model.
            if (!tmp.renameTo(target)) return Result.Failed
            // It is used all the same, and not fetched again for a day.
            if (!announced) remember("$published $downloaded ${now()}")
            return Result.Updated
        } finally {
            tmp.delete()
        }
    }
}

internal fun sha256(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
}

private val SHA256_DIGEST = Regex("sha256:([0-9a-f]{64})")

/** The SHA-256 that a GitHub release description (REST API) states for [filename]. */
internal fun publishedSha256(releaseJson: String, filename: String): String? = runCatching {
    val assets = JSONObject(releaseJson).getJSONArray("assets")
    (0 until assets.length())
        .map { assets.getJSONObject(it) }
        .firstOrNull { it.getString("name") == filename }
        ?.let { SHA256_DIGEST.matchEntire(it.optString("digest"))?.groupValues?.get(1) }
}.getOrNull()
