package com.teleteh.xplayer2.data

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject

class RecentStore(context: Context) {
    private val app = context.applicationContext
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun getAll(): List<RecentEntry> = synchronized(LOCK) {
        val json = prefs.getString(KEY_ITEMS, "")?.trim().orEmpty()
        if (json.isEmpty()) return@synchronized emptyList()
        try {
            val arr = JSONArray(json)
            val raw = (0 until arr.length()).mapNotNull { idx ->
                arr.optJSONObject(idx)?.toEntry()
            }
            // No provider calls under LOCK. Use the decoded path until the UI resolves the name.
            raw.map { entry ->
                val title = entry.title
                if (title.isBlank() || title.startsWith("msf:") || title.startsWith("content:")) {
                    entry.copy(title = entry.uriObj().lastPathSegment ?: entry.uri)
                } else entry
            }.sortedByDescending { it.lastPlayedAt }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    /**
     * Stores display names the UI resolved off the main thread, so every other reader of the list
     * (the glasses menu rows) gets the real name instead of an opaque document ID.
     */
    fun saveTitles(titlesByUri: Map<String, String>) = synchronized(LOCK) {
        if (titlesByUri.isEmpty()) return@synchronized
        val current = getAll()
        val updated = current.map { e -> titlesByUri[e.uri]?.let { e.copy(title = it) } ?: e }
        if (updated == current) return@synchronized
        val arr = JSONArray()
        updated.forEach { arr.put(it.toJson()) }
        prefs.edit().putString(KEY_ITEMS, arr.toString()).apply()
    }

    fun upsert(newEntry: RecentEntry, maxItems: Int = 50) = synchronized(LOCK) {
        val current = getAll().toMutableList()
        val existingIdx = current.indexOfFirst { it.uri == newEntry.uri }
        if (existingIdx >= 0) current.removeAt(existingIdx)
        current.add(0, newEntry)
        // The oldest make room, and their pictures go with them.
        while (current.size > maxItems) PosterStore.delete(app, current.removeAt(current.lastIndex).uri)
        val arr = JSONArray()
        current.forEach { arr.put(it.toJson()) }
        prefs.edit().putString(KEY_ITEMS, arr.toString()).apply()
    }

    fun find(uri: String): RecentEntry? = getAll().firstOrNull { it.uri == uri }

    fun delete(uri: String) = synchronized(LOCK) {
        val current = getAll().toMutableList()
        val idx = current.indexOfFirst { it.uri == uri }
        if (idx >= 0) {
            current.removeAt(idx)
            val arr = JSONArray()
            current.forEach { arr.put(it.toJson()) }
            prefs.edit().putString(KEY_ITEMS, arr.toString()).apply()
        }
    }

    fun clear() = synchronized(LOCK) {
        prefs.edit().putString(KEY_ITEMS, JSONArray().toString()).apply()
    }

    private fun JSONObject.toEntry(): RecentEntry? = try {
        val uriStr = getString("uri")
        val storedSourceType = optString("sourceType", "").takeIf { it.isNotBlank() }
        val sourceType = storedSourceType?.let { 
            try { SourceType.valueOf(it) } catch (_: Throwable) { null }
        } ?: RecentEntry.detectSourceType(Uri.parse(uriStr))
        
        val duration = optLong("durationMs", 0L)
        val progress = PlaybackProgress.from(
            optLong("lastPositionMs", 0L), duration, optBoolean("completed", false)
        )
        RecentEntry(
            uri = uriStr,
            title = optString("title", ""),
            lastPositionMs = progress.resumeMs,
            completed = progress.completed,
            durationMs = duration,
            lastPlayedAt = optLong("lastPlayedAt", 0L),
            framePacking = if (has("framePacking") && !isNull("framePacking")) optInt("framePacking") else null,
            sbsShiftEnabled = if (has("sbsShiftEnabled") && !isNull("sbsShiftEnabled")) optBoolean("sbsShiftEnabled") else null,
            sourceType = sourceType,
            resizeMode = optInt("resizeMode", 0),
            stereoMode = optInt("stereoMode", -1),
            stereoAuto = optBoolean("stereoAuto", false),
            volumeBoostMb = savedBoost(optInt("boostMb", -1), optInt("volumeBoostMb", 0)),
            audioTrack = TrackChoice.fromJson(optJSONObject("audioTrack")),
            textTrack = TrackChoice.fromJson(optJSONObject("textTrack")),
        )
    } catch (_: Throwable) {
        null
    }

    private fun RecentEntry.toJson(): JSONObject = JSONObject().apply {
        put("uri", uri)
        put("title", title)
        put("lastPositionMs", lastPositionMs)
        put("completed", completed)
        put("durationMs", durationMs)
        put("lastPlayedAt", lastPlayedAt)
        if (framePacking != null) put("framePacking", framePacking)
        if (sbsShiftEnabled != null) put("sbsShiftEnabled", sbsShiftEnabled)
        if (sourceType != null) put("sourceType", sourceType.name)
        if (resizeMode != 0) put("resizeMode", resizeMode)
        if (stereoMode >= 0) put("stereoMode", stereoMode)
        if (stereoAuto) put("stereoAuto", true)
        if (volumeBoostMb > 0) put("boostMb", volumeBoostMb)
        audioTrack?.let { put("audioTrack", it.toJson()) }
        textTrack?.let { put("textTrack", it.toJson()) }
    }

    companion object {
        /**
         * The boost of a film. One saved [before] quiet films were raised by themselves had to do
         * all of that alone; on top of it the same number would be far too much.
         */
        internal fun savedBoost(now: Int, before: Int): Int = if (now >= 0) now else before.coerceAtMost(600)

        /**
         * One monitor for every instance: callers build a fresh RecentStore wherever they need one,
         * and the list is rewritten whole (read, change, write), so the player's progress save and
         * the Recent tab's refresh could otherwise interleave and drop an update.
         */
        private val LOCK = Any()
        private const val PREFS = "recent_store"
        private const val KEY_ITEMS = "items"
    }
}

