package com.teleteh.xplayer2.player

/**
 * Which audio language a film should start in when it carries more than one.
 *
 * The app's own language comes first — set per app or inherited from the phone — because that is
 * the language the viewer chose to be spoken to in; the phone's other languages follow in the
 * order the viewer ranked them, as fallbacks for a film that has no track in the first.
 *
 * It is only a preference. A track picked by hand from the audio menu overrides it, and a film
 * whose tracks carry no language tag gives the selector nothing to match, so it plays its default
 * track as before.
 */
object PreferredAudio {

    /**
     * [localeTags] are BCP-47 tags in preference order (`tr-TR`, `en-US`, …). Returns the bare
     * language codes, in the same order, without repeats — region does not matter for which
     * dub to play, and the selector matches on language alone.
     */
    fun languages(localeTags: List<String>): Array<String> =
        localeTags
            .map { it.substringBefore('-').substringBefore('_').lowercase() }
            .filter { it.isNotEmpty() && it != "und" }
            .distinct()
            .toTypedArray()
}
