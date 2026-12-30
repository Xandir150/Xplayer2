package com.teleteh.xplayer2.data

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** An opaque document ID may be all we could save before the provider replied. */
internal fun needsDisplayName(title: String?, lastSegment: String?): Boolean =
    title.isNullOrBlank() || title == lastSegment || title.startsWith("msf:") || title.startsWith("content:")

/**
 * Whether to look for a title inside the file. The name of a file on a drive is what its owner
 * called it; a link often ends in "24.mkv", but may carry a real name too.
 */
internal fun needsTagTitle(scheme: String?, lastSegment: String?): Boolean = when (scheme?.lowercase()) {
    "smb", "ftp", "file" -> false
    else -> lastSegment.orEmpty().substringBeforeLast('.').split(Regex("[^\\p{L}]+")).count { it.length >= 3 } < 2
}

internal suspend fun ContentResolver.displayName(uri: Uri): String? {
    if (uri.scheme != ContentResolver.SCHEME_CONTENT) return null
    return withContext(Dispatchers.IO) {
        try {
            query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && cursor.moveToFirst()) cursor.getString(idx)?.takeIf { it.isNotBlank() }
                else null
            }
        } catch (_: Exception) {
            null // Provider offline or grant expired. Keep the immediate fallback.
        }
    }
}

/** A late result must also be rejected when the same URI was reopened. */
internal class TitleProbe(private val generation: Long, private val uri: String) {
    fun matches(currentGeneration: Long, currentUri: String?) =
        generation == currentGeneration && uri == currentUri
}
