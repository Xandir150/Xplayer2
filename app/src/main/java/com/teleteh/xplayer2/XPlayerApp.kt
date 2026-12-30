package com.teleteh.xplayer2

import android.app.Application
import androidx.appcompat.app.AppCompatDelegate
import com.teleteh.xplayer2.data.PosterStore
import com.teleteh.xplayer2.data.RecentStore
import com.teleteh.xplayer2.data.glasses.XrealOneController
import com.teleteh.xplayer2.ui.util.AppNotice

class XPlayerApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // Notices follow the user from screen to screen where a toast cannot be used.
        registerActivityLifecycleCallbacks(AppNotice)
        // Always dark, with the brand lavender and not the wallpaper's colours.
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES)
        // Watches for XREAL One-series glasses and, when they answer on their control port,
        // makes the Glasses tab appear. Does nothing while no glasses are attached.
        XrealOneController.get(this).start()
        // Pictures of films that have left the history go with them. Not at once on a delete, which
        // can be undone.
        PosterStore.prune(this) { RecentStore(this).pictureKeys() }
        // Which glasses are plugged in, and problems with them, to Firebase (release builds only).
        com.teleteh.xplayer2.util.Scrub.guardCrashReports()
        com.teleteh.xplayer2.util.Diagnostics.start(this)
        com.teleteh.xplayer2.util.Diagnostics.later { com.teleteh.xplayer2.data.depth.DepthEstimator.reportFailedLoad(it) }
    }
}
