package com.teleteh.xplayer2.player

import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.widget.CompoundButton
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.teleteh.xplayer2.R
import com.teleteh.xplayer2.ui.Sbs3dDialog

/** Shows which picture each eye is given, with the switch of [StereoEyeSwap] under it. */
object StereoEyeSwapDialog {

    /** [onChange] is called after each change, with the dialog still open. */
    fun show(context: Context, onChange: () -> Unit): Dialog {
        val view = LayoutInflater.from(context).inflate(R.layout.dialog_swap_eyes, null)
        val left = view.findViewById<TextView>(R.id.tvLeftEyePicture)
        val right = view.findViewById<TextView>(R.id.tvRightEyePicture)
        val switch = view.findViewById<CompoundButton>(R.id.switchSwapEyes)

        fun draw(swapped: Boolean) {
            picture(left, ofLeft = !swapped)
            picture(right, ofLeft = swapped)
        }

        val swapped = StereoEyeSwap.isEnabled(context)
        switch.isChecked = swapped
        draw(swapped)
        switch.setOnCheckedChangeListener { _, on ->
            StereoEyeSwap.setEnabled(context, on)
            draw(on)
            onChange()
        }
        return Sbs3dDialog.builder(context)
            .setTitle(R.string.swap_eyes_title)
            .setView(view)
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    /** The colours of the toolbar's icon: the left picture is red, the right one blue. */
    private fun picture(view: TextView, ofLeft: Boolean) {
        view.setText(if (ofLeft) R.string.swap_eyes_left_picture else R.string.swap_eyes_right_picture)
        view.backgroundTintList = ColorStateList.valueOf(
            ContextCompat.getColor(view.context, if (ofLeft) R.color.swap_eyes_red else R.color.swap_eyes_blue)
        )
    }
}
