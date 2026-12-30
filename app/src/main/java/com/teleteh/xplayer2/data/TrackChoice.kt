package com.teleteh.xplayer2.data

import org.json.JSONObject

/**
 * An audio or subtitle track the viewer picked by hand, as it is kept with the film. It is known
 * by what the file says about it: the number alone would mean another track as soon as the film
 * comes in another quality or its tracks are listed in another order.
 */
data class TrackChoice(
    val language: String?,
    val label: String?,
    val mime: String?,
    val channels: Int,
    /** Its place in the menu. */
    val index: Int,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        language?.let { put("lang", it) }
        label?.let { put("label", it) }
        mime?.let { put("mime", it) }
        put("channels", channels)
        put("index", index)
    }

    /** The place in [tracks] of the track that was picked, or of its nearest kin; null for none. */
    fun findIn(tracks: List<TrackChoice>): Int? {
        if (mime == OFF.mime) return null
        val spoken = tracks.filter { same(it.language, language) }
        val named = spoken.filter { same(it.label, label) }
        val candidates = when {
            // Nothing is said about it: only the same place among such tracks can be the same one.
            blank(language) && blank(label) -> named.filter { it.index == index }
            named.isNotEmpty() -> named
            // A name in no known language, and nobody has it.
            blank(language) -> emptyList()
            // That dub is not here, but its language is.
            else -> spoken
        }
        return candidates.maxWithOrNull(
            compareBy<TrackChoice> { it.mime == mime }
                .thenBy { it.channels == channels }
                // The place says something only among tracks of the name that was picked.
                .thenBy { named.isNotEmpty() && it.index == index }
                .thenByDescending { it.index }
        )?.index
    }

    companion object {
        /** The user turned subtitles off for this film: no track, whatever it has. */
        val OFF = TrackChoice(language = null, label = null, mime = "off", channels = -1, index = -1)

        fun fromJson(json: JSONObject?): TrackChoice? = json?.let {
            TrackChoice(
                language = it.optString("lang", "").ifBlank { null },
                label = it.optString("label", "").ifBlank { null },
                mime = it.optString("mime", "").ifBlank { null },
                channels = it.optInt("channels", -1),
                index = it.optInt("index", -1),
            )
        }

        fun parse(text: String?): TrackChoice? = text?.let { runCatching { fromJson(JSONObject(it)) }.getOrNull() }

        private fun blank(text: String?) = text.isNullOrBlank()

        private fun same(a: String?, b: String?) =
            a?.trim().orEmpty().equals(b?.trim().orEmpty(), ignoreCase = true)
    }
}
