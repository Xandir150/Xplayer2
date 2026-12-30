package com.teleteh.xplayer2.player

import android.app.Activity
import android.content.Context

/**
 * What the screens around the player ask of it: the two remotes and their sheets, the failure
 * dialog, the library. They are other activities, often in front of a player that is stopped, so
 * they find it through [PlayerLink]. Main thread only.
 */
internal interface PlayerControls {
    /** The film was opened from a list that the user goes back to. */
    val openedFromList: Boolean
    val playbackFailure: PendingPlaybackFailure?
    fun respondToFailure(failure: PendingPlaybackFailure, retry: Boolean)

    // The film
    fun getCurrentTitle(): String
    /** What its picture is stored under, or null when nothing here has one. */
    fun pictureKey(): String?
    fun getCurrentPosition(): Long
    fun getDuration(): Long
    fun isPlaying(): Boolean
    fun togglePlayPause()
    fun seekTo(positionMs: Long)
    fun seekRelative(deltaMs: Long)
    fun finishAndClose()

    // Its format and the depth
    fun getStereoModeLabel(): String
    fun stereoChoiceLabels(host: Context): List<String>
    fun selectedStereoChoice(): Int
    /** An entry of [stereoChoiceLabels] was picked on [host]. */
    fun chooseStereo(host: Activity, index: Int)
    fun isOuSbsMode(): Boolean
    fun isShiftEnabled(): Boolean
    fun toggleShift()
    fun isLazy3dEnabled(): Boolean
    fun lazy3dStrength(): Int
    fun stepLazy3dStrength(steps: Int)
    fun applySwapEyesPreference()

    // The films around it
    fun canPlayPrevious(): Boolean
    fun canPlayNext(): Boolean
    fun playPrevious()
    fun playNext()

    // Sound, subtitles, quality
    fun getAudioTracks(): List<Pair<String, Int>>
    fun getSelectedAudioTrackIndex(): Int
    fun selectAudioTrack(index: Int)
    fun volumeBoostLabels(): List<String>
    fun getVolumeBoostShortLabel(): String
    fun selectedVolumeBoost(): Int
    fun selectVolumeBoost(index: Int)
    fun canAddSubwoofer(): Boolean
    fun isSubwooferEnabled(): Boolean
    fun setSubwooferEnabled(on: Boolean)
    fun getSubtitleTracks(): List<Pair<String, Int>>
    fun getSelectedSubtitleTrackIndex(): Int
    fun selectSubtitleTrack(index: Int)
    fun canOpenSubtitles(): Boolean
    /** A picker of subtitle files opens now: what it brings belongs to the film open now. */
    fun pickingSubtitles()
    fun addSubtitleFile(file: android.net.Uri?)
    fun hasMultipleQualities(): Boolean
    fun getQualityVariants(): List<String>
    fun getSelectedQualityIndex(): Int
    fun selectQuality(index: Int)

    // The picture on the screen, and the screen in the room
    fun resizeModeLabels(): List<String>
    fun getResizeMode(): Int
    fun setResizeMode(mode: Int)
    /** [HEAD_LOCK_OFF], [HEAD_LOCK_PINNED] or [HEAD_LOCK_FOLLOW]. */
    fun headLockMode(): Int
    fun isHeadLockEnabled(): Boolean
    fun isHeadLockTracking(): Boolean
    fun cycleHeadLockMode()
    fun recenterHeadLock()
    fun headLockScale(): Float
    fun stepHeadLockScale(steps: Int)
    fun isTiltLockEnabled(): Boolean
    fun toggleTiltLock()
    fun isCurvedScreenEnabled(): Boolean
    fun toggleCurvedScreen()

    // The glasses
    fun glassesModeLabel(): String?
    fun glassesModeChoices(host: Activity): List<GlassesModeChoice>?
    fun showGlassesMenu(host: Activity)
    fun flashGlassesOsd()
    /** Glasses were plugged in while another screen is in front. */
    fun acquireGlasses()
    /** Its picture is up, here or on the glasses, and it is not in the task [taskId]. */
    fun isShownOutside(taskId: Int): Boolean

    // PC Link, whose own figures and controls are in [PcLinkSession]
    fun isPcLinkActive(): Boolean
    fun reconnectPcLink()
    fun bouncePcLinkRepair(): Boolean

    /** A remote has come to the front. */
    fun onRemoteResumed()

    companion object {
        const val HEAD_LOCK_OFF = 0
        const val HEAD_LOCK_PINNED = 1
        const val HEAD_LOCK_FOLLOW = 2
    }
}

/** What the player tells the film's remote. Main thread only. */
internal interface PlayerRemote {
    /** The screen itself, for a dialog that has to stand on it. */
    val screen: Activity

    /** Labels or choices have changed, as when a format was recognised late. */
    fun syncControls()

    /** The film started, stopped or jumped: now, not with the next look at it. */
    fun onTransportChanged()

    /** [PlayerControls.playbackFailure] has changed. */
    fun syncPlaybackFailure()

    /** Another film: what a sheet lists belongs to the old one. */
    fun closeSheet()

    fun finish()
}

/** Where the player and the screens around it find each other. */
internal object PlayerLink {
    /** Newest of the live ones: a second player is routine, see [LiveInstances]. */
    private val players = LiveInstances<PlayerControls>()
    val player: PlayerControls? get() = players.newest

    /** The film's remote, while there is one. */
    @Volatile var remote: PlayerRemote? = null
        private set

    fun playerUp(player: PlayerControls) = players.add(player)
    fun playerGone(player: PlayerControls) = players.remove(player)

    fun remoteUp(remote: PlayerRemote) {
        this.remote = remote
    }

    fun remoteGone(remote: PlayerRemote) {
        if (this.remote === remote) this.remote = null
    }
}
