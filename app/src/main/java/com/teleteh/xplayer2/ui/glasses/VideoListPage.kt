package com.teleteh.xplayer2.ui.glasses

import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.RecyclerView
import coil3.transition.CrossfadeDrawable
import com.teleteh.xplayer2.R
import com.teleteh.xplayer2.player.MenuMirrorPresentation.Row

/** The screens on activity_vk_club (videos of a VK group, folders of a cloud) in the glasses. */
internal class VideoListPage(private val activity: AppCompatActivity) : HeadMenu.Page {
    override val title: CharSequence get() = activity.supportActionBar?.title ?: ""

    override fun content(): View? = activity.findViewById(R.id.foldBrowser)

    /** The videos and "Try again". The search needs a keyboard, and the author's page a browser. */
    override fun offers(control: View): Boolean = control.parent is RecyclerView || control.id == R.id.btnRetry

    override fun row(control: View): Row {
        fun text(id: Int) = control.findViewById<TextView>(id)?.text?.toString()
        val title = text(R.id.tvTitle) ?: text(R.id.tvName) ?: return Row(HeadMenu.labelOf(control))
        val frame = control.findViewById<ImageView>(R.id.ivThumb)
        val picture = (frame ?: control.findViewById(R.id.ivIcon))?.drawable
        return Row(
            title,
            text(R.id.tvDuration) ?: text(R.id.tvSub),
            picture = if (picture is CrossfadeDrawable) picture.end else picture,
            wide = frame != null,
        )
    }

    override fun note(): CharSequence? = when {
        activity.findViewById<View>(R.id.progress).isShown -> activity.getString(R.string.head_menu_loading)
        else -> activity.findViewById<TextView>(R.id.tvEmpty).takeIf { it.isShown }?.text
    }
}
