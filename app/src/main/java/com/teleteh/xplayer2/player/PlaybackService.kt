package com.teleteh.xplayer2.player

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Binder
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaStyleNotificationHelper
import com.teleteh.xplayer2.R

/**
 * Foreground service for media playback on external display.
 * Uses MediaSession for proper system integration and energy efficiency.
 */
@UnstableApi
class PlaybackService : Service() {

    companion object {
        const val CHANNEL_ID = "xplayer2_playback"
        const val NOTIFICATION_ID = 1
        const val ACTION_STOP = "com.teleteh.xplayer2.STOP_PLAYBACK"
        const val ACTION_REOPEN = "com.teleteh.xplayer2.REOPEN_PLAYBACK"

        /** Starts asked for that [onStartCommand] has not seen yet. Main thread only. */
        private var starting = 0

        /** The last start that is under way is not wanted any more. */
        private var endWhenStarted = false

        fun start(context: Context) {
            // No name comes back when Android quietly ignores the start: no command will come either.
            context.startForegroundService(Intent(context, PlaybackService::class.java)) ?: return
            starting++
            endWhenStarted = false
        }

        /**
         * The end of a service that has not told the player of itself. Android kills the whole app when
         * a service goes before it has shown its notification, and glasses can be taken off in the very
         * moment the player leaves the screen: a start still under way is let through first.
         */
        fun stop(context: Context) {
            if (starting > 0) endWhenStarted = true
            else context.stopService(Intent(context, PlaybackService::class.java))
        }
    }

    private var mediaSession: MediaSession? = null
    private val binder = LocalBinder()

    inner class LocalBinder : Binder() {
        fun getService(): PlaybackService = this@PlaybackService
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopPlayback()
            return START_NOT_STICKY
        }
        if (starting > 0) starting--
        // We're started via startForegroundService(), which puts a hard ~5 s deadline on calling
        // startForeground() — miss it and the OS kills the whole app with
        // ForegroundServiceDidNotStartInTimeException. Promotion used to happen only in
        // startForegroundPlayback() (i.e. after the activity's bind connects AND it has a live
        // player), so a slow start — e.g. a VK/OK link still in stream extraction, player == null
        // — blew the deadline. Promote immediately with a placeholder notification instead;
        // startForegroundPlayback() re-issues it with the MediaSession once playback is real.
        try {
            promoteToForeground(buildNotification(null))
        } catch (e: Exception) {
            // Android 12+ refuses a foreground start from the background (a system restart of this
            // service is exactly that). Nothing to keep alive without an activity, so just stop.
            android.util.Log.w("PlaybackService", "Cannot start foreground; stopping", e)
            stopSelf()
            return START_NOT_STICKY
        }
        if (starting == 0 && endWhenStarted) {
            endWhenStarted = false
            end()
        }
        // Not sticky: after the process dies there is no player to rebuild, and a restart would only
        // post an orphan "playing" notification that nothing manages.
        return START_NOT_STICKY
    }

    /** startForeground with the right FGS type for this API level. Safe to call repeatedly. */
    private fun promoteToForeground(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.playback_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.playback_channel_description)
                setShowBadge(false)
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager?.createNotificationChannel(channel)
        }
    }

    fun startForegroundPlayback(player: Player, title: String?) {
        // Release existing session before creating new one
        mediaSession?.release()

        // Create MediaSession for system integration with unique ID
        mediaSession = MediaSession.Builder(this, player)
            .setId("XPlayer2_${System.currentTimeMillis()}")
            .build()

        // Re-issues the placeholder notification from onStartCommand, now with the MediaSession.
        // The bind can connect after the app has left the foreground, where Android 12+ refuses this.
        // The film plays on either way; only the notification is missing.
        try {
            promoteToForeground(buildNotification(title))
        } catch (e: IllegalStateException) {
            android.util.Log.w("PlaybackService", "Cannot start foreground for playback", e)
        }
    }

    fun updateNotification(title: String?) {
        val manager = getSystemService(NotificationManager::class.java)
        manager?.notify(NOTIFICATION_ID, buildNotification(title))
    }

    private fun buildNotification(title: String?): Notification {
        // Intent to open PlayerActivity
        val openIntent = Intent(this, PlayerActivity::class.java).apply {
            action = ACTION_REOPEN
            flags = Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val openPendingIntent = PendingIntent.getActivity(
            this, 0, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // Intent to stop playback
        val stopIntent = Intent(this, PlaybackService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(
            this, 0, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(title ?: getString(R.string.app_name))
            .setContentText(getString(R.string.playing_on_external_display))
            .setSmallIcon(R.drawable.ic_glasses)
            .setContentIntent(openPendingIntent)
            .setOngoing(true)
            .setShowWhen(false)
            .addAction(
                R.drawable.ic_stop,
                getString(R.string.stop),
                stopPendingIntent
            )

        // Add MediaStyle if session available
        mediaSession?.let { session ->
            builder.setStyle(
                MediaStyleNotificationHelper.MediaStyle(session)
                    .setShowActionsInCompactView(0)
            )
        }

        return builder.build()
    }

    private fun stopPlayback() {
        // "Take whatever is on the glasses off them", which is what this notification is for: it
        // only exists while something is on the external panel. Asked of GlassesStage rather than
        // of PlayerLink.player, because the registry is identity-scoped and answers
        // for every live instance — an activity that is showing nothing is passed over, and one
        // that is streaming gets the same ending an eviction gives it (the PC Link goodbye that
        // hands the computer its own speakers back, the presentation dropped, the window finished).
        GlassesStage.claim(null)
        end()
    }

    fun stopForegroundPlayback() {
        mediaSession?.release()
        mediaSession = null
        end()
    }

    /** While another start is under way, only when that one is here: see [stop]. */
    private fun end() {
        if (starting > 0) {
            endWhenStarted = true
            return
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        mediaSession?.release()
        mediaSession = null
        super.onDestroy()
    }
}
