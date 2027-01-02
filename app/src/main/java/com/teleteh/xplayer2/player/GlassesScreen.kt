package com.teleteh.xplayer2.player

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.DisplayMetrics
import android.util.Log
import android.view.Display
import android.view.Surface
import android.view.WindowManager
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.teleteh.xplayer2.MainActivity
import com.teleteh.xplayer2.R
import com.teleteh.xplayer2.data.glasses.GlassesController
import com.teleteh.xplayer2.data.glasses.GlassesPresence
import com.teleteh.xplayer2.data.glasses.GlassesProtocol
import com.teleteh.xplayer2.ui.Sbs3dDialog
import com.teleteh.xplayer2.ui.XbxGuide
import com.teleteh.xplayer2.ui.util.AppNotice
import com.teleteh.xplayer2.ui.util.DisplayUtils

/**
 * The glasses' screen for [PlayerActivity]: puts the picture on it and takes it back, holds the film
 * while the screen is away, tells glasses that change between 2D and 3D from glasses taken off, and
 * switches their mode for a picture that needs it. What it needs of the player it asks through
 * [Film]; a desktop from a PC is shown the same way. Main thread only.
 */
@UnstableApi
internal class GlassesScreen(private val activity: AppCompatActivity, private val film: Film) {

    /** The player that owns the picture. */
    interface Film {
        /** Null for a desktop, and while a film is not open. */
        val player: ExoPlayer?
        val pcLink: PcLinkCast

        /** Counts the films, so that a late click does not reach the next one. */
        val generation: Long

        /** What stopped the film, to be shown over the picture. */
        val errorMessage: String?

        /** The picture is a pair, or is made one. */
        val needsBothEyes: Boolean

        /** What is known of the film is about this one, not yet about the last. */
        fun isKnown(): Boolean

        /** That it is a pair is more than a guess from its name or its shape. */
        fun isSurelyPair(): Boolean

        /** The panel shape that the layout was last worked out for. */
        val renderedForWide: Boolean

        /** The picture leaves the player's own window, or comes back to it. */
        fun hideWindowPicture()
        fun showWindowPicture(refused: Boolean = false)

        /** [presentation] was made or has gone. */
        fun onPresentationChanged()

        /** Works out the layout for the screen the picture is on now. */
        fun applyRenderMode()

        /** Hands the depth conversion to that screen, or ends it when it has none. */
        fun moveDepth()

        fun updateVideoOutput()
        fun updateOrientation()
        /** [isTurningTo3d] may have changed. */
        fun updateEyes()
        fun updateImu()
        fun updateService()
        fun saveProgress()

        /** Ends the film, as Stop does. */
        fun close()

        /** Winds back, where the film can be wound. */
        fun stepBack(ms: Long)

        /** Something sounds that is not this film, which is paused. */
        val otherSoundPlays: Boolean

        /** Brings the phone's remote to the front, and which one is there now. */
        fun showRemote()
        fun remoteInFront(): Activity?
    }

    private val uiHandler = Handler(Looper.getMainLooper())
    private val pcLink: PcLinkCast get() = film.pcLink
    private val isPcLink: Boolean get() = pcLink.isActive

    /** The player's hold on the glasses' USB link: the very instance that [acquire] registered on. */
    var controller: GlassesController? = null
        private set

    /** What is on the glasses, and its surface once it is there. */
    var presentation: ExternalPlayerPresentation? = null
        private set
    var surface: Surface? = null
        private set

    /** When the display with the picture went away, 0 while it is there. */
    private var lostAtMs = 0L

    /** The display is away for a moment, as it is while the glasses change their mode. */
    val isAway: Boolean get() = lostAtMs != 0L

    /** The film waits for its screen: play now means play when that is back. */
    val isHolding: Boolean get() = isAway || sleep.isHolding

    private var noisyPauseAtMs = 0L

    private val wear = WearPause()

    /** The glasses say that their screen went off, as when they are taken off, or came on. */
    private val screenListener: (Boolean) -> Unit = { on -> onGlassesScreen(on) }

    /**
     * A film on glasses that are taken off pauses, and goes on when they are put on again. PC Link
     * is not a film and is left to run.
     */
    private fun onGlassesScreen(on: Boolean) {
        screenOff = !on
        if (isPcLink) return
        val exo = film.player ?: return
        val now = SystemClock.elapsedRealtime()
        if (!on) {
            // The film on the phone's own screen does not care about the glasses.
            if (presentation == null && !isHolding) return
            // A film at its end has nothing to pause, and must not show its end again.
            val playing = (exo.playWhenReady || playsWhenBack) && exo.playbackState != Player.STATE_ENDED
            if (wear.off(playing, exo.currentPosition, now)) {
                Log.i("XPlayer2", "The glasses are off -> pause the film")
                playsWhenBack = false
                exo.pause()
                film.saveProgress()
            }
        } else {
            val resume = wear.on(exo.currentPosition, now) ?: return
            // Music or a video of another app, started meanwhile, keeps the sound.
            if (film.otherSoundPlays) {
                Log.i("XPlayer2", "Something else sounds -> the film stays paused")
                return
            }
            Log.i("XPlayer2", "The glasses are on -> go on")
            if (resume.stepBack && !exo.isCurrentMediaItemLive) film.stepBack(WearPause.STEP_BACK_MS)
            // While the display is away the player keeps the wish instead, see [isHolding].
            exo.play()
        }
    }

    /** The glasses said last that their screen is off. */
    private var screenOff = false

    /**
     * A film that is about to start on glasses that are off, as the next of a row may, waits for
     * them like one that was running. @return true when it is to start paused.
     */
    fun waitsForWearer(play: Boolean, positionMs: Long): Boolean {
        if (!screenOff || isPcLink || !play || (presentation == null && !isHolding)) return false
        return wear.off(true, positionMs, SystemClock.elapsedRealtime())
    }

    /** The viewer played or paused: what follows is theirs. */
    fun onViewerChoice() {
        screenOff = false
        wear.forget()
    }

    /** The sound has left where it was: a paused film must not start to sound somewhere else. */
    fun onSoundOutputLost() {
        if (wear.forget()) Log.i("XPlayer2", "A sound output is gone -> the film stays paused")
    }

    /** The player has stopped or started; [noisy] when it stopped because its sound output went. */
    fun onPlayWhenReady(noisy: Boolean) {
        noisyPauseAtMs = if (noisy) SystemClock.uptimeMillis() else 0L
    }

    /** Another layout was picked: it may need the other mode again. */
    fun onLayoutPicked() {
        autoSwitchedFor3d = false
    }

    /** The player has come to the front: a fresh start gets a fresh set of retries. */
    fun showAfresh() {
        presentationRetries = 0
        show()
    }

    /** The player goes for good; its window needs nothing back. */
    fun close() {
        // A Presentation has no activity token, so the system does not remove it with the activity:
        // on Android 12+ onStop no longer dismisses it, and without this a finished or recreated
        // activity leaves its last frame frozen on the glasses (or a second one stacked on top).
        presentation?.let { runCatching { it.dismiss() } }
        presentation = null
        surface = null
        GlassesStage.onPanelReleased?.invoke()
        stopWatchingDisplays()
        uiHandler.removeCallbacks(presentationRetry)
        uiHandler.removeCallbacks(pcRateRetry)
    }

    /** Lets go of the USB link: after [close], and after the head tracking has been stopped. */
    fun release() {
        controller?.clearScreenListener(screenListener)
        controller?.unregister()
        controller = null
    }

    /** The display [presentation] is on, -1 for none: "our panel went away" from any other display event. */
    private var shownOn = -1
    /** The external screens beside the one the film is on. */
    private val otherPanels = OtherPanels()

    /**
     * Where the picture goes. A film held because its panel went away waits for that panel: a
     * television that was there all along must not take it from glasses that were taken off.
     */
    private fun findPanel(): Display? {
        // Some glasses only go dark when they are taken off, and keep their display.
        val dark = presentation?.display?.let { !it.isValid || it.state == Display.STATE_OFF } == true
        return DisplayUtils.findUltraWideExternalDisplay(
            activity,
            except = when {
                lostAtMs != 0L -> otherPanels.longBefore(lostAtMs)
                dark -> otherPanels.longBefore(SystemClock.uptimeMillis())
                else -> emptySet()
            }
        )
    }

    /** The screen the film is on, or goes to in a moment; null for the phone's own. */
    fun panel(): Display? = presentation?.display ?: if (isRefused) null else findPanel()

    /** Whether the picture is on an ultrawide (≈32:9) panel now, i.e. on glasses in 3D. */
    fun isWide(): Boolean {
        return try {
            val pres = presentation
            if (pres != null) {
                val dm = DisplayMetrics()
                @Suppress("DEPRECATION") pres.display.getMetrics(dm)
                dm.widthPixels.toFloat() / dm.heightPixels.coerceAtLeast(1) >= ULTRAWIDE_ASPECT
            } else {
                val dm = activity.resources.displayMetrics
                dm.widthPixels.toFloat() / dm.heightPixels.coerceAtLeast(1) >= ULTRAWIDE_ASPECT
            }
        } catch (_: Throwable) {
            false
        }
    }

    /** Takes a hold on the shared controller, if there is one by now. */
    fun acquire() {
        if (controller == null) {
            // A film shared from another app comes here without the main screen. Then the player
            // makes the controller, unless that would ask the user for USB access over the film.
            if (MainActivity.glassesControllerForPlayback == null && GlassesController.anyPermitted(activity)) {
                MainActivity.glassesControllerForPlayback = GlassesController(activity.applicationContext)
            }
            controller = MainActivity.glassesControllerForPlayback?.also {
                it.register()
                it.setScreenListener(screenListener)
            }
        }
    }

    /** The glasses are there, but the system gave them no window: the film is on the phone. */
    var isRefused = false
        private set
    private var presentationRetries = 0
    private val presentationRetry = Runnable {
        // A film held for its glasses is behind the remote, so the player's window is stopped.
        if (!activity.isFinishing && !activity.isDestroyed && presentation == null &&
            (activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) || lostAtMs != 0L)
        ) {
            show()
            film.showRemote()
        }
    }

    fun show() {
        // Find external display for Presentation
        val ext = findPanel() ?: run {
            // The glasses are off: the reconcile ends the film. Dropping the presentation here would
            // hide from it that there was one, and the film would go on on the phone.
            if (presentation != null) scheduleReconcile()
            return
        }
        // The desktop is shown as it arrives, filling the panel — the same thing iOS does — and
        // NOT hung in the world.
        //
        // `VirtualDesktopGlView` and its head tracking work and are kept, but a screen fixed in
        // the world is only worth its cost as part of the spaces mode that is not built yet:
        // several windows placed around the viewer, which is what makes looking around mean
        // something. On its own it bought one screen you have to turn your head to read, and it
        // brought both of that idea's unsolved problems with it — a canvas that has to fit inside
        // roughly 40°×23° to be seen whole, and a yaw that drifts because a gyro with no absolute
        // reference always drifts. Neither is worth solving for a single window; both have to be
        // solved for spaces, and that is when this comes back.
        //
        // The flag stays where the decision belongs, so turning it on is one line and the
        // presentation is still rebuilt when the mode changes.
        val wantWorldFixed = isPcLink && SPACES_MODE

        // Already showing on this display in the right mode. The system cancels a presentation by
        // itself when its display goes away or changes shape, and the id can come back the same, so
        // holding a reference is not proof that anything is on the glasses.
        if (presentation?.isShowing == true &&
            presentation?.display?.displayId == ext.displayId &&
            presentation?.isWorldFixedDesktop == wantWorldFixed
        ) {
            // One may have been plugged in since.
            otherPanels.beside = DisplayUtils.othersBeside(activity, ext)
            setPcRate()
            return
        }

        // From a television to the glasses: whether they are in the right mode is a new question.
        if (presentation != null && lostAtMs == 0L && shownOn != ext.displayId) autoSwitchedFor3d = false
        dismiss()

        // Create Presentation and route video there
        val pres = ExternalPlayerPresentation(activity, ext, wantWorldFixed, hostsExoPlayer = !isPcLink) { surface ->
            // The GL thread reports asynchronously, so this can land after the presentation was
            // dismissed (display removed, show() failed). Acting then would point the player at a
            // dead surface, or clear the local one dismiss() just restored.
            if (presentation == null) return@ExternalPlayerPresentation
            this.surface = surface
            if (isPcLink) {
                // PC Link has no ExoPlayer to re-target: the decoder takes the new surface (and
                // detaches on null, when the goggles' panel powers down).
                if (surface != null) film.hideWindowPicture()
                pcLink.updateSurface()
                return@ExternalPlayerPresentation
            }
            if (surface != null) {
                film.player?.let { exo ->
                    exo.setVideoSurface(surface)
                }
                // Hide local GL view - video goes to Presentation only
                film.hideWindowPicture()
            } else {
                film.player?.clearVideoSurface()
            }
        }
        presentation = pres
        pres.onGamePad = { (activity as? PlayerActivity)?.onGamePad(it) == true }
        film.onPresentationChanged()
        shownOn = ext.displayId
        try {
            pres.show()
            otherPanels.beside = DisplayUtils.othersBeside(activity, ext)
            presentationRetries = 0
            isRefused = false
            uiHandler.removeCallbacks(presentationRetry)
            // A panel this cast has had: losing it later is an ending, and one the user can see
            // the cause of. (The reconcile records the same fact, but a presentation can be raised
            // from the lifecycle without one having run.)
            pcLink.sawPanel = true

            // Clear main surface - video will render on Presentation
            film.player?.clearVideoSurface()
            film.hideWindowPicture()

            pres.setPlayer(film.player)
            pres.showPlaybackError(film.errorMessage)
            // World-fixed desktop: head orientation is polled straight off the glasses IMU each
            // rendered frame (volatile reads; null until telemetry flows, which renders the
            // canvas head-fixed dead ahead — a graceful stand-in, not an error).
            pres.desktopView?.setOrientationProvider { controller?.headOrientationDegrees() }
            // The Presentation's glView is now the active render target — push the full
            // current render config (SBS / source-layout / resize / aspect) and re-derive
            // the mode for this display so resize, OU/SBS and parallax all take effect.
            film.applyRenderMode()
            onPanelBack()
            setPcRate()
            // Same for PC Link: the decoder must follow the render target that just changed, and
            // the PC is told about the panel, which nobody could while it was away.
            if (isPcLink) {
                pcLink.applyRenderConfig()
                pcLink.updateSurface()
            }
            pcLink.refreshNote()
            film.updateImu()
            film.moveDepth()
        } catch (e: Throwable) {
            Log.e("XPlayer2", "Failed to show Presentation (attempt ${presentationRetries + 1})", e)
            try { pres.dismiss() } catch (_: Throwable) { }
            presentation = null
            shownOn = -1
            surface = null
            // The display is there (it was just picked), but the system can still refuse the
            // window for a moment: MainActivity's menu mirror is a presentation on the same glasses
            // and is taken down only in its onStop, and Android 17 allows one presentation per
            // display. No display event follows, so nothing else would ask again and the film
            // stayed on the phone, mirrored (issue #17).
            if (e is WindowManager.InvalidDisplayException && presentationRetries < PRESENTATION_MAX_RETRIES) {
                presentationRetries++
                uiHandler.removeCallbacks(presentationRetry)
                uiHandler.postDelayed(presentationRetry, PRESENTATION_RETRY_MS)
            } else {
                // The glasses are there and take no picture. The film stays paused where it was, and
                // the next press of play has it on the phone.
                isRefused = true
                com.teleteh.xplayer2.util.Diagnostics.problem(
                    "presentation_refused", "${com.teleteh.xplayer2.util.Diagnostics.screenName(ext)} ${ext.mode.physicalWidth}x${ext.mode.physicalHeight}: $e; ${refusalFacts(ext)}"
                )
                lostAtMs = 0L
                playsWhenBack = false
                pcLink.applyAudioMute()
            }
            // Restore local rendering
            film.onPresentationChanged()
            film.showWindowPicture(refused = true)
            // Goes back to the direct surface when this film needs no GL pass.
            film.applyRenderMode()
            if (isPcLink) pcLink.updateSurface()
        }
        film.updateService()
    }

    /**
     * What the system's words leave out. It refuses with "display can not be found" also where the
     * player's own window is on that screen, and where another presentation holds it.
     */
    private fun refusalFacts(ext: Display): String {
        val own = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) activity.display?.displayId
            else @Suppress("DEPRECATION") activity.windowManager.defaultDisplay.displayId
        }.getOrNull()
        val listed = activity.getSystemService(DisplayManager::class.java)?.getDisplay(ext.displayId) != null
        return "own screen ${own == ext.displayId}, listed $listed, state ${ext.state}, flags ${ext.flags}, " +
            "focus ${activity.hasWindowFocus()}"
    }

    fun dismiss() {
        if (presentation != null) {
            presentation?.dismiss()
            presentation = null
            shownOn = -1
            surface = null
            GlassesStage.onPanelReleased?.invoke()
            film.onPresentationChanged()
            film.showWindowPicture()
            // Local glView is the active target again — re-push render config to it.
            film.applyRenderMode()
            // …and hand the decoder the local surface, for the same reason.
            if (isPcLink) pcLink.updateSurface()
            film.moveDepth()
            // No presentation → no world-fixed desktop → the IMU has nothing to feed.
            film.updateImu()
            film.updateService()
        }
    }

    // --- External-display (goggles) hot-plug handling ---
    // The XREAL panel has a proximity sensor: taking the goggles off powers the panel down and
    // its external display goes away; putting them on brings it back. Each transition fires a
    // BURST of add/remove/change events (the panel re-enumerates, often with brand-new display
    // ids), so reacting per-event is unreliable — a trailing "added" during removal churn would
    // cancel a pending "gone" check. Instead we debounce a single reconcile that runs once the
    // burst settles and inspects the *final* state.
    private var displayListener: DisplayManager.DisplayListener? = null

    fun watchDisplays() {
        if (displayListener != null) return
        val dm = activity.getSystemService(DisplayManager::class.java) ?: return
        val l = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) {
                otherPanels.onAdded(displayId, SystemClock.uptimeMillis())
                scheduleReconcile()
            }
            override fun onDisplayRemoved(displayId: Int) {
                if (displayId == shownOn) {
                    onPanelRemoved()
                    // Now, not in the reconcile: a sleeping phone may run that only when it is awake.
                    holdForSleep(panelOn = false)
                }
                scheduleReconcile()
            }
            override fun onDisplayChanged(displayId: Int) {
                // Glasses that change between 2D and 3D keep their display and change its size.
                film.updateVideoOutput()
                // The phone's own display changes for reasons that are none of our business
                // (rotation, refresh rate, the screen going to sleep) — except during a cast, when
                // display 0 may BE the glasses: a device whose only screen is the headset switches
                // 2D↔3D by changing the shape of display 0 and raises no external-display event at
                // all. The reconcile is debounced and, with a pair attached, ends nothing.
                // And except while the film waits for the phone to wake up.
                if (displayId == shownOn) {
                    holdForSleep(presentation?.display?.let { it.isValid && it.state != Display.STATE_OFF } == true)
                }
                if (displayId != Display.DEFAULT_DISPLAY || isPcLink || sleep.isHolding) scheduleReconcile()
            }
        }
        dm.registerDisplayListener(l, uiHandler)
        displayListener = l
    }

    private fun stopWatchingDisplays() {
        uiHandler.removeCallbacks(externalReconcile)
        displayListener?.let { activity.getSystemService(DisplayManager::class.java)?.unregisterDisplayListener(it) }
        displayListener = null
    }

    private val externalReconcile = Runnable { reconcile() }

    // Coalesce the hot-plug burst: both add and remove reschedule the SAME check, so it never
    // gets starved by a trailing event and fires once the dust settles.
    fun scheduleReconcile() {
        uiHandler.removeCallbacks(externalReconcile)
        // A film that is held for the glasses goes on as soon as they are there.
        val back = isHolding && findPanel()?.state.let { it != null && it != Display.STATE_OFF }
        uiHandler.postDelayed(externalReconcile, if (back) PANEL_BACK_MS else ExternalPanelPolicy.RECONCILE_DEBOUNCE_MS)
    }

    fun reconcile() {
        // PC Link has no ExoPlayer, and this used to return here because of that — so switching
        // the glasses between 2D and 3D mid-cast, which tears the panel down and brings it back
        // at a different size, was never reconciled at all: the presentation was not rebuilt and
        // the phone was left showing the empty grey of the player's window.
        // A presentation without a player is a link still being resolved: unplugging the glasses then
        // must not leave the film to start on a window that no longer exists.
        if (film.player == null && presentation == null && !isPcLink) return
        val dm = activity.getSystemService(DisplayManager::class.java)
        val ext = findPanel()
        val extAlive = ext != null &&
            (dm?.getDisplay(ext.displayId)?.state ?: Display.STATE_ON) != Display.STATE_OFF
        if (holdForSleep(extAlive)) return
        if (extAlive) {
            pcLink.sawPanel = true
            pcLink.onOwnScreen = false
            onPanelOn()
            // Panel present (e.g. glasses connected after starting on the phone): move the
            // picture to the goggles, push the saved mode and bring up the remote.
            val shownBefore = presentation
            val wasShowing = shownBefore != null
            show()
            // The same window on a panel that may have changed shape (2D to 3D): pick the layout again.
            if (!isPcLink && shownBefore != null && presentation === shownBefore &&
                isWide() != film.renderedForWide
            ) film.applyRenderMode()
            if (isPcLink) {
                // The panel just changed shape (a 2D↔3D switch is a teardown and a re-add), so
                // the renderer has to be told what it is looking at now — and the PC too, since
                // its stereo decision follows the glasses. Both happen inside this one call.
                pcLink.applyRenderConfig()
                pcLink.updateSurface()
            }
            if (presentation != null && !wasShowing) {
                // No longer force a remembered glasses mode here (it sometimes restored the wrong one);
                // the panel keeps its current mode and the picker reflects it.
                film.showRemote()
            }
            return
        }
        // No panel. During the entry grace that is not yet an answer — DisplayPort is still
        // negotiating — and the deadline itself will ask.
        if (pcLink.panelGraceArmed) return
        if (waitsForPanel()) {
            askAgainSoon()
            return
        }
        val output = if (isPcLink && !pcLink.sawPanel) {
            GlassesPresence.pcLinkOutput(activity, primaryConfirmed = pcLink.primaryScreen)
        } else GlassesPresence.Output.NONE
        if (ExternalPanelPolicy.shouldEndSession(
                panelAlive = false,
                // Held for its panel, a film may be between two presentations.
                hasPresentation = presentation != null || lostAtMs != 0L,
                isPcLink = isPcLink,
                glassesAreOwnScreen = ExternalPanelPolicy.glassesAreTheOnlyScreen(
                    glassesAttached = output == GlassesPresence.Output.HID,
                    panelEverAlive = pcLink.sawPanel,
                    primaryScreenActive = pcLink.primaryScreen && output == GlassesPresence.Output.PRIMARY,
                ),
            )
        ) {
            onExternalPanelLost()
        } else if (isPcLink) {
            // Kept: the glasses are this device's own screen, so the picture is already on them
            // and the player's window is not a fallback but the cast itself. Push the render config once
            // — the panel's shape is the only thing that says whether the PC should send stereo,
            // and on such a device nothing else will report it.
            pcLink.onOwnScreen = true
            pcLink.applyRenderConfig()
        } else {
            // Glasses that never took the picture are gone: the film on the phone may lie down now.
            isRefused = false
            film.updateOrientation()
            film.updateVideoOutput()
        }
    }

    private val sleep = SleepHold()

    /**
     * @return true while the film waits for the phone: from the moment the glasses go dark with it
     * until it is unlocked. A desktop from a PC ends in sleep all the same, so that the PC does not
     * send what nobody sees.
     */
    private fun holdForSleep(panelOn: Boolean): Boolean {
        if (isPcLink || (presentation == null && lostAtMs == 0L)) return false
        val screenOn = activity.getSystemService(PowerManager::class.java)?.isInteractive != false
        val locked = activity.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true
        // Behind the lock screen the remote is out of reach, and the system has its clock on the glasses.
        val held = sleep.isHolding
        val awake = screenOn && !(held && locked)
        if (panelOn && (awake || !held)) return false
        return when (sleep.judge(awake, panelOn = false, SystemClock.elapsedRealtime())) {
            SleepHold.Verdict.HOLD -> {
                if (!held) {
                    Log.i("XPlayer2", "The phone sleeps -> hold the film")
                    holdFilm(SystemClock.uptimeMillis())
                    film.saveProgress()
                }
                // Nothing tells of the unlocking.
                if (screenOn) askAgainSoon()
                true
            }
            SleepHold.Verdict.WAIT -> {
                askAgainSoon()
                true
            }
            else -> false
        }
    }

    private fun askAgainSoon() {
        uiHandler.removeCallbacks(externalReconcile)
        uiHandler.postDelayed(externalReconcile, PANEL_POLL_MS)
    }

    private fun holdFilm(nowMs: Long) {
        // With the sound on the glasses, the player may have paused itself a moment earlier.
        val justSilenced = noisyPauseAtMs != 0L && nowMs - noisyPauseAtMs < NOISY_BEFORE_LOSS_MS
        film.player?.let { if (it.playWhenReady || justSilenced) { playsWhenBack = true; it.pause() } }
    }

    /** The glasses show a picture. After a sleep of the phone the film goes on, unless that was long ago. */
    private fun onPanelOn() {
        val verdict = sleep.judge(awake = true, panelOn = true, SystemClock.elapsedRealtime())
        if (verdict == SleepHold.Verdict.BACK_LATE) playsWhenBack = false
        // A display that went away and came back is seen to in [onPanelBack].
        if (verdict != SleepHold.Verdict.BACK || lostAtMs != 0L || !playsWhenBack) return
        playsWhenBack = false
        film.player?.play()
    }

    // Goggles came off (proximity sensor cut the panel) or the external display was unplugged:
    // just stop, as if the user hit Stop. The position is saved, so they pick the clip back up
    // from Recent when ready. Far simpler and more predictable than juggling player/remote layers.
    private fun onExternalPanelLost() {
        Log.i("XPlayer2", "External panel gone -> stop playback")
        // Nothing was ever on the glasses for the user to notice going away, so say what happened —
        // otherwise a cast that ends on its own a few seconds after it started reads as a crash.
        // Derived rather than passed in: the explanation belongs to the situation ("this cast never
        // had a panel"), and hanging it off which callback fired meant the same ending was silent
        // when a display event got there before the deadline.
        if (isPcLink && !pcLink.sawPanel) {
            AppNotice.show(activity, R.string.pclink_needs_glasses_title, Toast.LENGTH_LONG)
        }
        film.saveProgress()
        // The glasses are the whole point of a cast: with them gone there is nobody to show the
        // desktop to, and a session left running would go on costing the PC its bitrate and its
        // speakers. Say goodbye properly (the PC gets its sound back) rather than letting the
        // socket rot.
        if (isPcLink) pcLink.exit()
        film.close()
    }

    // --- 2D and 3D mode of the glasses during a film, see [GlassesModeSwitch] ---

    /** Modes still to be tried for the switch in progress, the best first. Null when there is none. */
    private var modesToTry: List<Int>? = null
        set(value) {
            field = value
            film.updateEyes()
        }

    /** This app has asked the glasses for 3D, and they are not there yet. */
    val isTurningTo3d: Boolean get() = modesToTry != null && wantedPanel3d == true
    private var modeRequestedAtMs = 0L
    /** The mode before the display went away, and what the glasses said after it. */
    private var modeBeforeLoss: Int? = null
    private var modeAfterLoss: Int? = null
    /** Held until the display is back: whether the film goes on then. */
    var playsWhenBack = false

    /** What the glasses were last switched for by themselves: once is a help, twice is a fight. */
    private var autoSwitchedFor3d = false

    private val modeCheck = Runnable { checkGlassesMode() }

    /**
     * The picture needs both eyes, and the glasses show one: switch them, or say how to. This is
     * done once per film and choice of layout, so whoever puts the glasses back to 2D has it so.
     */
    fun matchToPicture() {
        // A desktop has no layout of its own: the PC follows the glasses, never the other way.
        if (isPcLink) return
        if (!film.needsBothEyes) {
            // Between two presentations the layout is worked out for the phone, and that says nothing.
            if (presentation != null && lostAtMs == 0L) autoSwitchedFor3d = false
            return
        }
        if (presentation == null || modesToTry != null || lostAtMs != 0L || autoSwitchedFor3d) return
        // What is known so far may be about another film. Asked again when this one has opened.
        if (!film.isKnown()) return
        // Right already. From here on 2D is somebody's choice, made with the glasses' own button.
        if (isWide()) {
            autoSwitchedFor3d = true
            return
        }
        if (!film.isSurelyPair()) return
        autoSwitchedFor3d = true
        val glasses = controller
        val modes = glasses?.offeredModes().orEmpty()
        if (glasses?.currentState() == GlassesController.ConnectionState.Connected && modes.isNotEmpty()) {
            modeToRestore = glasses.lastMode()
            isQuietSwitch = false
            switchGlasses(GlassesModeSwitch.modesFor(stereo = true, modes), wide = true)
        } else explainGlassesNot3d()
    }

    /** How often this session of PC Link may still ask for the glasses' mode; 0 once the rate is seen to. */
    private var pcRateTries = PC_RATE_TRIES
    private val pcRateRetry = Runnable { setPcRate() }

    /** The switch in progress is about the rate only, and nobody asked for it: a failure is not told. */
    private var isQuietSwitch = false

    /** The rate picked during a desktop, until the glasses have shown a picture in it. */
    private var pickedPcRate: Int? = null

    /**
     * A desktop starts at [PC_RATE] Hz, or at the rate last picked during one. On a phone that shows
     * its glasses in the rhythm of its own screen, a higher rate makes 60 pictures a second uneven.
     * Seen to once: what is switched later, with the glasses' own button too, is the user's.
     * Without a desktop, the film gets back what the last one changed.
     */
    private fun setPcRate() {
        uiHandler.removeCallbacks(pcRateRetry)
        if (!isPcLink) {
            pcRateTries = PC_RATE_TRIES
            // A film from the network at home opens sooner than the system lets anyone draw there.
            giveRateBack()
            return
        }
        val glasses = controller ?: return
        // Asked again when the panel is back.
        if (presentation == null || lostAtMs != 0L) return
        if (pcRateTries == 0 || !GlassesModeSwitch.hasRates(glasses.offeredModes())) return
        pcRateTries--
        val isLast = pcRateTries == 0
        glasses.readDisplayMode { mode ->
            if (!isPcLink || (pcRateTries == 0 && !isLast)) return@readDisplayMode
            if (mode == null || presentation == null || modesToTry != null || lostAtMs != 0L) {
                // Not opened yet, or in the middle of a switch.
                uiHandler.removeCallbacks(pcRateRetry)
                uiHandler.postDelayed(pcRateRetry, PC_RATE_RETRY_MS)
                return@readDisplayMode
            }
            pcRateTries = 0
            val wanted = GlassesModeSwitch.sameAtRate(mode, pcRate.getInt(PC_RATE_KEY, PC_RATE), glasses.offeredModes())
                ?: return@readDisplayMode
            rateSetForPc = RateSwitch(mode, wanted)
            switchRate(from = mode, to = wanted)
        }
    }

    private fun switchRate(from: Int, to: Int) {
        modeToRestore = from
        isQuietSwitch = true
        switchGlasses(listOf(to), GlassesProtocol.is3DMode(to))
    }

    /** Which film has opened, by its [Film.generation]. */
    private var openedFilm: Long? = null

    /** The film has opened, and its shape is known. */
    fun onFilmOpened() {
        openedFilm = film.generation
        matchToPicture()
        giveRateBack()
    }

    /** The first film after a desktop gets the rate from before it, if the glasses are still as they were left. */
    private fun giveRateBack() {
        val switched = rateSetForPc ?: return
        if (isPcLink || openedFilm != film.generation) return
        // A film on its way to 3D gets the best rate there is anyway.
        if (presentation == null || modesToTry != null || lostAtMs != 0L) return
        val glasses = controller ?: return
        val generation = film.generation
        // Asked, not remembered: they have a button of their own.
        glasses.readDisplayMode { mode ->
            // No answer, or no moment for it: asked again with the next picture on the glasses.
            if (mode == null || rateSetForPc !== switched || generation != film.generation ||
                isPcLink || presentation == null || modesToTry != null || lostAtMs != 0L
            ) return@readDisplayMode
            rateSetForPc = null
            if (mode == switched.now && switched.before in glasses.offeredModes()) switchRate(from = mode, to = switched.before)
        }
    }

    private val pcRate get() = activity.getSharedPreferences(PC_RATE_PREFS, Context.MODE_PRIVATE)

    /** Tries [modes] one after the other until the glasses are in 3D ([wide]), or in 2D. */
    private fun switchGlasses(modes: List<Int>, wide: Boolean) {
        val glasses = controller
        val mode = modes.firstOrNull()
        uiHandler.removeCallbacks(modeCheck)
        wantedPanel3d = wide
        if (glasses == null || mode == null) {
            onSwitchFailed()
            return
        }
        modesToTry = modes.drop(1)
        modeRequestedAtMs = SystemClock.uptimeMillis()
        panelBrand = glasses.currentBrand() ?: panelBrand
        Log.i("XPlayer2", "Switching the glasses to 0x${mode.toString(16)}")
        val seq = ++switchSeq
        glasses.setDisplayMode(mode) { ok ->
            if (activity.isFinishing || activity.isDestroyed || seq != switchSeq) return@setDisplayMode
            if (ok) {
                PlayerLink.remote?.syncControls()
                uiHandler.postDelayed(modeCheck, MODE_CHECK_MS)
            } else {
                modeRequestedAtMs = 0L
                // RayNeo is opened by the first command that needs it, after a question to the user.
                if (glasses.currentBrand() == GlassesController.Brand.RAYNEO && glasses.requestRayneoControl(mode) {
                        if (activity.isFinishing || activity.isDestroyed) return@requestRayneoControl
                        wantedPanel3d = wide
                        modesToTry = modes.drop(1)
                        modeRequestedAtMs = SystemClock.uptimeMillis()
                        uiHandler.postDelayed(modeCheck, MODE_CHECK_MS)
                    }
                ) {
                    modesToTry = null
                } else switchGlasses(modes.drop(1), wide)
            }
        }
    }

    /** Some time after a command: did the glasses take it? A model may lack a mode of its list. */
    private fun checkGlassesMode() {
        val rest = modesToTry ?: return
        if (lostAtMs != 0L) {
            tryNextModeWhileAway(rest)
            return
        }
        if (presentation == null || activity.isFinishing || activity.isDestroyed) {
            modesToTry = null
            return
        }
        controller?.refreshDisplayMode()
        val wide = wantedPanel3d
        if (wide == null) {
            modesToTry = null
            return
        }
        if (isWide() == wide) {
            pickedPcRate?.let { pcRate.edit().putInt(PC_RATE_KEY, it).apply() }
            pickedPcRate = null
            modesToTry = null
            modeToRestore = null
            modeRequestedAtMs = 0L
            PlayerLink.remote?.syncControls()
            matchToPicture() // another film may have been opened meanwhile
            giveRateBack()
        } else if (wide && rest.isEmpty() && isFallbackPicture()) backFrom3d()
        else switchGlasses(rest, wide)
    }

    private fun isFallbackPicture(): Boolean = try {
        presentation?.display?.mode?.let { GlassesModeSwitch.isFallbackPicture(it.physicalWidth, it.physicalHeight) } == true
    } catch (_: Throwable) {
        false
    }

    /**
     * The glasses are in 3D, and the phone cannot send them a picture for it: they are black. Back to
     * 2D, which did work, and say why.
     */
    private fun backFrom3d() {
        val display = presentation?.display
        val size = display?.mode?.let { "${it.physicalWidth}x${it.physicalHeight}" }
        Log.w("XPlayer2", "No 3D picture from this phone: '${display?.name}' came up as $size")
        com.teleteh.xplayer2.util.Diagnostics.problem(
            "no_3d_picture", "'${com.teleteh.xplayer2.util.Diagnostics.screenName(display)}' came up as $size"
        )
        modeToRestore = null
        isQuietSwitch = true
        AppNotice.show(activity, R.string.glasses_no_3d_from_phone, Toast.LENGTH_LONG)
        switchGlasses(GlassesModeSwitch.modesFor(stereo = false, controller?.offeredModes().orEmpty()), wide = false)
    }

    /**
     * The command was taken, and no display came back: the phone, the cable or a hub cannot carry
     * that mode. One more is tried, and then the glasses get the mode back that did work.
     */
    private fun tryNextModeWhileAway(rest: List<Int>) {
        val away = SystemClock.uptimeMillis() - lostAtMs
        if (away < NO_PICTURE_MS || findPanel() != null) {
            uiHandler.postDelayed(modeCheck, PANEL_POLL_MS)
            return
        }
        val before = modeToRestore ?: return
        if (!GlassesController.anyAttached(activity)) return
        val next = rest.firstOrNull()
        if (next == null) modeToRestore = null
        Log.w("XPlayer2", "No display in the new mode")
        pickedPcRate = null
        switchGlasses(if (next != null) listOf(next) else listOf(before), wantedPanel3d ?: return)
    }

    private fun onSwitchFailed() {
        pickedPcRate = null
        modesToTry = null
        modeToRestore = null
        if (lostAtMs != 0L) return // nothing to look at, and the reconcile decides
        modeRequestedAtMs = 0L
        if (isQuietSwitch) return
        if (wantedPanel3d == true) explainGlassesNot3d()
        else AppNotice.show(activity, R.string.glasses_send_failed, Toast.LENGTH_SHORT)
    }

    /** Counts the commands: the outcome of an earlier one must not undo a later one. */
    private var switchSeq = 0

    /** What the last command was for: 3D or 2D. The user's pick need not be what the film would like. */
    private var wantedPanel3d: Boolean? = null

    /** The mode with a picture, from before the switch in progress. */
    private var modeToRestore: Int? = null

    /** Whose panel it is. After a cable is pulled nobody can say any more. */
    private var panelBrand: GlassesController.Brand? = null

    /** The remote's own copy of the mode picker on the main screen. */
    fun showMenu(host: Activity) {
        val glasses = controller ?: return
        if (host.isFinishing || host.isDestroyed) return
        GlassesController.attachedSelfManagedLabel(activity)?.let { label ->
            XbxGuide.show(host, label, offerHide = false)
            return
        }
        val modes = glasses.offeredModes()
        if (modes.isEmpty()) return
        if (glasses.currentState() == GlassesController.ConnectionState.NeedsPermission) {
            glasses.requestPermissionAgain()
            return
        }
        val generation = film.generation
        Sbs3dDialog.builder(host)
            .setTitle(R.string.glasses_mode_title)
            .setItems(modes.map { glasses.modeLabel(host, it) }.toTypedArray()) { _, which ->
                chooseGlassesMode(modes[which], generation)
            }
            .setNegativeButton(R.string.common_cancel, null)
            .show()
    }

    /**
     * The modes to list in place, or null when [showMenu] has to take over: glasses that
     * switch themselves, a missing USB permission, or nothing to offer.
     */
    fun modeChoices(host: Activity): List<GlassesModeChoice>? {
        val glasses = controller ?: return null
        if (GlassesController.attachedSelfManagedLabel(activity) != null) return null
        val modes = glasses.offeredModes()
        if (modes.isEmpty()) return null
        if (glasses.currentState() == GlassesController.ConnectionState.NeedsPermission) return null
        val wide = isWide()
        val current = glasses.lastMode().takeIf { GlassesProtocol.is3DMode(it) == wide }
        val generation = film.generation
        return modes.map { mode ->
            GlassesModeChoice(glasses.modeLabel(host, mode), mode == current) {
                chooseGlassesMode(mode, generation)
            }
        }
    }

    private fun chooseGlassesMode(mode: Int, generation: Long) {
        if (generation != film.generation || activity.isFinishing || activity.isDestroyed) return
        val glasses = controller ?: return
        autoSwitchedFor3d = true
        if (lostAtMs == 0L) modeToRestore = glasses.lastMode()
        isQuietSwitch = false
        keepRate()
        pcRateTries = 0
        pickedPcRate = GlassesProtocol.refreshRate(mode).takeIf { isPcLink && GlassesModeSwitch.hasRates(glasses.offeredModes()) }
        switchGlasses(listOf(mode), GlassesProtocol.is3DMode(mode))
    }

    /** The name of the mode the glasses are in, or null when the remote has nothing to offer. */
    fun modeLabel(): String? {
        if (presentation == null) return null
        if (GlassesController.attachedSelfManagedLabel(activity) == null && controller?.offeredModes().isNullOrEmpty()) return null
        val wide = isWide()
        val glasses = controller
        // The panel is the truth, the mode adds the refresh rate when it agrees with it.
        val mode = glasses?.lastMode()?.takeIf { GlassesProtocol.is3DMode(it) == wide && it in glasses.offeredModes() }
        return if (mode != null) glasses.modeLabel(activity, mode)
        else activity.getString(if (wide) R.string.glasses_mode_3d_plain else R.string.glasses_mode_2d_plain)
    }

    /**
     * The display with the picture has gone. Hold the film, or the PC Link session, until it is
     * clear why.
     */
    private fun onPanelRemoved() {
        if (lostAtMs != 0L || presentation == null) return
        lostAtMs = SystemClock.uptimeMillis()
        pcLink.applyAudioMute()
        modeAfterLoss = null
        modeBeforeLoss = controller?.lastMode()
        holdFilm(lostAtMs)
        val lostAt = lostAtMs
        // Twice: at the start of a change the glasses may still name the old mode, or not answer.
        // So the old mode counts only when the second answer has it as well, or there is none.
        var first: Int? = null
        for (delay in MODE_READ_DELAYS_MS) uiHandler.postDelayed({
            if (lostAtMs != lostAt) return@postDelayed
            controller?.readDisplayMode { mode ->
                if (lostAtMs != lostAt) return@readDisplayMode
                if (delay == MODE_READ_DELAYS_MS.last()) modeAfterLoss = mode ?: modeAfterLoss ?: first
                else if (mode != modeBeforeLoss) modeAfterLoss = mode
                else first = mode
            }
        }, delay)
    }

    /** @return true while the missing display may still be glasses that change their mode. */
    private fun waitsForPanel(): Boolean {
        if (lostAtMs == 0L) return false
        val now = SystemClock.uptimeMillis()
        val brand = panelBrand ?: controller?.currentBrand() ?: GlassesController.attachedModels(activity).keys.firstOrNull()
        val verdict = GlassesModeSwitch.judge(
            brand = brand,
            requestedAgoMs = if (modeRequestedAtMs == 0L) null else now - modeRequestedAtMs,
            lostAgoMs = now - lostAtMs,
            usbAttached = GlassesController.anyAttached(activity),
            modeBefore = modeBeforeLoss,
            modeNow = modeAfterLoss,
        )
        return verdict == GlassesModeSwitch.Verdict.WAIT
    }

    /** The film is on the glasses again: go on from the same place. */
    private fun onPanelBack() {
        panelBrand = controller?.currentBrand() ?: panelBrand
        // To know a change of mode from glasses taken off, their mode has to be known beforehand.
        if (lostAtMs == 0L) {
            controller?.refreshDisplayMode()
            return
        }
        Log.i("XPlayer2", "The glasses are back after ${SystemClock.uptimeMillis() - lostAtMs} ms")
        screenOff = false
        lostAtMs = 0L
        pcLink.applyAudioMute()
        // Until the check below, the display may go once more.
        if (modesToTry == null) modeRequestedAtMs = 0L
        // Behind the lock screen it still waits, see [onPanelOn].
        if (playsWhenBack && !sleep.isHolding) {
            playsWhenBack = false
            film.player?.play()
        }
        controller?.refreshDisplayMode()
        if (modesToTry != null) {
            uiHandler.removeCallbacks(modeCheck)
            uiHandler.postDelayed(modeCheck, MODE_CHECK_BACK_MS)
        } else matchToPicture() // the film may have turned out to be 3D meanwhile
        PlayerLink.remote?.syncControls()
    }

    /** Another film, or none: forgets the switch in progress, and the hold unless the display is away just now. */
    fun forgetModeSwitch() {
        wear.forget()
        playsWhenBack = false
        noisyPauseAtMs = 0L
        autoSwitchedFor3d = false
        explainWhenRemoteIsUp = false
        // Another film opened while the display is away or dark waits for it just the same.
        if (presentation != null && isHolding && !activity.isDestroyed) return
        sleep.forget()
        uiHandler.removeCallbacks(modeCheck)
        modesToTry = null
        modeToRestore = null
        wantedPanel3d = null
        switchSeq++
        pickedPcRate = null
        // [modeRequestedAtMs] stays: the display may still go for a command that has been sent.
        lostAtMs = 0L
        pcLink.applyAudioMute()
    }

    private var explainWhenRemoteIsUp = false

    fun onRemoteResumed() {
        if (!explainWhenRemoteIsUp) return
        explainWhenRemoteIsUp = false
        if (presentation != null && !isWide()) explainGlassesNot3d()
    }

    /**
     * Tell the user that a 3D picture is on glasses in 2D, when the app cannot switch them itself.
     * Shown on whichever activity is in front (the remote, when the picture is on the glasses).
     */
    private fun explainGlassesNot3d() {
        // The remote is about to cover the player's window, and a dialog on it with it.
        if (presentation != null && film.remoteInFront() == null) {
            explainWhenRemoteIsUp = true
            return
        }
        val host: Activity = film.remoteInFront() ?: activity
        if (host.isFinishing || host.isDestroyed) return
        // xbx a01 / a01+ switch with their own X button: the generic text does not say how, and the
        // longer guide must not vanish after 5 s, so it stays until OK.
        GlassesController.attachedSelfManagedLabel(activity)?.let { label ->
            XbxGuide.show(host, label, offerHide = false)
            return
        }
        val rayneo = GlassesController.attachedModels(activity).containsKey(GlassesController.Brand.RAYNEO)
        try {
            Sbs3dDialog.builder(host)
                .setMessage(if (rayneo) R.string.glasses_rayneo_manual else R.string.glasses_not_3d_warning)
                .setPositiveButton(android.R.string.ok, null)
                .show()
        } catch (t: Throwable) {
            // A dying host window must never take playback down with it.
            Log.w("XPlayer2", "glasses-not-3D warning failed to show: ${t.message}")
        }
    }

    /** The modes before and after a switch that was about the rate only. */
    private class RateSwitch(val before: Int, val now: Int)

    companion object {
        /** Outlives the player: a desktop and the film after it may have one each. */
        private var rateSetForPc: RateSwitch? = null

        /** Whoever picks a mode, here or on the main screen, has it for the next film as well. */
        fun keepRate() {
            rateSetForPc = null
        }

        private const val PC_RATE = 60
        private const val PC_RATE_PREFS = "pc_link_glasses"
        private const val PC_RATE_KEY = "rate"
        private const val PC_RATE_TRIES = 3
        private const val PC_RATE_RETRY_MS = 1_000L

        /** As wide as two 16:9 screens side by side, or nearly. */
        const val ULTRAWIDE_ASPECT = 3.2f

        /**
         * Whether the desktop is hung in the world instead of filling the panel.
         *
         * Off until the spaces mode exists — see [show]. This is a build constant rather than a
         * setting on purpose: a half-built mode behind a switch is a support burden, and the honest
         * state today is "not yet".
         */
        private const val SPACES_MODE = false

        // Android 17 refuses a second presentation on the glasses while MainActivity's menu
        // mirror still holds them; it lets go within about a second (issue #17).
        private const val PRESENTATION_MAX_RETRIES = 12
        private const val PRESENTATION_RETRY_MS = 250L
        /** After a command that did not make the display go away. */
        private const val MODE_CHECK_MS = 4_000L
        /** Longer than any glasses known to take for a change, shorter than [GlassesModeSwitch.LIMIT_MS]. */
        private const val NO_PICTURE_MS = 5_000L
        private const val NOISY_BEFORE_LOSS_MS = 1_500L
        /** After the display has come back: its size settles a moment later. */
        private const val MODE_CHECK_BACK_MS = 800L
        private val MODE_READ_DELAYS_MS = longArrayOf(400L, 850L)
        private const val PANEL_BACK_MS = 250L
        private const val PANEL_POLL_MS = 400L
    }
}
