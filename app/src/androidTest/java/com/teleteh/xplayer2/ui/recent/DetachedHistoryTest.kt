package com.teleteh.xplayer2.ui.recent

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.teleteh.xplayer2.data.RecentEntry
import org.junit.Test
import org.junit.runner.RunWith

/** A click can reach a page that has already left the screen: it must do nothing. */
@RunWith(AndroidJUnit4::class)
class DetachedHistoryTest {
    private val film = RecentEntry("file:///sdcard/film.mp4", "Film", 0L, 0L, 0L)

    @Test fun aLateClickOnAFilmDoesNothing() = onMain { RecentFragment().openRecent(film) }

    @Test fun aLateLongPressDoesNothing() = onMain { RecentFragment().confirmRemoveFilm(film) {} }

    private fun onMain(action: () -> Unit) {
        var thrown: Throwable? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            thrown = runCatching(action).exceptionOrNull()
        }
        thrown?.let { throw it }
    }
}
