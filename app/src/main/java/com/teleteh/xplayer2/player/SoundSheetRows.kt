package com.teleteh.xplayer2.player

/**
 * What one opening of a sound sheet shows. The sheet stands on the bottom edge, so a row that
 * comes or goes moves every control above it, or below it, under the finger: a second tap then
 * lands on something else, such as a volume boost. So the rows are settled when the sheet opens.
 */
internal class SoundSheetRows {

    data class Tracks(val list: List<Pair<String, Int>>, val checked: Int)

    data class Surround(
        val spatial: Boolean, val spatialActive: Boolean,
        val subwoofer: Boolean, val subwooferActive: Boolean,
    )

    private var tracks = Tracks(emptyList(), 0)
    private var opened: Pair<Boolean, Boolean>? = null

    /**
     * The player lists no tracks, or has none selected, for a moment while the sound is set up
     * anew, and an output that goes can take a track with it: the list and its mark stay. Only a
     * sheet opened before the tracks were listed takes them when they come. Another film closes
     * the sheet.
     *
     * @param now "Auto" and the tracks, as label and index
     * @param selected the index in force, -1 for none
     */
    fun tracks(now: List<Pair<String, Int>>, selected: Int): Tracks {
        // "Auto" alone: the tracks are not listed yet.
        val list = if (tracks.list.size > 1 && now.size != tracks.list.size) tracks.list else now
        // The index counts in the player's list, which can differ from the one kept: go by name.
        val name = if (selected >= 0) now.firstOrNull { it.second == selected }?.first else null
        val found = list.indexOfFirst { it.first == name }
        val checked = if (found >= 0) found else tracks.checked
        return Tracks(list, checked).also { tracks = it }
    }

    /**
     * A row that was there at the opening only turns active or inactive afterwards.
     *
     * @param canSwitchSpatial the phone can spatialise this film here
     * @param surroundHere a surround film with no receiver to take it
     * @param canAddSubwoofer it is made stereo here, so the subwoofer channel can be added
     */
    fun surround(canSwitchSpatial: Boolean, surroundHere: Boolean, canAddSubwoofer: Boolean): Surround {
        val (spatial, subwoofer) = opened
            ?: (canSwitchSpatial to surroundHere).also { opened = it }
        return Surround(spatial, canSwitchSpatial, subwoofer, canAddSubwoofer)
    }
}
