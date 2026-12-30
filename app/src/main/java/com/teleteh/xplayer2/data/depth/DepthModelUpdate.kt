package com.teleteh.xplayer2.data.depth

import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * Decides if the published depth model differs from the cached one (or there is none), and
 * replaces it.
 *
 * GitHub states a SHA-256 for every release asset, so publishing a model needs no second file
 * and no app release. When available, that digest must match the transferred file before
 * attempting to load it. When no digest is available, the existing size-based fallback applies.
 * The cached model stays until a complete, acceptable new one that loads is there.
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

    fun run(): Result {
        val published = publishedSha256()
        if (published != null) {
            if (target.exists() && published == sha256(target)) return Result.UpToDate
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
            // A publication can briefly be inconsistent across the API and asset endpoint.
            // Leave the last usable file in place and let the normal retry policy check again.
            if (published != null && published != downloaded) return Result.Failed
            if (!loads(tmp)) {
                reject("$downloaded ${tmp.length()}")
                return Result.Rejected
            }
            // One step over the old file: there is no moment without a model.
            if (!tmp.renameTo(target)) return Result.Failed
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
