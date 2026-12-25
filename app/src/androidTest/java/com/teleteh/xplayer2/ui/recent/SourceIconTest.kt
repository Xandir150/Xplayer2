package com.teleteh.xplayer2.ui.recent

import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.view.ContextThemeWrapper
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.core.graphics.drawable.toBitmap
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.teleteh.xplayer2.R
import com.teleteh.xplayer2.data.RecentEntry
import com.teleteh.xplayer2.data.SourceType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SourceIconTest {

    private fun pixels(picture: Drawable): Bitmap = picture.toBitmap(48, 48)

    private fun film(uri: String, stored: SourceType? = null) =
        RecentEntry(uri, "Film", 0, 0, 0, sourceType = stored)

    @Test fun everyAddressHasItsSource() {
        for ((uri, source) in mapOf(
            "https://vk.com/video-1_2" to SourceType.VK,
            "https://m.vk.com/video-1_2" to SourceType.VK,
            "https://live.vkvideo.ru/video-1_2" to SourceType.VK,
            "https://ok.ru/video/12" to SourceType.OK,
            "https://m.ok.ru/video/12" to SourceType.OK,
            "https://book.ru/film.mp4" to SourceType.NETWORK,
            "https://notvk.com/film.mp4" to SourceType.NETWORK,
            "https://disk.yandex.ru/d/K/a.mp4" to SourceType.YANDEX,
            "https://yadi.sk/i/abc" to SourceType.YANDEX,
            "https://cloud.mail.ru/public/aaa/bbb" to SourceType.MAILRU,
            "https://www.youtube.com/watch?v=aqz-KE-bpKQ" to SourceType.YOUTUBE,
            "https://youtu.be/aqz-KE-bpKQ" to SourceType.YOUTUBE,
            "https://youtube.com.example.org/a.mp4" to SourceType.NETWORK,
            "smb://nas/films/a.mkv" to SourceType.NETWORK,
            "http://192.168.1.2:8200/MediaItems/1.mkv" to SourceType.NETWORK,
            "content://media/external/video/1" to SourceType.LOCAL,
            "moved:1:https://youtu.be/aqz-KE-bpKQ" to SourceType.UNKNOWN,
        )) assertEquals(uri, source, film(uri).source)
    }

    /** Earlier versions kept a YouTube film as one from the network. */
    @Test fun whatIsSavedStaysExceptForYouTube() {
        assertEquals(SourceType.YOUTUBE, film("https://youtu.be/aqz-KE-bpKQ", SourceType.NETWORK).source)
        assertEquals(SourceType.NETWORK, film("http://host/a.mkv", SourceType.NETWORK).source)
        assertEquals(SourceType.NETWORK, film("moved:1:http://host/a.mkv", SourceType.NETWORK).source)
        assertEquals(SourceType.VK, film("https://host/a.mp4", SourceType.VK).source)
    }

    @Test fun onlyTheServicesOwnIconsAreLogos() {
        assertTrue(SourceIcon.isLogo(R.drawable.ic_source_mailru))
        assertEquals(
            setOf(SourceIcon.VK, SourceIcon.OK, SourceIcon.YANDEX, SourceIcon.MAILRU),
            SourceIcon.entries.filter { it.isLogo }.toSet(),
        )
    }

    @Test fun theCardsShowAndNameTheSource() = InstrumentationRegistry.getInstrumentation().runOnMainSync {
        val context = ContextThemeWrapper(ApplicationProvider.getApplicationContext(), R.style.Theme_XPlayer2)
        val adapter = RecentAdapter({}, {})
        adapter.submitList(listOf(film("https://vk.com/video-1_2"), film("https://youtu.be/aqz-KE-bpKQ")))
        val expected = listOf("VK" to R.drawable.ic_source_vk, "YouTube" to R.drawable.ic_source_youtube)
        for ((position, look) in expected.withIndex()) {
            val (name, picture) = look
            val card = adapter.createViewHolder(FrameLayout(context), adapter.getItemViewType(position))
            adapter.bindViewHolder(card, position)
            val icon = (card as RecyclerView.ViewHolder).itemView.findViewById<ImageView>(R.id.ivSourceIcon)
            assertEquals(name, icon.contentDescription)
            assertTrue(name, pixels(icon.drawable).sameAs(pixels(context.getDrawable(picture)!!)))
        }
    }
}
