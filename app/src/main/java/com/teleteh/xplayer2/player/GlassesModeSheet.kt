package com.teleteh.xplayer2.player

import android.app.Activity
import com.teleteh.xplayer2.R
import com.teleteh.xplayer2.ui.sheet.ChoiceSheet

/** One mode of the glasses as a sheet lists it. */
class GlassesModeChoice(val label: String, val checked: Boolean, val pick: () -> Unit)

/**
 * The modes of the glasses as rows of a sheet, or one row that leads to the dialog, for glasses
 * that switch themselves or need a permission first. [current] is the text of that row.
 */
internal fun ChoiceSheet.addGlassesModes(player: PlayerControls, host: Activity, current: String, onPick: () -> Unit) {
    val modes = player.glassesModeChoices(host)
    if (modes != null) {
        for (mode in modes) addChoice(mode.label, mode.checked) {
            onPick()
            mode.pick()
        }
    } else {
        addAction(current) {
            onPick()
            player.showGlassesMenu(host)
            current
        }
    }
}

/** The PC Link remote's sheet with the glasses' modes, one at a time. */
internal class GlassesModeSheet(
    private val activity: Activity,
    private val player: () -> PlayerControls?,
    private val onPick: () -> Unit,
    private val onShown: () -> Unit,
    private val onDismissed: () -> Unit,
) {
    private var sheet: ChoiceSheet? = null

    val isShown: Boolean get() = sheet != null

    fun show() {
        if (sheet != null) return
        val opened = ChoiceSheet(activity, activity.getString(R.string.glasses_mode_title))
        opened.content {
            val host = player() ?: return@content
            val current = host.glassesModeLabel() ?: return@content
            addGlassesModes(host, activity, current, onPick)
        }
        opened.setOnDismissListener {
            sheet = null
            onDismissed()
        }
        opened.leaveWhenIdle(IDLE_MS) { true }
        sheet = opened
        onShown()
        opened.show()
    }

    /** Takes a mode switched meanwhile into the rows. */
    fun refresh() {
        sheet?.refresh()
    }

    /** For an activity that is going away: nothing is told. */
    fun drop() {
        sheet?.run { setOnDismissListener(null); dismiss() }
        sheet = null
    }

    private companion object {
        const val IDLE_MS = 10_000L
    }
}
