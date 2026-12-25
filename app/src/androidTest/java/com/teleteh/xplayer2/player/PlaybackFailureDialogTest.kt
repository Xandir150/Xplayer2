package com.teleteh.xplayer2.player

import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import androidx.lifecycle.Lifecycle
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.RootMatchers.isDialog
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.teleteh.xplayer2.R
import com.teleteh.xplayer2.data.RecentStore
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@UnstableApi
@RunWith(AndroidJUnit4::class)
class PlaybackFailureDialogTest {
    @get:Rule val noGlasses = GlassesBench(null)

    @Test fun missingLocalFileOffersReselectionAndStopEvenAfterBackgrounding() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val uri = Uri.fromFile(File(context.cacheDir, "missing-${SystemClock.uptimeMillis()}.mp4"))
        val intent = Intent(context, PlayerActivity::class.java).apply {
            setDataAndType(uri, "video/mp4")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            ActivityScenario.launch<PlayerActivity>(intent).use { scenario ->
                var failed = false
                val deadline = SystemClock.uptimeMillis() + 10_000
                while (!failed && SystemClock.uptimeMillis() < deadline) {
                    scenario.onActivity { failed = it.playbackFailure?.cause == PlaybackFailure.FILE }
                    if (!failed) SystemClock.sleep(50)
                }
                assertTrue("Expected Media3 to report the missing file", failed)
                onDialog(R.string.file_unavailable).check(matches(isDisplayed()))
                scenario.moveToState(Lifecycle.State.CREATED)
                scenario.moveToState(Lifecycle.State.RESUMED)
                onDialog(R.string.playback_choose_file).check(matches(isDisplayed()))
                onDialog(R.string.stop).check(matches(isDisplayed()))
            }
        } finally {
            RecentStore(context).delete(uri.toString())
        }
    }

    /** In the dialog only: right after a return the window behind it may be the first one found, and it never gets the focus. */
    private fun onDialog(text: Int) = onView(withText(text)).inRoot(isDialog())
}
