    package com.teleteh.xplayer2.player

import com.teleteh.xplayer2.ui.util.AppNotice
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.media.audiofx.LoudnessEnhancer
import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.content.ComponentName
import android.content.ServiceConnection
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.PixelCopy
import android.view.Surface
import android.view.SurfaceView
import android.view.WindowManager
import android.widget.Toast
import android.widget.ImageButton
import android.widget.TextView
import android.view.ViewGroup
import android.view.Display
import androidx.activity.addCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.graphics.toColorInt
import androidx.core.net.toUri
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Metadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.Tracks
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.MediaLoadData
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.decoder.ffmpeg.FfmpegLibrary
import androidx.media3.extractor.metadata.id3.TextInformationFrame
import androidx.media3.ui.PlayerView.ControllerVisibilityListener
import androidx.media3.ui.TrackSelectionDialogBuilder
import androidx.media3.ui.DefaultTrackNameProvider
import android.graphics.Typeface
import android.widget.ScrollView
import android.util.TypedValue
import com.google.android.material.button.MaterialButton
import com.teleteh.xplayer2.MainActivity
import com.teleteh.xplayer2.R
import com.teleteh.xplayer2.data.glasses.isXrealHost
import com.teleteh.xplayer2.data.FramePolicy
import com.teleteh.xplayer2.data.OpenedFilm
import com.teleteh.xplayer2.data.PlaybackProgress
import com.teleteh.xplayer2.data.PosterStore
import com.teleteh.xplayer2.data.RecentEntry
import com.teleteh.xplayer2.data.RecentStore
import com.teleteh.xplayer2.data.TrackChoice
import com.teleteh.xplayer2.data.TitleProbe
import com.teleteh.xplayer2.data.displayName
import com.teleteh.xplayer2.data.MatroskaTitle
import com.teleteh.xplayer2.data.fileNameFromDisposition
import com.teleteh.xplayer2.data.needsDisplayName
import com.teleteh.xplayer2.data.needsTagTitle
import com.teleteh.xplayer2.data.usefulTitle
import androidx.appcompat.app.AlertDialog
import com.teleteh.xplayer2.data.depth.DepthEstimator
import com.teleteh.xplayer2.data.depth.DepthFrameWorker
import com.teleteh.xplayer2.data.depth.DepthModelManager
import com.teleteh.xplayer2.data.depth.DepthThermalGovernor
import com.teleteh.xplayer2.data.glasses.GlassesController
import com.teleteh.xplayer2.data.glasses.GlassesPresence
import com.teleteh.xplayer2.data.glasses.GlassesProtocol
import com.teleteh.xplayer2.data.network.PairingFailure
import com.teleteh.xplayer2.data.network.PcAudioFormat
import com.teleteh.xplayer2.data.network.PcLinkAuth
import com.teleteh.xplayer2.data.network.PcLinkClient
import com.teleteh.xplayer2.data.network.PcLinkInputSender
import com.teleteh.xplayer2.data.network.PcLinkPairingCrypto
import com.teleteh.xplayer2.data.network.PcLinkPairingStore
import com.teleteh.xplayer2.data.network.PcLinkState
import com.teleteh.xplayer2.data.network.PcLinkStreamConfig
import com.teleteh.xplayer2.data.network.PcVideoFrame
import com.teleteh.xplayer2.ui.Sbs3dDialog
import com.teleteh.xplayer2.ui.sheet.ChoiceSheet
import com.teleteh.xplayer2.ui.MainPages
import com.teleteh.xplayer2.ui.network.PcConnectActivity
import com.teleteh.xplayer2.ui.pclink.PcLinkRemoteActivity
import com.teleteh.xplayer2.ui.pclink.PcLinkRemotePolicy
import com.teleteh.xplayer2.ui.util.DisplayUtils
import com.teleteh.xplayer2.BuildConfig
import com.teleteh.xplayer2.util.VideoStreamExtractor
import com.teleteh.xplayer2.util.redactUrl
import com.teleteh.xplayer2.util.AutoQuality
import com.teleteh.xplayer2.util.SharedMediaUrl
import com.teleteh.xplayer2.util.WebSourceClassifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@androidx.annotation.OptIn(UnstableApi::class)
class PlayerActivity : AppCompatActivity(), GlassesStage.Occupant, PcLinkSession.Host {

    companion object {
        /** One arrow press on the seek bar. Holding the key repeats it, about 20 times a second. */
        private const val SEEK_BAR_KEY_STEP_MS = 10_000L
        private const val RESIZE_MODES = 7
        /** The controls leave a playing film after this long without a touch or a key. */
        private const val CONTROLS_TIMEOUT_MS = 3000
        /** As wide as two 16:9 screens side by side, or nearly. */
        private const val ULTRAWIDE_ASPECT = 3.2f
        private val VOLUME_BOOST_STEPS_MB = intArrayOf(0, 600, 1200, 1800, 2400)

        /**
         * Whether the desktop is hung in the world instead of filling the panel.
         *
         * Off until the spaces mode exists — see [tryShowExternalPresentation]. This is a build
         * constant rather than a setting on purpose: a half-built mode behind a switch is a
         * support burden, and the honest state today is "not yet".
         */
        const val SPACES_MODE = false

        // What the viewer chose about the sound.
        const val SOUND_PREFS = "audio"
        // Android 17 refuses a second presentation on the glasses while MainActivity's menu
        // mirror still holds them; it lets go within about a second (issue #17).
        const val PRESENTATION_MAX_RETRIES = 12
        const val PRESENTATION_RETRY_MS = 250L
        const val HEAD_LOCK_PREFS = "head_lock"
        const val HEAD_LOCK_MODE_KEY = "mode"
        const val HEAD_LOCK_SCALE_KEY = "scale"
        const val HEAD_LOCK_TILT_KEY = "tilt_with_head"
        const val HEAD_LOCK_CURVED_KEY = "curved"
        const val HEAD_LOCK_OFF = 0
        const val HEAD_LOCK_PINNED = 1
        const val HEAD_LOCK_FOLLOW = 2
        const val IMU_OWNER = "player"
        const val IMU_KEEPALIVE_MS = 2000L
        const val AUDIO_ROUTE_SETTLE_MS = 700L
        const val AUDIO_ROUTE_WATCH_MS = 2_000L

        /** The subwoofer channel of a surround film, mixed into both ears. */
        const val SUBWOOFER_KEY = "subwoofer"
        /** The language of the audio track picked by hand last, in any film. */
        const val AUDIO_LANGUAGE_KEY = "audio_language"
        const val EXTRA_START_POSITION_MS = "start_position_ms"
        const val EXTRA_TITLE = "title"
        /** The title and the start are what was kept, not what the source says now. */
        const val EXTRA_FROM_HISTORY = "from_history"
        /** A poster the source named for this film; read only from an intent of our own. */
        const val EXTRA_POSTER_URL = "poster_url"
        /** Set by a list of films that stays open below the player: Back returns to it. */
        const val EXTRA_FROM_LIST = "from_list"

        /** How far into a file its title is looked for: it comes before the film itself. */
        private const val TITLE_HEAD_BYTES = 256 * 1024
        private const val TITLE_READ_BYTES = 16 * 1024
        // Durable identity for the Recent list when the played URI is ephemeral (e.g. a Yandex Disk
        // signed download href that expires). Recents are keyed/restored by this instead.
        const val EXTRA_RECENT_URI = "recent_uri"
        private const val PROGRESS_AUTOSAVE_MS = 20_000L
        /** How often a film that still has no picture is looked at for one. */
        private const val PICTURE_CHECK_MS = 5_000L
        /** By then the search for a stereo pair has its answer, where there is a search. */
        private const val PICTURE_SETTLE_MS = 15_000L
        /** The long side of the frame kept as a film's picture. */
        private const val PICTURE_LONG_SIDE = 640
        // Pre-resolved selectable qualities (parallel String[] arrays, highest first) — Yandex Disk
        // hands its per-quality HLS renditions straight to the quality menu (no in-player extraction).
        const val EXTRA_STREAM_LABELS = "stream_labels"
        const val EXTRA_STREAM_URLS = "stream_urls"

        // Lazy-3D depth→stereo strength (max per-eye UV shift as a fraction of frame width).
        // Single tuning knob: higher = more "pop" but a wider disocclusion smear at object
        // edges; lower = gentler 3D with cleaner edges. iw3 default-ish is ~0.02; we run a bit
        // softer for comfort on a synthesised (mono-depth) pair. The least the viewer can choose.
        const val LAZY3D_DIVERGENCE = 0.015f
        private const val LAZY3D_PREFS = "lazy3d"
        private const val LAZY3D_STRENGTH_KEY = "strength_percent"
        // Default loudness boost (millibels; +6 dB) for new ONLINE clips — online streams are often
        // quiet cinema mixes (~ -20 LUFS vs ~ -14 of streaming apps). User-overridable per clip.
        const val DEFAULT_ONLINE_BOOST_MB = 600

        /**
         * Opens the library from the player or its remote. A task that a link from another app began
         * is left for a new one: the system answers the same link with "that task is already here", brings it
         * up as it is, and the library would show instead of the film.
         */
        fun libraryIntent(activity: android.app.Activity): Intent {
            val library = Intent(activity, MainActivity::class.java)
            // As the launcher starts it, so that its icon later finds this task and not a second one.
            return if (begunByLink(activity)) library.setAction(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
            else library.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }

        private fun begunByLink(activity: android.app.Activity): Boolean =
            taskOf(activity)?.baseIntent?.component?.className == PlayerActivity::class.java.name

        private fun taskOf(activity: android.app.Activity): android.app.ActivityManager.RecentTaskInfo? = runCatching {
            activity.getSystemService(android.app.ActivityManager::class.java).appTasks
                .mapNotNull { it.taskInfo }.firstOrNull { it.taskId == activity.taskId }
        }.getOrNull()

        // Current instance for remote control access. Newest of the live ones rather than "the
        // last one created": a second PlayerActivity is routine (see LiveInstances and
        // GlassesStage), and the throwaway one the playback notification's own body intent creates
        // used to take this with it when it finished — leaving the notification's Stop button
        // stopping nothing and the film remote closing itself over a player that was still there.
        private val liveInstances = LiveInstances<PlayerActivity>()
        val currentInstance: PlayerActivity? get() = liveInstances.newest

        // --- PC Link ---
        // Fallbacks only: the ports actually used are the ones the server advertised in its
        // discovery reply and carried on the intent (the spec forbids hardcoding them).
        private const val DEFAULT_CONTROL_PORT = 48631
        private const val DEFAULT_VIDEO_PORT = 48632
        private const val PCLINK_DEBUG_INTERVAL_MS = 500L
        private const val PCLINK_NOTE_INTERVAL_MS = 1_000L
        private const val PC_CHIPS_AWAKE_MS = 6000L
        // How long a client outlives its session so its farewell `set_audio` can leave. See
        // [disconnectPcLink].
        private const val PCLINK_FAREWELL_MS = 300L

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

    // ------------------------------------------------------------------------------------------
    // GlassesStage.Occupant — one screen, one thing on it
    // ------------------------------------------------------------------------------------------

    override val glassesUse: GlassesStage.Use
        get() = when {
            isPcLinkMode -> GlassesStage.Use.PC_LINK
            // `sourceUri` outlives the ExoPlayer across a backgrounding (onStop releases the player
            // and onStart rebuilds it), so it — not `player` — is what "this activity is showing a
            // film" actually means.
            sourceUri != null -> GlassesStage.Use.LOCAL_VIDEO
            else -> GlassesStage.Use.NOTHING
        }

    /**
     * Something else is taking the glasses. End what this activity is showing and get out of the
     * way — including the window, because a player left in the back stack with nothing to play is
     * a screen the user can return to that lies about what is happening.
     */
    override val holdsPanel: Boolean get() = presentation != null

    override fun releaseGlasses() {
        if (isPcLinkMode) exitPcLink()
        stopLocalPlayback()
        dismissPresentation()
        leave()
    }

    /**
     * Tears down the ExoPlayer side and everything hanging off it. Not a lifecycle callback: this
     * is "there is no longer a film here", which `onStop` deliberately does not mean.
     */
    private fun stopLocalPlayback() {
        // The position is worth keeping even when the film is being taken away rather than closed.
        saveProgress()
        stopLazy3d()
        // Same order and the same reason as onNewIntent's teardown: the LoudnessEnhancer goes
        // first, because the system has been seen leaving the effect alive after its audio session
        // dies and locking the glasses' USB output for every other app.
        releaseLoudnessEnhancer()
        try { player?.clearVideoSurface() } catch (_: Throwable) { }
        try { player?.release() } catch (_: Throwable) { }
        player = null
        foldDown = null
        trackSelector = null
        resolvedStreamUri = null
        streamVariants = emptyList()
        selectedVariantIndex = 0
        autoFailed = false
        currentResolvedTitle = null
        sourceUri = null
        recentKeyUri = null
        stopPlaybackService()
    }

    /** The library would come up over the list, and hide it. */
    internal val openedFromList: Boolean get() = intent.getBooleanExtra(EXTRA_FROM_LIST, false)

    private fun navigateBackToPrimary() {
        // PC Link goes back where it came from — the PC picker — not to the media library.
        if (isPcLinkMode) {
            val pcIntent = Intent(this, PcConnectActivity::class.java)
                .putExtra(PcConnectActivity.EXTRA_PCLINK_PRIMARY_SCREEN, pcLinkPrimaryScreen)
            exitPcLink()
            pcIntent.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            DisplayUtils.startOnPrimaryDisplay(this, pcIntent)
            dismissPresentation()
            finish()
            return
        }
        // Bring MainActivity to foreground on primary display then finish this player
        if (openedFromList) stopLocalPlayback() else DisplayUtils.startOnPrimaryDisplay(this, libraryIntent(this))
        // If we explicitly leave playback, dismiss the external presentation so the second screen clears
        dismissPresentation()
        leave()
    }

    private lateinit var playerView: VideoPlayerView
    private var glView: OuToSbsGlView? = null
    private var glSurface: Surface? = null
    private var presentationSurface: Surface? = null
    private var player: ExoPlayer? = null
    private val failureDialog = PlaybackFailureDialog(this)
    internal var playbackFailure: PendingPlaybackFailure? = null
        private set
    private var trackSelector: DefaultTrackSelector? = null
    private var presentation: ExternalPlayerPresentation? = null
    private var displayListener: DisplayManager.DisplayListener? = null
    // Display id the Presentation is currently shown on (-1 = none). Used to tell apart "our
    // external panel went away" from any other display event.
    private var presentationDisplayId: Int = -1
    /** The external screens that were on beside the one the film was put on. */
    private var otherPanels: Set<Int> = emptySet()

    /**
     * Where the picture goes. A film held because its panel went away waits for that panel: a
     * television that was there all along must not take it from glasses that were taken off.
     */
    private fun findPanel(): Display? {
        // Some glasses only go dark when they are taken off, and keep their display.
        val dark = presentation?.display?.let { !it.isValid || it.state == Display.STATE_OFF } == true
        return DisplayUtils.findUltraWideExternalDisplay(
            this, except = if (dark || panelLostAtMs != 0L) otherPanels else emptySet()
        )
    }

    private val uiHandler = Handler(Looper.getMainLooper())
    private var sourceUri: Uri? = null
    // Optional durable recents key (EXTRA_RECENT_URI) used when the play URI is ephemeral.
    private var recentKeyUri: Uri? = null
    private var titleCenterView: TextView? = null
    private var currentResolvedTitle: String? = null
    private var btnSbsRef: MaterialButton? = null
    private var btnShiftRef: MaterialButton? = null
    private var btnDepthRef: MaterialButton? = null
    private var btnResizeModeRef: MaterialButton? = null
    // 0=Auto, 1=16:9, 2=4:3, 3=21:9, 4=32:9, 5=1:1, 6=2.39:1
    private var resizeMode: Int = 0

    // Audio gain via LoudnessEnhancer. The boost level is per-clip (restored from / saved to
    // the clip's RecentEntry), held here for the currently playing item.
    private var loudnessEnhancer: LoudnessEnhancer? = null
    private var loudnessLevel: LoudnessLevelAudioProcessor? = null
    private var foldDown: StereoFolddownAudioProcessor? = null

    // Asked by the sound for every piece it plays, so not from the settings each time.
    @Volatile private var subwooferOn = false
    private var lastAudioSessionId: Int = C.AUDIO_SESSION_ID_UNSET
    private var volumeBoostMb: Int = 0

    // "Lazy 3D" — depth-based 2D->3D: TFLite depth estimation + GL backward-warp, gated by a
    // single toggle. Works on any device once the depth model is installed (see DepthEstimator).
    private var depthSession: DepthSession? = null
    private val lazy3dEnabled: Boolean get() = depthSession != null
    private val poseUiHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var depthEstimator: DepthEstimator? = null
    private var depthWorker: DepthFrameWorker? = null
    private var depthStartingWorker: DepthFrameWorker? = null
    // Effective stereo divergence for the current Lazy-3D session: the base LAZY3D_DIVERGENCE
    // scaled by the active model's divergenceScale (set when the estimator loads).
    private var lazy3dDivergence = LAZY3D_DIVERGENCE
    private var lazy3dModelScale = 1f
    private var pendingDepthTick: Runnable? = null
    // Thermal-aware depth throttling (see DepthThermalGovernor): lives exactly as long as the
    // depth worker; the depth tick polls it and applies the rate to the active GL view.
    private var depthThermal: DepthThermalGovernor? = null
    // Governor level last seen by the tick (escalation-edge detection for the user hint) and
    // when the hint was last shown, so a bouncing thermal sensor can't spam toasts.
    private var depthThermalSeen = DepthThermalGovernor.Level.FULL
    private var depthThermalToastMs = 0L
    // Timestamp of the depth map most recently pushed to the GL view by the depth tick. Reset on
    // view switches so the (possibly thermally-frozen) latest map is re-sent to the new view.
    private var depthTickLastTs = 0L
    // Startup runs off the main thread (GPU model load is slow), so this flags the in-flight
    // phase and drives the remote's "starting…" indicator.
    @Volatile private var depthStarting: Boolean = false
    // When Lazy 3D was last switched on (System.nanoTime). Used to time-bound the "Starting"
    // state so the remote's button can't stay disabled forever if startup stalls.
    @Volatile private var lazy3dEnabledAtNanos: Long = 0L
    private val lazy3dStartupGraceMs = 4000L
    // Model-download progress (0..99) shown on the Lazy-3D button; -1 when not downloading.
    @Volatile private var lazy3dDownloadPct: Int = -1

    /** Coarse Lazy-3D lifecycle for the remote UI: off / spinning up / live. */
    enum class Lazy3dStatus { Off, Starting, Active }

    /** The sheet of tracks, qualities or depth that is open, if one is. */
    private var menuSheet: ChoiceSheet? = null
    // Debug flag: whether vertical SBS shift is enabled (not persisted)
    private var sbsShiftEnabled: Boolean = false
    // Swapped eyes — the phone-wide preference (see StereoEyeSwap), read on create and on every
    // resume: the switch lives in the main screen's toolbar and can be flipped while a film plays
    // on the glasses behind it. The renderer is handed rendererSwapFlag(), never this directly —
    // a PC Link cast ignores it.
    private var swapEyes: Boolean = false
    // No need for reentrancy guard when we don't call show/hide inside listener
    private var lastVideoWidth: Int = 0
    /** Rotation the container asked for — an upright camera recording has one; see [SourceLayoutRule]. */
    private var lastVideoRotation = 0
    private var lastVideoHeight: Int = 0
    private var lastVideoPixelRatio = 1f
    // Source layout detected from container metadata (Media3 Format.stereoMode).
    // null means "no explicit metadata; fall back to aspect-ratio heuristic".
    private var detectedSourceStereoMode: Int? = null
    // Desired GL render config — the single source of truth, pushed to whichever glView is
    // active (the Presentation's when glasses are connected, otherwise the local one).
    private var renderSourceIsSbs: Boolean = false
    private var renderDuplicateMono: Boolean = false

    // Null means auto for the user's choice, and pending for the current detection result.
    private var manualStereoMode: StereoMode? = null
    private var resolvedStereoMode: StereoMode? = null
    private val stereoMode: StereoMode get() = resolvedStereoMode ?: StereoMode.Off

    // Active video output pipeline. GL is needed when we have to transform the picture
    // (OU→SBS, SBS source split, mono→SBS duplicate, external Presentation). For plain
    // mono playback that doesn't need any transform we route video straight into
    // PlayerView's SurfaceView, which skips an extra GL pass — lower CPU/GPU and
    // better colour fidelity (especially for HDR / wide-gamut content).
    private enum class VideoPipeline { GL, DIRECT }
    private var currentPipeline: VideoPipeline = VideoPipeline.GL
    // Foreground service for external playback
    private var playbackService: PlaybackService? = null
    private var serviceBound = false
    // True after a successful bindService() call, even before (or without) onServiceConnected —
    // the unbind obligation starts at the request, not at the connect.
    private var serviceBindRequested = false
    // True after a successful startForegroundService() call — the stop obligation exists even if
    // the companion bindService() failed outright (see stopPlaybackService's stopService fallback).
    private var serviceStartRequested = false
    // The exact GlassesController instance onCreate registered on (null if none existed then).
    private var acquiredGlasses: GlassesController? = null

    // --- Audio route ---
    // Whether surround is mixed to stereo here or goes on as it is (to a receiver, or to the
    // platform's spatialiser on headphones) is decided when the sink is set up. Devices and the
    // system's spatial sound setting change during a film, so it is asked again then.
    private val audioRouteCheck = Runnable { onAudioRouteMaybeChanged() }
    private val audioDeviceCallback = object : android.media.AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out android.media.AudioDeviceInfo>) = audioRouteChanged()
        override fun onAudioDevicesRemoved(removed: Array<out android.media.AudioDeviceInfo>) = audioRouteChanged()
    }
    private var stopSpatialWatch: () -> Unit = {}
    private var lastMultichannelSink = false

    // The platform said it would take the surround of this film and the output then failed.
    @Volatile private var spatialRefused = false
    /** The language, channels and name of the sound track that plays. */
    private var audioTrackPlayed: String? = null
    // A change of the output in the system's own switcher tells nobody, so it is looked for.
    private val audioRouteWatch = object : Runnable {
        override fun run() {
            val channels = foldDown?.surroundChannels ?: 0
            if (channels != 0) applyAudioRoute()
            uiHandler.postDelayed(this, AUDIO_ROUTE_WATCH_MS)
        }
    }

    /** The device list changes before the route and the spatialiser's view of it settle. */
    private fun audioRouteChanged() {
        uiHandler.removeCallbacks(audioRouteCheck)
        uiHandler.postDelayed(audioRouteCheck, AUDIO_ROUTE_SETTLE_MS)
    }

    /**
     * Surround goes on to the platform's spatialiser when spatial sound is on in the system and the
     * platform can do it on these headphones. Our stereo mix otherwise.
     */
    private fun spatialAudioWanted(channelCount: Int, sampleRate: Int): Boolean {
        return !spatialRefused &&
            StereoFolddownAudioProcessor.platformWillSpatialize(applicationContext, channelCount, sampleRate)
    }

    /** The surround of this film is for the platform's spatialiser, not for our mix. */
    private fun spatialiserTakesFilm(): Boolean {
        val fold = foldDown ?: return false
        val channels = fold.filmSurroundChannels
        return channels != 0 && !spatialRefused &&
            StereoFolddownAudioProcessor.platformWillSpatialize(applicationContext, channels, fold.surroundRate)
    }

    /**
     * There is a subwoofer channel to add: a surround film that is made stereo here. Asked about
     * the film and the outputs, not about the sink, which is empty while it is set up anew.
     */
    fun canAddSubwoofer(): Boolean {
        val fold = foldDown ?: return false
        // While the sink stands, what it does; the platform is asked only while it is set up anew.
        if (fold.surroundChannels != 0) return fold.foldsSurround
        return fold.filmSurroundChannels != 0 &&
            !StereoFolddownAudioProcessor.multichannelSinkAvailable(applicationContext) &&
            !spatialiserTakesFilm()
    }

    fun isSubwooferEnabled(): Boolean = subwooferOn

    /** Heard at once, and kept for all films. */
    fun setSubwooferEnabled(on: Boolean) {
        // A row of an open sheet can be older than the outputs.
        if (!canAddSubwoofer()) return
        subwooferOn = on
        getSharedPreferences(SOUND_PREFS, MODE_PRIVATE).edit().putBoolean(SUBWOOFER_KEY, on).apply()
    }

    private fun isAudioOutputFailure(error: PlaybackException) =
        error.errorCode == PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED ||
            error.errorCode == PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED

    /** ~100 ms of silence, in exchange for the sink re-deciding on the current facts. */
    private fun reconfigureAudioSink() {
        val exo = player ?: return
        val params = exo.trackSelectionParameters
        exo.trackSelectionParameters =
            params.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true).build()
        Handler(mainLooper).postDelayed({
            player?.let { p ->
                p.trackSelectionParameters =
                    p.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false).build()
            }
        }, 100)
    }

    private fun onAudioRouteMaybeChanged() {
        applyAudioRoute()
        // What a sound sheet offers follows the outputs, also where the sound stays as it is.
        refreshSoundSheets()
    }

    /**
     * The system's choice of track changes with its spatial sound, from 5.1 to stereo and back. Any
     * other track is measured from the beginning, as one picked in the list is.
     */
    private fun noticeAudioTrack(tracks: Tracks) {
        val format = tracks.groups.firstNotNullOfOrNull { group ->
            if (group.type != C.TRACK_TYPE_AUDIO) return@firstNotNullOfOrNull null
            (0 until group.length).firstOrNull(group::isTrackSelected)?.let(group::getTrackFormat)
        } ?: return // No sound while the sink is set up anew: still the same track.
        val played = "${format.language}|${format.channelCount}|${format.label}"
        if (audioTrackPlayed != null && audioTrackPlayed != played) loudnessLevel?.startOver()
        audioTrackPlayed = played
    }

    /**
     * The system's LoudnessEnhancer boosts our stereo, but of surround the front pair only, so on
     * the way to the spatialiser the boost is added to every speaker by us.
     */
    private fun onSurroundPathChanged() {
        if (isDestroyed) return
        rebindLoudnessEnhancer(player?.audioSessionId ?: return)
    }

    private fun refreshSoundSheets() {
        RemoteControlActivity.currentInstance?.syncControls()
        menuSheet?.refresh()
    }

    private fun applyAudioRoute() {
        val receiver = StereoFolddownAudioProcessor.multichannelSinkAvailable(applicationContext)
        // A receiver came or went: whatever plays, the sink is set up again.
        val receiverChanged = receiver != lastMultichannelSink
        lastMultichannelSink = receiver
        if (receiverChanged) return reconfigureAudioSink()
        val fold = foldDown ?: return
        val channels = fold.surroundChannels
        // Spatial sound makes no difference to stereo, so it is not interrupted.
        if (channels == 0) return
        val spatial = !receiver && spatialAudioWanted(channels, fold.surroundRate)
        val mixHere = !receiver && !spatial
        if (mixHere != fold.foldsSurround || spatial != fold.handsToSpatializer) reconfigureAudioSink()
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            playbackService = (binder as? PlaybackService.LocalBinder)?.getService()
            serviceBound = true
            // Start foreground if we have a player and presentation
            if (presentation != null) {
                player?.let { playbackService?.startForegroundPlayback(it, currentResolvedTitle) }
            }
        }
        override fun onServiceDisconnected(name: ComponentName?) {
            playbackService = null
            serviceBound = false
        }
    }
    // Resolved stream URL (may differ from sourceUri for ok.ru, vkvideo, etc.)
    private var resolvedStreamUri: Uri? = null
    // For YouTube (separate video+audio adaptive streams): the audio URL to merge with the video, and
    // any extra request headers (the YouTube client UA) the stream CDN needs.
    private var resolvedAudioUri: Uri? = null
    private var extractedHeaders: Map<String, String>? = null
    private var extractedTitle: String? = null
    private var extractedPoster: String? = null
    // Flag to prevent premature player initialization during stream extraction
    private var isExtractingStream: Boolean = false
    private var extractionJob: Job? = null
    private var sourceGeneration = 0L
    /** This source got as far as a picture or sound. */
    private var sourceOpened = false
    /** See [settleSaved]. */
    private var savedSettled = false
    private var resumePlayWhenReady = true
    private var pausedForLifecycle = false
    private var resumePositionMs: Long? = null
    /** Wall clock of a position restored from saved state, null for one this instance measured. */
    private var resumeSavedAtMs: Long? = null
    /** [recentKeyUri] from saved state: after process death the intent's internal mark is void. */
    private var restoredRecentKey: String? = null
    /** [onNewIntent] has replaced the intent this activity was started with. */
    private var intentReplaced = false
    // Picked by hand for this film, kept in its history entry.
    private var pickedAudio: TrackChoice? = null
    private var pickedText: TrackChoice? = null
    /** The two above belong to the film that is open, and the history may be behind them. */
    private var picksKnown = false
    /** The tracks of a newly loaded source are not chosen yet: a pick names a group of the old one. */
    private var tracksDue = true
    private var foldPlayerLayout: com.teleteh.xplayer2.ui.fold.FoldPlayerLayout? = null

    // Selectable stream qualities for the current source (VK/OK.ru), highest first. Empty for
    // local files / single-URL streams — the quality picker is hidden unless this has ≥2 entries.
    // The default selection is index 0 (the highest), which is what already plays.
    private var streamVariants: List<VideoStreamExtractor.StreamVariant> = emptyList()
    private var selectedVariantIndex: Int = 0
    private var btnQualityRef: MaterialButton? = null
    /** "Auto" did not play this film: from then on it opens as a file. */
    private var autoFailed = false
    /** The chosen quality has played since it was chosen. */
    private var variantPlayed = false

    // --- PC Link (M1): the PC streams its desktop here, so there is no media item and no
    // ExoPlayer at all — a socket feeds MediaCodec, which renders into the same GL surface the
    // file path uses. Everything below is null/0 in every other mode; [isPcLinkMode] is the switch.
    private var pcLinkHost: String? = null
    private var pcLinkControlPort: Int = 0
    private var pcLinkVideoPort: Int = 0
    private var pcLinkServerName: String = ""
    /** The PC's identity fingerprint, when [PcConnectActivity] paired or re-authenticated with it. */
    private var pcLinkServerId: String? = null
    /** This session has used a stored pairing. Set on the client's IO thread, see [pcLinkAuth]. */
    @Volatile private var pcLinkWasPaired = false
    /** A `unknown_client` refusal waiting to hand the user back to [PcConnectActivity]. */
    private var pcLinkRepairPending = false
    // Built on demand from the PC Link client's IO thread (see [pcLinkAuth]), read from there only.
    @Volatile private var pcLinkStore: PcLinkPairingStore? = null
    private var pcLinkClient: PcLinkClient? = null
    // Read from the network reader thread (onVideoFrame), so volatile.
    @Volatile private var pcDecoder: PcStreamDecoder? = null
    private var pcLinkConfig: PcLinkStreamConfig? = null
    private var pcLinkSourceIsSbs = false
    private var pcVideoWidth = 0
    private var pcVideoHeight = 0
    // The PC's system audio, when the server negotiated any. Null the whole time `config.audio`
    // is absent, which is exactly the pre-audio behaviour. Read from the network reader thread.
    @Volatile private var pcAudio: PcAudioPlayer? = null
    /** The user's mute choice, kept across reconnects and format changes within one session. */
    private var pcAudioMuted = false
    /**
     * The PC's own answer to "do you have sound for us", as its last `config` gave it. A separate
     * fact from [pcAudio] being alive, because our own mute is acknowledged by a `config` with no
     * audio and so destroys the track — see [PcLinkAudioRouting], which owns both rules.
     */
    private var pcAudioOffered = false
    private var pcStatusView: TextView? = null
    private var pcAudioButton: TextView? = null
    private var pcDebugView: TextView? = null
    /** Holds the three above and draws them once for each eye when the glasses are the only screen. */
    private var pcOverlay: View? = null
    private var pcDebugTicker: Runnable? = null
    /** pts of the last frame the decoder actually rendered, for the A/V skew readout. */
    @Volatile private var pcLastRenderedPtsUs = 0L
    /** The status line shows a decoder error; the next rendered frame takes it down. */
    @Volatile private var pcDecoderErrorShown = false
    // Latency estimate. The server's pts_us is on ITS monotonic clock, so an absolute delay is not
    // computable; the running minimum of (our clock - pts) is the best-case one-way delay of this
    // session, and what we show is how far above that floor we currently are.
    @Volatile private var pcLatencyFloorUs = Long.MAX_VALUE
    @Volatile private var pcLatencyUs = 0L
    private var pcStatsAtMs = 0L
    private var pcStatsFrames = 0L
    private var pcStatsBytes = 0L
    private var pcStatsFps = 0f
    private var pcStatsMbps = 0f
    /** Identifies this session to readers that keep history across readings — see [PcLinkSession]. */
    private var pcSessionId = 0L
    /** Last state the client reported, so the tab can say "connecting" rather than draw a zero. */
    private var pcLinkLink = PcLinkSession.Link.CONNECTING

    /** True once this activity was launched (or re-launched) with the PC Link extras. */
    private val isPcLinkMode: Boolean get() = pcLinkHost != null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent?.action == PlaybackService.ACTION_REOPEN) {
            // The film can be in the task of another app that opened it, where the notification does
            // not reach it. Opening the library instead would end it.
            currentInstance?.takeIf { it.holdsPanel }?.let {
                it.showRemoteControlFront()
                finish()
                return
            }
            // A notification left after process death has no media source to restore.
            startActivity(Intent(this, MainActivity::class.java))
            finish()
            return
        }
        // The system recreates the activity with its first intent, although a later one may have
        // replaced the film: that one is in the saved state.
        restoredIntent(savedInstanceState)?.let { intentReplaced = true; setIntent(it) }
        // If it could not be read back, what was saved for the later film must not be applied to the
        // first one, and neither may the start position that came with that first intent.
        savedInstanceState?.let {
            if (it.getString("playback.source") != sourceFromIntent(intent)?.toString()) {
                intent?.removeExtra(EXTRA_START_POSITION_MS)
                return@let
            }
            resumePlayWhenReady = it.getBoolean("playback.playWhenReady", true)
            if (it.containsKey("playback.position")) {
                resumePositionMs = it.getLong("playback.position")
                resumeSavedAtMs = it.getLong("playback.savedAt")
            }
            if (it.getBoolean("playback.picksKnown")) {
                pickedAudio = TrackChoice.parse(it.getString("playback.pickedAudio"))
                pickedText = TrackChoice.parse(it.getString("playback.pickedText"))
                picksKnown = true
            }
            restoredRecentKey = it.getString("playback.recentKey")
        }
        liveInstances.add(this)
        // Scoped to the activity's whole life, not to onStart/onStop: a player whose picture is on
        // the glasses keeps running while this window is stopped (see onStop), and that is exactly
        // the instance a later claim has to be able to find.
        GlassesStage.register(this)
        // Same scope, same reason: the PC-Mirror tab reads the session's numbers off this instance
        // while its own window is stopped behind the phone's UI.
        PcLinkSession.register(this)

        // Ensure edge-to-edge and cutout mode for Android 15+
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            }
        }
        
        setContentView(R.layout.activity_player)

        // Keep the device awake during a playback session so the external (glasses) DisplayPort
        // output doesn't drop when the phone would otherwise time out and sleep. Phone-only
        // playback benefits too. The remote dims the phone to black on top of this.
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        // Handle system back via dispatcher to move app back to primary display
        onBackPressedDispatcher.addCallback(this) {
            // Close the panel / controller first. With predictive back (the default for
            // targetSdk 36) the BACK key never reaches onKeyDown, so this has to live here.
            val overlay = playerView.findViewById<android.widget.FrameLayout>(androidx.media3.ui.R.id.exo_overlay)
            when {
                closePlayerActions() -> Unit
                overlay?.visibility == View.VISIBLE || playerView.isControllerFullyVisible ->
                    playerView.hideController()
                else -> navigateBackToPrimary()
            }
        }
        
        playerView = findViewById(R.id.playerView)
        glView = findViewById(R.id.glView)
        glView?.setSbsEnabled(getStereoSbs())
        swapEyes = StereoEyeSwap.isEnabled(this)
        glView?.setSwapEyes(rendererSwapFlag())
        // PlayerView's internal SurfaceView is the direct-output target. Initial visibility
        // is decided by applyVideoPipeline() once we know the player + flags.
        playerView.videoSurfaceView?.visibility = View.GONE
        // Inflate custom overlay controls into PlayerView's overlay container
        val overlay =
            playerView.findViewById<android.widget.FrameLayout>(androidx.media3.ui.R.id.exo_overlay)
        LayoutInflater.from(this).inflate(R.layout.player_controls_overlay, overlay, true)
        overlay.visibility = View.GONE
        // Ensure overlay is above the built-in controller
        playerView.findViewById<View>(androidx.media3.ui.R.id.exo_controller)
            ?.let { controllerView ->
                val base = if (controllerView.elevation != 0f) controllerView.elevation else 2f
                overlay.elevation = base + 2f
            }
        overlay.bringToFront()
        val btnBack = overlay.findViewById<ImageButton>(R.id.btnBack)
        val more = overlay.findViewById<ImageButton>(R.id.btnMore)
        val actions = overlay.findViewById<View>(R.id.playerActions)
        actions.setOnClickListener { closePlayerActions() }
        more.setOnClickListener {
            if (!closePlayerActions()) {
                updateStereoControlButtons()
                actions.visibility = View.VISIBLE
                foldPlayerLayout?.setMenuOpen(true)
                actions.findViewById<ScrollView>(R.id.actionScroll).scrollTo(0, 0)
                actions.findViewById<View>(R.id.btnResizeMode).requestFocus()
            }
        }
        val btnSbs = overlay.findViewById<MaterialButton>(R.id.btnSbs)
        val btnShift = overlay.findViewById<MaterialButton>(R.id.btnShift)
        val btnResizeMode = overlay.findViewById<MaterialButton>(R.id.btnResizeMode)
        val btnAudio = overlay.findViewById<MaterialButton>(R.id.btnAudio)
        val btnSubtitle = overlay.findViewById<MaterialButton>(R.id.btnSubtitle)
        val btnQuality = overlay.findViewById<MaterialButton>(R.id.btnQuality)
        val btnDepth = overlay.findViewById<MaterialButton>(R.id.btnDepth)
        btnSbsRef = btnSbs
        btnShiftRef = btnShift
        btnResizeModeRef = btnResizeMode
        btnQualityRef = btnQuality
        btnDepthRef = btnDepth
        titleCenterView = overlay.findViewById(R.id.tvTitleCenter)
        // Make D-pad / TV focus visible on the overlay's top-bar controls.
        com.teleteh.xplayer2.ui.util.TvFocus.applyToButtons(overlay)
        playerView.findViewById<View>(androidx.media3.ui.R.id.exo_controller)
            ?.let(com.teleteh.xplayer2.ui.util.TvFocus::applyToButtons)
        playerView.findViewById<androidx.media3.ui.DefaultTimeBar>(androidx.media3.ui.R.id.exo_progress)?.let {
            it.foreground = androidx.core.content.ContextCompat.getDrawable(this, R.drawable.seek_focus_ring)
            // The default step is a twentieth of the film: four minutes at a press.
            it.setKeyTimeIncrement(SEEK_BAR_KEY_STEP_MS)
        }
        btnBack.setOnClickListener { navigateBackToPrimary() }
        btnSbs.isCheckable = true
        btnSbs.isChecked = getStereoSbs()
        applySbsButtonVisual(btnSbs)
        btnSbs.setOnClickListener {
            showStereoMenu(this)
            applySbsButtonVisual(btnSbs)
        }
        // Resize mode button cycles through aspect ratios
        btnResizeMode.setOnClickListener {
            resizeMode = (resizeMode + 1) % RESIZE_MODES
            applyResizeMode()
            saveProgress()
        }
        applyResizeMode()
        // Shift debug button
        btnShift.isCheckable = true
        btnShift.isChecked = sbsShiftEnabled
        btnShift.setOnClickListener {
            sbsShiftEnabled = !sbsShiftEnabled
            btnShift.isChecked = sbsShiftEnabled
            applySbsShiftIfNeeded()
            // Persist per-item shift state
            saveProgress()
        }
        btnAudio.setOnClickListener { showAudioMenu() }
        btnSubtitle.setOnClickListener { showSubtitleMenu() }
        btnQuality.setOnClickListener { showQualityMenu() }
        btnDepth.setOnClickListener { showDepthMenu() }
        updateQualityButtonVisibility()
        // Configure controllers with same behavior
        playerView.controllerShowTimeoutMs = CONTROLS_TIMEOUT_MS
        playerView.controllerHideOnTouch = true
        playerView.controllerAutoShow = true
        // Mirror overlay visibility to controller visibility only
        val controllerListener = ControllerVisibilityListener { visibility ->
            overlay.visibility = if (visibility == View.VISIBLE) View.VISIBLE else View.GONE
            if (visibility == View.VISIBLE) {
                // Hide ExoPlayer's default settings gear — track/speed live on our own overlay buttons.
                playerView.findViewById<View?>(androidx.media3.ui.R.id.exo_settings)?.visibility = View.GONE
            }
        }
        playerView.setControllerVisibilityListener(controllerListener)
        foldPlayerLayout = com.teleteh.xplayer2.ui.fold.FoldPlayerLayout(
            this, findViewById(R.id.foldPlayerRoot), playerView, glView,
            enabled = { presentation == null && !isOnExternalDisplay() },
            onFold = ::updateFilmOrientation,
        ).also { it.start() }
        hideSystemBars()
        updateSbsUi()

        // React to the goggles' external panel powering on/off (proximity sensor).
        registerDisplayListener()

        // Watch the audio outputs and the system's spatial sound: what becomes of surround
        // may change during a film.
        lastMultichannelSink = StereoFolddownAudioProcessor.multichannelSinkAvailable(applicationContext)
        stopSpatialWatch = watchSpatialSound(applicationContext, uiHandler, ::audioRouteChanged)
        getSystemService(android.media.AudioManager::class.java)
            ?.registerAudioDeviceCallback(audioDeviceCallback, Handler(mainLooper))
        uiHandler.postDelayed(audioRouteWatch, AUDIO_ROUTE_WATCH_MS)

        // Hold the glasses' USB link open for our whole session. MainActivity is stopped while
        // the player owns the goggles, so without this its onStop() would release the connection
        // and features that read from USB (the Lazy-3D head-tracking IMU) would have no link.
        // Ref-counted in GlassesController, so this composes with MainActivity's own acquire.
        // Remember the exact instance we registered on: the static can be null NOW (player
        // launched directly from a share/VIEW intent, MainActivity never created) yet non-null
        // by onDestroy (back-navigation starts MainActivity first) — unregistering an instance
        // we never registered on steals MainActivity's live acquire and kills its USB link;
        // and if MainActivity is recreated mid-playback, the OLD controller would leak its
        // claimed connection forever.
        acquireGlasses()

        // Resolve and start playback from the launching intent.
        loadFromIntent(intent)
    }

    /** Takes a hold on the shared controller, if there is one by now. */
    internal fun acquireGlasses() {
        if (acquiredGlasses == null) {
            // A film shared from another app comes here without the main screen. Then the player
            // makes the controller, unless that would ask the user for USB access over the film.
            if (MainActivity.glassesControllerForPlayback == null && GlassesController.anyPermitted(this)) {
                MainActivity.glassesControllerForPlayback = GlassesController(applicationContext)
            }
            acquiredGlasses = MainActivity.glassesControllerForPlayback?.also { it.register() }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val incomingUri = sourceFromIntent(intent)
        val hasPcHost = InternalLaunch.isInternal(intent) &&
            !intent.getStringExtra(PcConnectActivity.EXTRA_PCLINK_HOST).isNullOrBlank()
        if (incomingUri == null && !hasPcHost) {
            tellNothingShared(intent)
            showRemoteControlFront()
            return
        }
        if (incomingUri != null && !hasPcHost) {
            WebSourceClassifier.openIntent(this, incomingUri.toString(),
                WebSourceClassifier.classify(incomingUri.toString()))?.let {
                startActivity(it)
                return
            }
        }
        // launchMode="singleTop": a second ACTION_VIEW (e.g. from Recent, Files, or notification)
        // routes through onNewIntent instead of spinning up a second PlayerActivity. Tear the
        // previous playback down completely before re-using this instance — leaving the prior
        // ExoPlayer + LoudnessEnhancer alive while a new one starts has been observed to lock
        // the USB audio device on XREAL Air goggles (no audio in any app until uninstall).
        menuSheet?.dismiss()
        RemoteControlActivity.currentInstance?.closeSheet()
        saveProgress()
        sourceOpened = false
        // A frame asked for and not yet read belongs to the film that is going.
        activeGlView()?.forgetStill()
        // Detach depth from both render targets before either can receive the next movie.
        stopLazy3d()
        sourceGeneration++
        extractionJob?.cancel()
        extractionJob = null
        isExtractingStream = false
        setIntent(intent)
        intentReplaced = true
        setPlaybackFailure(null)
        releaseLoudnessEnhancer()
        try { player?.clearVideoSurface() } catch (_: Throwable) { }
        try { player?.release() } catch (_: Throwable) { }
        player = null
        foldDown = null
        trackSelector = null
        resolvedStreamUri = null
        resolvedAudioUri = null
        extractedHeaders = null
        extractedTitle = null
        extractedPoster = null
        resumePlayWhenReady = true
        pausedForLifecycle = false
        resumePositionMs = null
        resumeSavedAtMs = null
        restoredRecentKey = null
        picksKnown = false
        streamVariants = emptyList()
        selectedVariantIndex = 0
        autoFailed = false
        currentResolvedTitle = null
        stopStereoWatch()
        forgetModeSwitch()
        stereoDetector = null
        seenStereoMode = null
        detectedSourceStereoMode = null
        manualStereoMode = null
        resolvedStereoMode = null
        currentPipeline = VideoPipeline.GL
        // The views have to follow the reset. After a DIRECT film the GL view was still hidden, and
        // a next film that needs GL found "already GL" and played its sound over a black window.
        playerView.videoSurfaceView?.visibility = View.GONE
        if (presentation == null) glView?.visibility = View.VISIBLE
        lastVideoWidth = 0
        lastVideoHeight = 0
        lastVideoPixelRatio = 1f
        lastVideoRotation = 0
        loadFromIntent(intent)
    }

    /**
     * The current intent for the saved state. One from another app can carry any amount of anything,
     * and a state that is too large crashes the app, so of that only what we read is kept.
     */
    private fun intentToSave(): Intent? {
        val from = intent ?: return null
        if (InternalLaunch.isInternal(from)) return from
        return try {
            Intent(from.action).apply {
                setDataAndType(from.data, from.type)
                from.getCharSequenceExtra(Intent.EXTRA_TEXT)?.takeIf { it.length <= 8192 }
                    ?.let { putExtra(Intent.EXTRA_TEXT, it.toString()) }
                @Suppress("DEPRECATION")
                if (from.action == Intent.ACTION_SEND_MULTIPLE) {
                    putParcelableArrayListExtra(Intent.EXTRA_STREAM, arrayListOf(sharedFile(from)))
                } else {
                    from.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)?.let { putExtra(Intent.EXTRA_STREAM, it) }
                }
                from.getStringExtra(EXTRA_TITLE)?.let { putExtra(EXTRA_TITLE, it.take(512)) }
                putExtra(EXTRA_FROM_HISTORY, from.getBooleanExtra(EXTRA_FROM_HISTORY, false))
                // Our own intents look foreign after a process restart, so keep the quality list too.
                for (key in arrayOf(EXTRA_STREAM_LABELS, EXTRA_STREAM_URLS)) {
                    from.getStringArrayExtra(key)?.takeIf { a -> a.sumOf { it?.length ?: 0 } <= 32_768 }
                        ?.let { putExtra(key, it) }
                }
            }
        } catch (e: RuntimeException) {
            null
        }
    }

    /** The intent [onNewIntent] put in place of the first one, if there was one. */
    private fun restoredIntent(state: Bundle?): Intent? = try {
        state?.let {
            it.classLoader = classLoader
            @Suppress("DEPRECATION") it.getParcelable<Intent>("playback.intent")
        }?.apply { setExtrasClassLoader(classLoader) }
    } catch (e: RuntimeException) {
        android.util.Log.w("XPlayer2", "Could not restore the last intent", e)
        null
    }

    private fun sourceFromIntent(intent: Intent?): Uri? {
        return when (intent?.action) {
            Intent.ACTION_SEND -> {
                val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
                val parsed = SharedMediaUrl.fromText(text)?.toUri()
                val stream = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
                }
                // A file sent with a caption is the file, whatever the caption links to.
                if (intent.type?.startsWith("text/") == true) parsed ?: stream else stream ?: parsed
            }
            Intent.ACTION_SEND_MULTIPLE -> sharedFile(intent)
            else -> intent?.data
        }
    }

    private var sharedPick: Pair<Intent, Uri?>? = null

    /** The one of several shared files to open: the first video or sound, for there can be photos too. */
    private fun sharedFile(intent: Intent): Uri? {
        sharedPick?.takeIf { it.first === intent }?.let { return it.second }
        val files = sharedFiles(intent)
        val types = if (files.size < 2) emptyList() else files.take(50).map {
            it to try { contentResolver.getType(it).orEmpty() } catch (e: RuntimeException) { "" }
        }
        val pick = types.firstOrNull { (_, type) -> type.startsWith("video/") || type.startsWith("audio/") }?.first
            // Some file managers call a film application/x-matroska, or nothing at all.
            ?: types.firstOrNull { (_, type) -> !type.startsWith("image/") && !type.startsWith("text/") }?.first
            ?: files.firstOrNull()
        sharedPick = intent to pick
        return pick
    }

    private fun sharedFiles(intent: Intent): List<Uri> = try {
        @Suppress("DEPRECATION")
        intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty().filterIsInstance<Uri>()
    } catch (e: RuntimeException) {
        emptyList()
    }

    /** The bare launch from the notification has nothing to play either, but nobody shared it. */
    private fun tellNothingShared(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND || intent?.action == Intent.ACTION_SEND_MULTIPLE) {
            Toast.makeText(this, R.string.shared_nothing, Toast.LENGTH_LONG).show()
        }
    }

    private fun loadFromIntent(intent: Intent?) {
        // PC Link hands us a host instead of a URI. Checked first: such an intent carries no data
        // URI at all, which everything below would read as "nothing to play" and finish().
        // Exported activity: the host is honoured only from an intent this app built (see InternalLaunch).
        val pcHost = intent?.takeIf { InternalLaunch.isInternal(it) }
            ?.getStringExtra(PcConnectActivity.EXTRA_PCLINK_HOST)?.takeIf { it.isNotBlank() }
        if (pcHost != null) {
            startPcLink(intent, pcHost)
            return
        }
        sourceUri = sourceFromIntent(intent)
        if (sourceUri == null) {
            tellNothingShared(intent)
            finish()
            return
        }

        val uri = sourceUri!!
        if (intent?.action == Intent.ACTION_SEND_MULTIPLE && sharedFiles(intent).size > 1) {
            AppNotice.show(this, R.string.shared_one_of, Toast.LENGTH_SHORT)
        }
        // A container link opened/shared into the player can't be played as a single file — a VK
        // playlist/group is a video LIST, and a Yandex Disk public link may be a folder (no single
        // file) or a single file that needs its download href resolved. Classify it: container types
        // go to their browser (and the VK ones are remembered as a Sources row; YaDisk remembers
        // itself once it confirms a folder), while single videos / direct links fall through to play.
        val kind = WebSourceClassifier.classify(uri.toString())
        WebSourceClassifier.openIntent(this, uri.toString(), kind)?.let { browse ->
            startActivity(browse)
            finish()
            return
        }
        // The glasses are one screen and everything below is about to take it, so whatever else is
        // on it comes off first: a PC Link session in this activity (singleTop → onNewIntent), and
        // a desktop or another film in an older PlayerActivity, which singleTop lets exist whenever
        // this one wasn't the top of the task.
        //
        // Deliberately after the two branches above that play nothing: the playback notification's
        // bare launch intent and a container link (a VK list, a Yandex folder) both land here and
        // then leave, and neither is a reason to end a session the user never touched.
        val endedOwnPcLink = isPcLinkMode
        if (isPcLinkMode) exitPcLink()
        val handover = GlassesStage.claim(this)
        if (handover.endedPcLink || endedOwnPcLink) {
            // Unasked, but not unannounced — see GlassesStage.
            AppNotice.show(this, R.string.pclink_ended_for_playback, Toast.LENGTH_SHORT)
        }
        // Ours only: from outside it would file one video in Recent under the address of another.
        // Saved state is ours too: nobody outside can supply it.
        recentKeyUri = (intent?.takeIf { InternalLaunch.isInternal(it) }?.getStringExtra(EXTRA_RECENT_URI)
            ?: restoredRecentKey)
            ?.let { runCatching { Uri.parse(it) }.getOrNull() }
        android.util.Log.i("XPlayer2", "Source: ${redactUrl(uri)}, isSupported=${VideoStreamExtractor.isSupported(uri, isYouTubeEnabled())}")
        openPlaybackUri(uri, intent)
    }

    private fun openPlaybackUri(uri: Uri, intent: Intent?, refreshLink: Boolean = false) {
        val injectedLabels = intent?.getStringArrayExtra(EXTRA_STREAM_LABELS)
        val injectedUrls = intent?.getStringArrayExtra(EXTRA_STREAM_URLS)
        if (injectedUrls != null && injectedLabels != null &&
            injectedUrls.isNotEmpty() && injectedLabels.size == injectedUrls.size) {
            // Yandex Disk passes its HLS streams directly ("Auto", then highest first); expose them
            // as selectable variants so the quality menu works just like VK/OK.
            streamVariants = injectedUrls.indices.map {
                VideoStreamExtractor.StreamVariant(injectedLabels[it], injectedUrls[it])
            }
            variantPlayed = false
            selectedVariantIndex = AutoQuality.startIndex(streamVariants, autoFailed)
            resolvedStreamUri = Uri.parse(streamVariants[selectedVariantIndex].url)
            initializePlayer()
            updateCenterTitle()
            updateQualityButtonVisibility()
            RemoteControlActivity.currentInstance?.syncControls()
        } else if (refreshLink || VideoStreamExtractor.isSupported(uri, isYouTubeEnabled())) {
            titleCenterView?.text = getString(R.string.loading_stream)
            android.util.Log.i("XPlayer2", "Starting stream extraction for: ${redactUrl(uri)}")
            isExtractingStream = true
            val generation = sourceGeneration
            extractionJob = lifecycleScope.launch {
                try {
                    val extracted = if (refreshLink) {
                        resolvePlaybackLink(uri, isYouTubeEnabled(), streamVariants.isNotEmpty())
                    } else VideoStreamExtractor.extract(uri, isYouTubeEnabled())
                    if (generation != sourceGeneration || isDestroyed || isFinishing) return@launch
                    isExtractingStream = false
                    if (extracted != null) {
                        android.util.Log.i("XPlayer2", "Stream extracted successfully")
                        resolvedStreamUri = Uri.parse(extracted.url)
                        resolvedAudioUri = extracted.audioUrl?.let { Uri.parse(it) }
                        extractedHeaders = extracted.headers
                        extractedTitle = extracted.title
                        extractedPoster = extracted.posterUrl
                        // The primary URL is the first variant, and that one opens: unless it is an
                        // Auto that has failed for this film.
                        streamVariants = extracted.variants
                        variantPlayed = false
                        // The user asked for a new link: Auto gets another try.
                        if (refreshLink) autoFailed = false
                        selectedVariantIndex = AutoQuality.startIndex(streamVariants, autoFailed)
                        if (selectedVariantIndex > 0) {
                            resolvedStreamUri = Uri.parse(streamVariants[selectedVariantIndex].url)
                        }
                        // The name we were given comes first: a page may only know its author.
                        if (!extracted.title.isNullOrBlank() &&
                            needsDisplayName(intent?.getStringExtra(EXTRA_TITLE), sourceUri?.lastPathSegment)
                        ) {
                            currentResolvedTitle = extracted.title
                        }
                        initializePlayer()
                        if (refreshLink) updatePlaybackService()
                        updateCenterTitle()
                        updateQualityButtonVisibility()
                        // The remote may already be up (glasses connected) — refresh its controls
                        // so the quality button appears once variants are known.
                        RemoteControlActivity.currentInstance?.syncControls()
                    } else {
                        android.util.Log.w("XPlayer2", "Stream extraction failed for: ${redactUrl(uri)}")
                        setPlaybackFailure(PendingPlaybackFailure(PlaybackFailure.EXTRACTION, resumePositionMs, false))
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (generation != sourceGeneration || isDestroyed || isFinishing) return@launch
                    isExtractingStream = false
                    android.util.Log.e("XPlayer2", "Stream extraction failed for ${redactUrl(uri)} (${e.javaClass.simpleName})")
                    setPlaybackFailure(PendingPlaybackFailure(PlaybackFailure.EXTRACTION, resumePositionMs, false))
                }
            }
        } else {
            resolvedStreamUri = uri
            initializePlayer()
            updateCenterTitle()
            tryProbeTitleFromRetriever()
        }
    }

    private fun setPlaybackFailure(failure: PendingPlaybackFailure?) {
        playbackFailure = failure
        presentation?.showPlaybackError(failure?.let { getString(it.cause.message) })
        failureDialog.update(this)
        if (currentInstance === this) RemoteControlActivity.currentInstance?.syncPlaybackFailure()
    }

    internal fun respondToFailure(failure: PendingPlaybackFailure, retry: Boolean) {
        if (playbackFailure !== failure || isFinishing || isDestroyed) return
        setPlaybackFailure(null)
        if (!retry || failure.reselect) {
            if (retry) {
                val files = libraryIntent(this).putExtra(MainActivity.EXTRA_TAB, MainPages.FILES)
                DisplayUtils.startOnPrimaryDisplay(this, files)
            }
            if (currentInstance === this) RemoteControlActivity.currentInstance?.finish()
            finishAndClose()
            return
        }

        val original = sourceUri ?: return
        val share = recentKeyUri?.takeIf {
            val kind = WebSourceClassifier.classify(it.toString())
            kind is WebSourceClassifier.Kind.YaDisk || kind is WebSourceClassifier.Kind.MailCloud
        } ?: original.takeIf { VideoStreamExtractor.isSupported(it, isYouTubeEnabled()) }
        resumePositionMs = failure.positionMs
        resumePlayWhenReady = true
        if (share != null) {
            // The failed player's factory may contain expired headers or a separate signed audio
            // track. Rebuild through the normal extraction path, retaining the durable history key.
            releaseFailedPlayer()
            resolvedStreamUri = null
            openPlaybackUri(share, intent = null, refreshLink = true)
        } else if (failure.cause == PlaybackFailure.INCOMPLETE) {
            // The download may have ended since: a new player looks for the index again.
            releaseFailedPlayer()
            initializePlayer()
            updatePlaybackService()
        } else {
            // SMB and direct URLs keep their media item. onStop may already have released it.
            val exo = player
            if (exo == null) {
                initializePlayer()
            } else {
                failure.positionMs?.let { exo.seekTo(it) }
                exo.prepare()
                exo.play()
            }
        }
    }

    private fun releaseFailedPlayer() {
        releaseLoudnessEnhancer()
        playerView.player = null
        presentation?.setPlayer(null)
        glView?.setOnSurfaceReadyListener { glSurface = it }
        player?.clearVideoSurface()
        player?.release()
        player = null
        foldDown = null
        trackSelector = null
    }

    private fun hideSystemBars() {
        // Enter immersive fullscreen (hide status/navigation bars)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowInsetsControllerCompat(window, playerView)
        controller.hide(WindowInsetsCompat.Type.systemBars())
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
        // In split screen the focus goes to the other app while the film plays on: nothing covers it.
        foldPlayerLayout?.setCovered(!hasFocus && !isInMultiWindowMode)
    }

    private fun closePlayerActions(): Boolean {
        val actions = playerView.findViewById<View>(R.id.playerActions)
        if (actions.visibility != View.VISIBLE) return false
        actions.visibility = View.GONE
        foldPlayerLayout?.setMenuOpen(false)
        playerView.findViewById<View>(R.id.btnMore).requestFocus()
        return true
    }

    private fun isPlaybackUiHidden(): Boolean {
        val overlay = playerView.findViewById<android.widget.FrameLayout>(androidx.media3.ui.R.id.exo_overlay)
        val isOverlayVisible = overlay?.visibility == View.VISIBLE
        val isControllerVisible = playerView.isControllerFullyVisible
        return !isOverlayVisible && !isControllerVisible
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (isPcLinkMode && event.action == KeyEvent.ACTION_DOWN && wakePcChips(event.keyCode)) return true
        // When the UI is hidden, swallow LEFT/RIGHT D-pad events at the dispatch stage
        // so PlayerView doesn't auto-show its controller before we get a chance to seek.
        if (!isPcLinkMode && isPlaybackUiHidden() &&
            (event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT || event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT)
        ) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                if (event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT) seekRelative(-10000L)
                else seekRelative(10000L)
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        val overlay = playerView.findViewById<android.widget.FrameLayout>(androidx.media3.ui.R.id.exo_overlay)
        val isOverlayVisible = overlay?.visibility == View.VISIBLE
        val isControllerVisible = playerView.isControllerFullyVisible
        return when (keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                if (isOverlayVisible || isControllerVisible) {
                    playerView.hideController()
                } else {
                    playerView.showController()
                }
                true
            }
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                if (!isPcLinkMode && !isOverlayVisible && !isControllerVisible) {
                    seekRelative(-10000L); true
                } else super.onKeyDown(keyCode, event)
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                if (!isPcLinkMode && !isOverlayVisible && !isControllerVisible) {
                    seekRelative(10000L); true
                } else super.onKeyDown(keyCode, event)
            }
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_SPACE -> {
                togglePlayPause(); true
            }
            // Media-remote / TV-remote transport keys (work alongside the MediaSession).
            KeyEvent.KEYCODE_MEDIA_PLAY -> { player?.let { Util.handlePlayButtonAction(it) }; true }
            KeyEvent.KEYCODE_MEDIA_PAUSE -> { pausedForPanel = false; player?.pause(); true }
            KeyEvent.KEYCODE_MEDIA_STOP -> { finishAndClose(); true }
            KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_PREVIOUS -> { seekRelative(-10000L); true }
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, KeyEvent.KEYCODE_MEDIA_NEXT -> { seekRelative(10000L); true }
            KeyEvent.KEYCODE_CAPTIONS -> { showSubtitleMenu(); true }
            else -> super.onKeyDown(keyCode, event)
        }
    }

    /**
     * Whether YouTube link extraction is on. ON by default in both flavours — the feature is
     * invisible (no UI, no youtube.com manifest filter; it only fires on a pasted/shared link), so
     * there's nothing for the Play listing to advertise. [BuildConfig.YOUTUBE_ENABLED_DEFAULT] is a
     * build-time kill-switch we can flip to false if Google ever objects.
     */
    private fun isYouTubeEnabled(): Boolean =
        getSharedPreferences("youtube", MODE_PRIVATE)
            .getBoolean("enabled", BuildConfig.YOUTUBE_ENABLED_DEFAULT)

    private fun mediaDataSourceFactory(): HomeServerDataSourceFactory {
        val headers = extractedHeaders.orEmpty()
        val http = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setDefaultRequestProperties(headers)
        headers["User-Agent"]?.let { http.setUserAgent(it) }
        // DefaultDataSource keeps file/content playback working as well as HTTP streams.
        return HomeServerDataSourceFactory(SmbAwareDataSourceFactory(this, DefaultDataSource.Factory(this, http)))
    }

    private fun initializePlayer() {
        val uri = resolvedStreamUri ?: sourceUri ?: return
        android.util.Log.i("XPlayer2", "initializePlayer called with service=${redactUrl(uri)}, player=${player != null}")
        if (player != null) {
            android.util.Log.w("XPlayer2", "Player already initialized, skipping")
            return
        }
        val selector = RenditionTrackSelector(this)
        trackSelector = selector
        selector.show(videoOutput())
        // MODE_ON: try platform (hardware) renderers first, fall back to extension (FFmpeg)
        // when the platform doesn't support a codec. MODE_PREFER forced FFmpeg even for
        // plain stereo AAC, which on some devices fights with the AudioTrack downmix path
        // and can produce no audio at all when the output is a USB-stereo sink (XREAL Air).
        val level = LoudnessLevelAudioProcessor { android.util.Log.i("XPlayer2", it) }
        // A refused surround output is remembered for the film it happened in only.
        spatialRefused = false
        audioTrackPlayed = null
        subwooferOn = getSharedPreferences(SOUND_PREFS, MODE_PRIVATE).getBoolean(SUBWOOFER_KEY, false)
        loudnessLevel = level
        val renderersFactory = object : DefaultRenderersFactory(this) {
            // Wire the in-app 5.1/7.1→stereo fold-down into the sink's processor chain. It
            // self-activates per configure(): only for 6/8-ch PCM with no multichannel-capable
            // output attached — see StereoFolddownAudioProcessor for the full why (platform
            // fold-down loses/attenuates dialogue on several OEM builds; VLC-style self-mix
            // doesn't). With a real surround sink attached it stays inactive and the untouched
            // multichannel stream flows exactly as before.
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioOutputPlaybackParams: Boolean,
            ): AudioSink? = DefaultAudioSink.Builder(context)
                .setEnableFloatOutput(enableFloatOutput)
                .setEnableAudioOutputPlaybackParameters(enableAudioOutputPlaybackParams)
                .setAudioProcessorChain(
                    DefaultAudioSink.DefaultAudioProcessorChain(
                        *filmSound(
                            StereoFolddownAudioProcessor(
                                {
                                    StereoFolddownAudioProcessor.multichannelSinkAvailable(applicationContext)
                                },
                                { channels, rate -> spatialAudioWanted(channels, rate) },
                                { subwooferOn },
                            ).also {
                                foldDown = it
                                it.onHandOverChanged = { uiHandler.post(::onSurroundPathChanged) }
                            },
                            level,
                        )
                    )
                )
                .build()
        }
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
            .setEnableDecoderFallback(true)
        val isLocalUri = uri.scheme?.lowercase() in setOf("file", "content")
        val partialFile = PartialFile()
        val dataSources = mediaDataSourceFactory()
        val playerBuilder = ExoPlayer.Builder(this, renderersFactory)
            .setMediaSourceFactory(
                DefaultMediaSourceFactory(dataSources, partialFile)
                    .setLoadErrorHandlingPolicy(HomeServerErrorPolicy())
            )
            .setTrackSelector(selector)
            // ±10 s so the MediaSession (remote / lock-screen) and the default controller's rewind/
            // fast-forward match our own ±10 s seek.
            .setSeekBackIncrementMs(10_000L)
            .setSeekForwardIncrementMs(10_000L)
            // Pause when the audio route drops (headphones or glasses audio unplugged) instead of
            // blasting the film out of the phone speaker.
            .setHandleAudioBecomingNoisy(true)
        if (isLocalUri) {
            // Local reads are essentially free; the default 50-second buffer just inflates
            // RAM use and disk activity. Drop it down to a few seconds for better battery.
            playerBuilder.setLoadControl(
                DefaultLoadControl.Builder()
                    .setBufferDurationsMs(
                        /* minBufferMs */ 5_000,
                        /* maxBufferMs */ 15_000,
                        /* bufferForPlaybackMs */ 500,
                        /* bufferForPlaybackAfterRebufferMs */ 1_000
                    )
                    .build()
            )
        } else {
            playerBuilder.setLoadControl(networkLoadControl(this, uri))
        }
        pictureWaitMs = 0L
        // Until this one has opened the film it knows no length, and must not save that.
        sourceOpened = false
        savedSettled = false
        val variant = streamVariants.getOrNull(selectedVariantIndex)
        playerBuilder.setBandwidthMeter(autoBandwidthMeter(this))
        activeGlView()?.forgetStill()
        player = playerBuilder.build().also { exo ->
                val ffmpegAvailableForPrefs = try { FfmpegLibrary.isAvailable() } catch (_: Throwable) { false }
                selector.parameters = selector.buildUponParameters()
                    // A stream with several qualities follows the link, and may take more than the
                    // phone's own screen shows: the film is on the glasses.
                    .clearViewportSizeConstraints()
                    .setMinVideoFrameRate(AutoQuality.MIN_FRAME_RATE)
                    // Start a multi-language film in the app's language when it has that dub; the
                    // phone's other languages are the fallbacks. A hand-picked track still wins.
                    .setPreferredAudioLanguages(*preferredAudioLanguages())
                    // Only prefer AC3/EAC3/DTS when FFmpeg is available. Otherwise prefer common AAC/Opus/Vorbis
                    .setPreferredAudioMimeTypes(
                        *(if (ffmpegAvailableForPrefs) arrayOf(
                            MimeTypes.AUDIO_E_AC3,
                            MimeTypes.AUDIO_AC3,
                            MimeTypes.AUDIO_DTS,
                            MimeTypes.AUDIO_DTS_HD,
                            MimeTypes.AUDIO_AAC,
                            MimeTypes.AUDIO_OPUS,
                            MimeTypes.AUDIO_VORBIS
                        ) else arrayOf(
                            MimeTypes.AUDIO_AAC,
                            MimeTypes.AUDIO_OPUS,
                            MimeTypes.AUDIO_VORBIS,
                            MimeTypes.AUDIO_E_AC3,
                            MimeTypes.AUDIO_AC3,
                            MimeTypes.AUDIO_DTS,
                            MimeTypes.AUDIO_DTS_HD
                        ))
                    )
                    // Subtitles default to off: most clips here are watched without them, and an
                    // unexpected caption track is intrusive on the goggles. The user can turn them
                    // on from the subtitle menu (overlay) or the remote, which re-enables the renderer.
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                    .build()
                // Bind player to UI controls (PlayerView), but video output will be our GL surface
                playerView.player = exo
                val exoAttrs = AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build()
                exo.setAudioAttributes(exoAttrs, true)
                // Preserve resolved web titles in MediaSession metadata as well as the player UI.
                // A name found in the file itself stays when the player is built again after a pause
                // in the background: the one we were given may be just "24.mkv".
                val foundTitle = currentResolvedTitle
                    ?.takeUnless { needsDisplayName(it, sourceUri?.lastPathSegment) }
                val providedTitle = foundTitle
                    ?: intent?.getStringExtra(EXTRA_TITLE)?.takeIf { it.isNotBlank() }
                    ?: extractedTitle
                val meta = if (!providedTitle.isNullOrBlank()) {
                    currentResolvedTitle = providedTitle
                    MediaMetadata.Builder().setTitle(providedTitle).build()
                } else null
                val mediaItem = MediaItem.Builder()
                    .setUri(uri)
                    .setVariant(variant)
                    .apply { meta?.let { setMediaMetadata(it) } }
                    .build()
                val audioUri = resolvedAudioUri
                if (audioUri != null) {
                    // YouTube adaptive: video and audio are SEPARATE streams — play them in parallel
                    // via a MergingMediaSource. The googlevideo CDN wants the YouTube client UA on
                    // every request, so build a DataSource factory carrying it.
                    val dsFactory = mediaDataSourceFactory()
                    val videoSrc = ProgressiveMediaSource.Factory(dsFactory).createMediaSource(mediaItem)
                    val audioSrc = ProgressiveMediaSource.Factory(dsFactory)
                        .createMediaSource(MediaItem.fromUri(audioUri))
                    exo.setMediaSource(MergingMediaSource(videoSrc, audioSrc))
                } else {
                    exo.setMediaItem(mediaItem)
                }

                // --- Diagnostics: FFmpeg availability ---
                val ffmpegAvailable = try { FfmpegLibrary.isAvailable() } catch (_: Throwable) { false }
                if (!ffmpegAvailable) {
                    android.util.Log.w("XPlayer2", "FFmpeg extension not available. AC3/EAC3/DTS may not decode on this device.")
                } else {
                    android.util.Log.i("XPlayer2", "FFmpeg extension is available. Using extension renderers: PREFER")
                }

                // Wire GL surface for video output (only used when our pipeline is GL).
                glView?.setOnSurfaceReadyListener { surface ->
                    glSurface = surface
                    if (presentation == null && currentPipeline == VideoPipeline.GL) {
                        exo.setVideoSurface(surface)
                    }
                }
                exo.prepare()
                
                // If Presentation exists, bind player to it
                presentation?.let { pres ->
                    pres.setPlayer(exo)
                    // If Presentation surface is already ready, bind it now
                    presentationSurface?.let { surface ->
                        exo.setVideoSurface(surface)
                    }
                }

                // Resume position if provided or stored
                // Use sourceUri for recents lookup (not resolvedStreamUri which may be different for extracted streams)
                val requestedStart = intent?.getLongExtra(EXTRA_START_POSITION_MS, -1L) ?: -1L
                val store = RecentStore(this)
                val recent = store.find((recentKeyUri ?: sourceUri ?: uri).toString())
                val recentIsNewer = ResumePositionRule.recentIsNewer(resumeSavedAtMs, recent?.lastPlayedAt)
                val resumePos = ResumePositionRule.pick(
                    resumePositionMs, requestedStart, recent?.lastPositionMs, recentIsNewer
                )
                // The film ended after the state was saved: wait at the start, as onStop would have.
                if (recentIsNewer && recent?.completed == true) resumePlayWhenReady = false
                resumeSavedAtMs = null
                if (resumePos > 0L) {
                    exo.seekTo(resumePos)
                }
                // What was set for this film by hand. The boost is applied once the audio session is
                // ready (see rebindLoudnessEnhancer); one never seen gets the default for its source.
                takeSaved(recent, sourceUri ?: uri)
                applySbsShiftIfNeeded()
                applyResizeMode()
                if (!picksKnown || recentIsNewer) {
                    pickedAudio = recent?.audioTrack
                    pickedText = recent?.textTrack
                }
                picksKnown = true
                tracksDue = true
                renderSourceIsSbs = false
                renderDuplicateMono = false
                applyRenderConfig()
                btnSbsRef?.let { applySbsButtonVisual(it) }
                applyVideoPipeline()
                val play = resumePlayWhenReady && !pausedForLifecycle
                // Opened while the glasses change their mode, it starts when they are back.
                if (panelLostAtMs != 0L) pausedForPanel = play
                exo.playWhenReady = play && panelLostAtMs == 0L
                var colorsOf: Pair<Format, android.media.MediaFormat?>? = null
                exo.setVideoFrameMetadataListener { _, releaseTimeNs, format, decoded ->
                    val view = activeGlView()
                    // Asked of the frame, not of the track: a stream may hold both kinds, and not
                    // every manifest names them.
                    if (colorsOf?.first !== format || colorsOf?.second !== decoded) {
                        colorsOf = format to decoded
                        val key = android.media.MediaFormat.KEY_COLOR_TRANSFER
                        filmColors = HdrToneMap.sourceOf(
                            decoded?.takeIf { it.containsKey(key) }?.getInteger(key), format.colorInfo?.colorTransfer
                        )
                    }
                    if (!isPcLinkMode) view?.setColorSource(filmColors)
                    view?.frameComesAt(releaseTimeNs)
                }
                // What the server called the answer that failed: a link to a page is not a broken film.
                var unreadableType: String? = null
                exo.addAnalyticsListener(StallLog(exo))
                exo.addAnalyticsListener(object : AnalyticsListener {
                    override fun onLoadError(
                        eventTime: AnalyticsListener.EventTime, loadEventInfo: LoadEventInfo,
                        mediaLoadData: MediaLoadData, error: java.io.IOException, wasCanceled: Boolean
                    ) {
                        unreadableType = loadEventInfo.responseHeaders.entries
                            .firstOrNull { it.key.equals("Content-Type", ignoreCase = true) }?.value?.firstOrNull()
                    }
                })
                // Listen for metadata/title updates to reflect in UI and Recent
                exo.addListener(object : Player.Listener {
                    override fun onPlayerError(error: PlaybackException) {
                        if (player !== exo || isFinishing || isDestroyed) return
                        dataSources.askAgain()
                        if (!sourceOpened && !partialFile.withoutIndex && PartialFile.mayBeCut(error)) {
                            android.util.Log.w("XPlayer2", "The end of the file is missing, playing without the index")
                            partialFile.withoutIndex = true
                            exo.prepare()
                            return
                        }
                        // The output did not take the surround after all: our stereo mix instead.
                        val failedChannels = (error as? ExoPlaybackException)?.rendererFormat?.channelCount
                        if (foldDown?.handsToSpatializer == true && !spatialRefused && isAudioOutputFailure(error) &&
                            (failedChannels == null || failedChannels !in 1..2)
                        ) {
                            android.util.Log.w("XPlayer2", "No surround output, mixing to stereo", error)
                            spatialRefused = true
                            refreshSoundSheets()
                            exo.prepare()
                            return
                        }
                        val http = generateSequence<Throwable>(error) { it.cause }
                            .filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()
                        // The film played up to the place where its download had stopped.
                        val cut = sourceOpened && partialFile.withoutIndex && PartialFile.mayBeCut(error)
                        val fixed = AutoQuality.fallbackIndex(
                            streamVariants, selectedVariantIndex, variantPlayed, error.errorCode
                        )
                        if (fixed != null) {
                            android.util.Log.w("XPlayer2", "Auto did not play (${error.errorCodeName}), going to a file")
                            autoFailed = true
                            switchQuality(fixed)
                            RemoteControlActivity.currentInstance?.syncControls()
                            return
                        }
                        val cause = if (cut) PlaybackFailure.INCOMPLETE
                            else PlaybackFailure.of(
                                error.errorCode, error.cause, isLocalUri, http?.responseCode,
                                atHome = NetworkBuffer.isHome(uri.scheme, uri.host),
                                answerType = unreadableType.takeIf { !sourceOpened },
                            )
                        saveProgress()
                        setPlaybackFailure(PendingPlaybackFailure(
                            cause, exo.currentPosition.coerceAtLeast(0L), reselect = isLocalUri && !cut
                        ))
                    }
                    override fun onTimelineChanged(timeline: Timeline, reason: Int) {
                        // The length is known here before a place beyond it can end the film.
                        if (player === exo && !sourceOpened) settleSaved(exo)
                    }
                    override fun onPlaybackStateChanged(playbackState: Int) {
                        if (player === exo && playbackState == Player.STATE_READY) {
                            if (!sourceOpened) settleSaved(exo)
                            if (!sourceOpened && partialFile.withoutIndex && !exo.isCurrentMediaItemSeekable) {
                                AppNotice.show(this@PlayerActivity, R.string.playback_partial_file, Toast.LENGTH_LONG)
                            }
                            // Once for a source, not after every seek.
                            val firstTime = !sourceOpened
                            sourceOpened = true
                            if (firstTime) {
                                lookForPoster()
                                matchGlassesToPicture()
                            }
                            variantPlayed = true
                            if (playbackFailure != null) setPlaybackFailure(null)
                        }
                        if (player === exo && playbackState == Player.STATE_ENDED) saveProgress()
                    }
                    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                        // From a key, the notification or a retry: without a panel it only says what
                        // happens when the panel is back.
                        if (player === exo && playWhenReady && panelLostAtMs != 0L) {
                            pausedForPanel = true
                            exo.pause()
                            return
                        }
                        noisyPauseAtMs = if (!playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY)
                            android.os.SystemClock.uptimeMillis() else 0L
                    }
                    override fun onAudioSessionIdChanged(audioSessionId: Int) {
                        rebindLoudnessEnhancer(audioSessionId)
                    }
                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        if (player === exo) {
                            uiHandler.removeCallbacks(progressAutosave)
                            uiHandler.removeCallbacks(pictureCheck)
                            if (isPlaying) uiHandler.postDelayed(pictureCheck, PICTURE_CHECK_MS)
                            if (isPlaying) uiHandler.postDelayed(progressAutosave, PROGRESS_AUTOSAVE_MS)
                            else saveProgress()
                        }
                        if (isPlaying) presentation?.settleOsd()
                        // Push the state to the phone remote immediately — it otherwise polls at
                        // 500 ms, which reads as lag on the play/pause icon after a remote tap.
                        RemoteControlActivity.currentInstance?.onTransportChanged()
                    }
                    override fun onVideoSizeChanged(videoSize: VideoSize) {
                        lastVideoWidth = videoSize.width
                        lastVideoHeight = videoSize.height
                        lastVideoPixelRatio = videoSize.pixelWidthHeightRatio
                        lastVideoRotation = player?.videoFormat?.rotationDegrees ?: 0
                        activeGlView()?.updateVideoAspectRatio(
                            videoSize.width, videoSize.height, videoSize.pixelWidthHeightRatio
                        )
                        // Re-derive the whole render mode from the now-known frame size.
                        applyRenderMode()
                    }
                    override fun onTracksChanged(tracks: Tracks) {
                        // Capture Format.stereoMode and HDR transfer from the selected video track.
                        // MKV's StereoMode and MP4's st3d/sv3d both surface through Format.stereoMode;
                        // HDR10 / HLG arrive as Format.colorInfo.colorTransfer.
                        var stereo: Int? = null
                        var isHdr = false
                        val groups = tracks.groups
                        for (i in 0 until groups.size) {
                            val g = groups[i]
                            if (g.type != C.TRACK_TYPE_VIDEO) continue
                            for (j in 0 until g.length) {
                                if (!g.isTrackSelected(j)) continue
                                val fmt = g.getTrackFormat(j)
                                val mode = fmt.stereoMode
                                if (mode != Format.NO_VALUE) stereo = mode
                                val transfer = fmt.colorInfo?.colorTransfer
                                if (transfer == C.COLOR_TRANSFER_ST2084 ||
                                    transfer == C.COLOR_TRANSFER_HLG) {
                                    isHdr = true
                                }
                            }
                        }
                        // No tracks at all is a film being loaded anew: it is still the pair it was.
                        if (stereo != detectedSourceStereoMode && !tracks.isEmpty) {
                            detectedSourceStereoMode = stereo
                            applyRenderMode()
                        }
                        updateHdrColorMode(isHdr)
                        if (player === exo && !tracks.isEmpty) restorePickedTracks()
                        // Sound without a picture reports no size.
                        updateFilmOrientation()
                        noticeAudioTrack(tracks)
                        // The remote lists the tracks too.
                        refreshSoundSheets()

                        // Diagnostic logging — includes audio channel count / sample rate /
                        // support state so silent-audio bugs (e.g. surround source that no
                        // available decoder can handle) leave an obvious paper trail.
                        var hasAnySupportedAudio = false
                        var hasSelectedAudio = false
                        for (i in 0 until groups.size) {
                            val g = groups[i]
                            val typeName = when (g.type) {
                                C.TRACK_TYPE_VIDEO -> "VIDEO"
                                C.TRACK_TYPE_AUDIO -> "AUDIO"
                                C.TRACK_TYPE_TEXT -> "TEXT"
                                C.TRACK_TYPE_METADATA -> "METADATA"
                                else -> "TYPE_${g.type}"
                            }
                            for (j in 0 until g.length) {
                                val info = g.getTrackFormat(j)
                                val selected = g.isTrackSelected(j)
                                val supported = try { g.isTrackSupported(j) } catch (_: Throwable) { false }
                                if (g.type == C.TRACK_TYPE_AUDIO) {
                                    if (supported) hasAnySupportedAudio = true
                                    if (selected) hasSelectedAudio = true
                                    android.util.Log.i(
                                        "XPlayer2",
                                        "Track[AUDIO] selected=$selected supported=$supported mime=${info.sampleMimeType} codecs=${info.codecs} channels=${info.channelCount} rate=${info.sampleRate}Hz lang=${info.language} label=${info.label}"
                                    )
                                } else {
                                    android.util.Log.i(
                                        "XPlayer2",
                                        "Track[$typeName] selected=$selected supported=$supported mime=${info.sampleMimeType} label=${info.label} lang=${info.language} id=${info.id} stereoMode=${info.stereoMode}"
                                    )
                                }
                                info.metadata?.let { meta ->
                                    for (k in 0 until meta.length()) {
                                        android.util.Log.i("XPlayer2", "  Format metadata[$k]: ${meta[k]}")
                                    }
                                }
                            }
                        }
                        if (!hasSelectedAudio && hasAnySupportedAudio) {
                            android.util.Log.w("XPlayer2", "Audio: a supported track exists but none is selected — selector parameters issue?")
                        } else if (!hasAnySupportedAudio) {
                            android.util.Log.e("XPlayer2", "Audio: no audio track is supported by any available decoder — surround codec missing from FFmpeg .so?")
                        }
                    }

                    override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) {
                        if (player !== exo) return
                        // A cover inside the file comes with the film itself: nothing more is read.
                        val cover = mediaMetadata.artworkData
                        val key = pictureKey()
                        if (cover != null && key != null) PosterStore.offerEmbedded(this@PlayerActivity, key, cover)
                        // Log all media metadata
                        android.util.Log.i("XPlayer2", "MediaMetadata changed:")
                        android.util.Log.i("XPlayer2", "  title=${mediaMetadata.title}")
                        android.util.Log.i("XPlayer2", "  displayTitle=${mediaMetadata.displayTitle}")
                        android.util.Log.i("XPlayer2", "  artist=${mediaMetadata.artist}")
                        android.util.Log.i("XPlayer2", "  albumTitle=${mediaMetadata.albumTitle}")
                        android.util.Log.i("XPlayer2", "  description=${mediaMetadata.description}")
                        android.util.Log.i("XPlayer2", "  station=${mediaMetadata.station}")
                        updateCenterTitle()
                        // Persist improved title into Recent if changed
                        val newTitle = bestTitleForCurrent()
                        if (newTitle.isNotBlank() && newTitle != currentResolvedTitle) {
                            setResolvedTitle(newTitle)
                            // Upsert with current progress to update title
                            saveProgress()
                        }
                    }

                    override fun onMetadata(metadata: Metadata) {
                        if (player !== exo) return
                        // Log all metadata entries
                        android.util.Log.i("XPlayer2", "onMetadata: ${metadata.length()} entries")
                        var foundTitle: String? = null
                        for (i in 0 until metadata.length()) {
                            val entry = metadata[i]
                            android.util.Log.i("XPlayer2", "  Metadata[$i]: ${entry.javaClass.simpleName} = $entry")
                            if (entry is TextInformationFrame) {
                                android.util.Log.i("XPlayer2", "    ID3 frame: id=${entry.id} values=${entry.values}")
                                if (entry.id.equals("TIT2", ignoreCase = true)) {
                                    val t = entry.values[0].trim()
                                    if (t.isNotBlank()) {
                                        foundTitle = t
                                    }
                                }
                            }
                        }
                        if (!foundTitle.isNullOrBlank()) {
                            if (currentResolvedTitle.isNullOrBlank() || currentResolvedTitle != foundTitle) {
                                setResolvedTitle(foundTitle)
                                titleCenterView?.text = foundTitle
                                saveProgress()
                            }
                        }
                    }
                })
            }
        // If the foreground service already connected while the player was still null (e.g. stream
        // extraction outlived the bind), its notification is the placeholder without a MediaSession.
        // Hand it the real player now: not inside the block above, where [player] is still null.
        updatePlaybackService()
        updateSbsUi()
    }

    override fun onStart() {
        super.onStart()
        // Don't initialize player if stream extraction is in progress
        if (player == null && sourceUri != null && !isExtractingStream && playbackFailure == null) {
            initializePlayer()
        }
        // Coming back to the foreground with the link torn down (see onStop): re-open it — unless
        // a `unknown_client` refusal is waiting to take the user back to the connect screen, which
        // it couldn't do while this activity was stopped.
        if (isPcLinkMode && !bouncePcLinkRepair()) connectPcLink()
        // Try to show Presentation on external display. A fresh start gets a fresh set of retries.
        presentationRetries = 0
        tryShowExternalPresentation()
        // If the picture is on the goggles, bring the phone-side remote to the front.
        showRemoteControlFront()
    }

    /**
     * Bring the phone-side remote to the front while the picture is on the external panel. Uses
     * REORDER_TO_FRONT + singleTop so an already-running remote (kept alive when the goggles come
     * off) just resurfaces rather than relaunching. No-op when there's no external presentation
     * (goggles off) — then the player itself stays in front on the phone. This keeps the stack as
     * Main < Player < Remote and only flips which of Player/Remote is on top by display state.
     */
    private fun showRemoteControlFront() {
        if (presentation == null) return
        // PC Link gets its own remote rather than this one: the film remote drives an ExoPlayer —
        // transport, scrubbing, track menus — and a desktop has no timeline to drive. Without it
        // the phone was left showing this activity's window, which for a stream it never decodes
        // into its own surface is a grey rectangle.
        val remote = if (isPcLinkMode) PcLinkRemoteActivity::class.java else RemoteControlActivity::class.java
        startActivity(Intent(this, remote).apply {
            addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        })
    }

    override fun onPause() {
        failureDialog.pause()
        super.onPause()
        saveProgress()
        // A visible multi-window player and external playback can keep rendering while unfocused.
        // Phone-only playback is suspended in onStop, once its window is no longer visible.
        // Foreground service: keep if external playback is active, otherwise stop
        updatePlaybackService()
    }

    override fun onStop() {
        super.onStop()
        saveProgress()
        // PC Link follows the same rule as the player: keep streaming while the picture is on the
        // glasses (the phone screen going dark is not a reason to stop), otherwise drop the
        // sockets and the codec — nothing should decode a desktop nobody is looking at.
        if (isPcLinkMode && !(presentation != null || isOnExternalDisplay())) disconnectPcLink()
        // If external Presentation is active or activity is on external display, keep the player alive to continue playback on the secondary display
        if (!(presentation != null || isOnExternalDisplay())) {
            player?.let {
                // A finished film rewinds to the start for the next viewing, but must not start
                // playing on its own when the phone is unlocked: ExoPlayer keeps playWhenReady
                // true after STATE_ENDED.
                val progress = it.progressForResume()
                resumePlayWhenReady = it.playWhenReady && !progress.completed
                resumePositionMs = progress.resumeMs
                resumeSavedAtMs = null
            }
            pausedForLifecycle = true
            glView?.onPause()
            // Release audio-side resources FIRST. LoudnessEnhancer is attached to the player's
            // audio session and the system has been observed to leave the underlying audio
            // effect alive after the session is torn down — which on some devices (notably
            // XREAL Air via USB audio) locks the output device and starves every other app's
            // audio until the process is killed.
            releaseLoudnessEnhancer()
            player?.clearVideoSurface()
            player?.release()
            player = null
            foldDown = null
        }
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.R) {
            // (displayListener is registered in onCreate and torn down in onDestroy so it keeps
            // firing while playback continues on the external panel with the phone stopped.)
            // Dismiss Presentation if we're finishing (leaving playback), otherwise keep it during lock
            if (isFinishing) {
                dismissPresentation()
            } else if (!(presentation != null || isOnExternalDisplay())) {
                // No external playback in use -> ensure dismissal
                dismissPresentation()
            }
        }
        // Update foreground service after potential dismissal/finishing
        updatePlaybackService()
    }


    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        // Not used; we manage menus directly on toolbar
        return false
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        val exo = player ?: return super.onOptionsItemSelected(item)
        return when (item.itemId) {
            R.id.menu_audio -> {
                TrackSelectionDialogBuilder(
                    this,
                    getString(R.string.select_audio_track),
                    exo,
                    C.TRACK_TYPE_AUDIO
                ).build().show()
                true
            }

            R.id.menu_subtitle -> {
                TrackSelectionDialogBuilder(
                    this,
                    getString(R.string.select_subtitle),
                    exo,
                    C.TRACK_TYPE_TEXT
                )
                    .setShowDisableOption(true)
                    .build()
                    .show()
                true
            }

            R.id.menu_stereo -> {
                showStereoMenu(this)
                true
            }

            R.id.menu_back -> {
                finish()
                true
            }

            else -> super.onOptionsItemSelected(item)
        }
    }

    override fun onResume() {
        super.onResume()
        failureDialog.resume(this)
        hideSystemBars()
        // The swap-eyes switch is on the main screen and may have been flipped while this player
        // sat behind it; a renderer flag, so this costs one uniform on the next frame.
        applySwapEyesPreference()
        glView?.onResume()
        // Restore only a lifecycle suspension. A user pause on the phone or remote stays paused.
        if (pausedForLifecycle) {
            pausedForLifecycle = false
            player?.playWhenReady = resumePlayWhenReady
        }
        // Try to show Presentation on external display
        tryShowExternalPresentation()
        updateSbsUi()
        // Ensure foreground service matches current external playback state
        updatePlaybackService()
    }

    private fun isOnExternalDisplay(): Boolean {
        return try {
            val d = window?.decorView?.display
            d != null && d.displayId != Display.DEFAULT_DISPLAY
        } catch (_: Throwable) { false }
    }

    override fun onDestroy() {
        super.onDestroy()
        menuSheet?.dismiss()
        stopStereoWatch()
        forgetModeSwitch()
        watchWorker.shutdown()
        stopLazy3d()
        sourceGeneration++
        extractionJob?.cancel()
        liveInstances.remove(this)
        GlassesStage.unregister(this)
        PcLinkSession.unregister(this)
        saveProgress()
        exitPcLink()
        // A Presentation has no activity token, so the system does not remove it with the activity:
        // on Android 12+ onStop no longer dismisses it, and without this a finished or recreated
        // activity leaves its last frame frozen on the glasses (or a second one stacked on top).
        presentation?.let { runCatching { it.dismiss() } }
        presentation = null
        presentationSurface = null
        GlassesStage.onPanelReleased?.invoke()
        unregisterDisplayListener()
        getSystemService(android.media.AudioManager::class.java)
            ?.unregisterAudioDeviceCallback(audioDeviceCallback)
        stopSpatialWatch()
        uiHandler.removeCallbacks(audioRouteCheck)
        uiHandler.removeCallbacks(audioRouteWatch)
        // Release our hold on the glasses USB link (ref-counted; MainActivity keeps it alive if
        // it's in the foreground). Done after stopLazy3d() so the IMU stream is halted first.
        // Strictly the same instance onCreate registered on — see the comment there.
        uiHandler.removeCallbacks(presentationRetry)
        uiHandler.removeCallbacks(progressAutosave)
        uiHandler.removeCallbacks(pictureCheck)
        uiHandler.removeCallbacks(imuKeepAlive)
        acquiredGlasses?.setImuStreaming(false, IMU_OWNER)
        pcImuStreaming = false
        acquiredGlasses?.unregister()
        acquiredGlasses = null
        releaseLoudnessEnhancer()
        player?.release()
        player = null
        stopPlaybackService()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        // Same rule as onStop: a restore after the film ended waits at the start, paused.
        val live = player
        outState.putBoolean("playback.playWhenReady",
            if (pausedForLifecycle || live == null) resumePlayWhenReady
            else live.playWhenReady && !live.progressForResume().completed)
        // Left out while the position is unknown (a link still being resolved): a stored 0 would win
        // over the position kept in Recent and start the film over.
        (player?.progressForResume()?.resumeMs ?: resumePositionMs)?.let {
            outState.putLong("playback.position", it)
            // Autosave keeps Recent current while this activity stays stopped behind the remote and
            // is not asked again, so the restore has to know which of the two is newer.
            outState.putLong("playback.savedAt",
                resumeSavedAtMs?.takeIf { live == null } ?: System.currentTimeMillis())
        }
        if (intentReplaced) intentToSave()?.let { outState.putParcelable("playback.intent", it) }
        outState.putString("playback.source", sourceFromIntent(intent)?.toString())
        outState.putString("playback.recentKey", recentKeyUri?.toString())
        if (picksKnown) {
            outState.putBoolean("playback.picksKnown", true)
            outState.putString("playback.pickedAudio", pickedAudio?.toJson()?.toString())
            outState.putString("playback.pickedText", pickedText?.toJson()?.toString())
        }
        super.onSaveInstanceState(outState)
    }

    // --- Audio gain (LoudnessEnhancer) ---
    // Per-clip: held in [volumeBoostMb], persisted to / restored from the clip's RecentEntry.
    private fun getVolumeBoostMb(): Int = volumeBoostMb.coerceIn(0, 2400)

    /** Default loudness boost for a brand-new clip: a gentle bump for online (http/https) streams,
     *  none for local files. The LoudnessEnhancer is an AGC+limiter, so this raises perceived
     *  loudness without hard-clipping; the user can still set it to 0 or higher per clip. */
    private fun defaultBoostMbFor(source: Uri?): Int {
        val scheme = source?.scheme?.lowercase() ?: return 0
        return if (scheme == "http" || scheme == "https") DEFAULT_ONLINE_BOOST_MB else 0
    }

    private fun setVolumeBoostMb(value: Int) {
        val clamped = value.coerceIn(0, 2400)
        volumeBoostMb = clamped
        loudnessLevel?.surroundBoostDb = clamped / 100.0
        // Persist against the current clip so the level comes back when it is reopened —
        // a boost that fixes one quiet upload would distort a normally-mastered video.
        saveProgress()
        if (clamped <= 0 || foldDown?.handsToSpatializer == true) {
            // No boost requested — detach the effect entirely. Letting an enabled=false
            // LoudnessEnhancer linger on the audio session has been observed to lock the
            // USB audio device on XREAL Air goggles, killing audio system-wide until the
            // app process is uninstalled.
            releaseLoudnessEnhancer()
            return
        }
        val enhancer = loudnessEnhancer ?: run {
            // Prefer the live player's current session; fall back to the last captured one. We must
            // not rely solely on lastAudioSessionId — releasing the effect (e.g. after cycling the
            // boost to off) used to clear it, leaving a later re-enable with no session to attach to.
            val sid = (player?.audioSessionId?.takeIf { it != C.AUDIO_SESSION_ID_UNSET && it != 0 })
                ?: lastAudioSessionId.takeIf { it != C.AUDIO_SESSION_ID_UNSET && it != 0 }
                ?: return
            lastAudioSessionId = sid
            try {
                LoudnessEnhancer(sid).also { loudnessEnhancer = it }
            } catch (e: Exception) {
                android.util.Log.w("XPlayer2", "Failed to attach LoudnessEnhancer to session $sid", e)
                null
            }
        } ?: return
        try {
            enhancer.setTargetGain(clamped)
            enhancer.enabled = true
        } catch (e: Exception) {
            android.util.Log.w("XPlayer2", "LoudnessEnhancer setTargetGain failed", e)
        }
    }

    private fun rebindLoudnessEnhancer(audioSessionId: Int) {
        if (audioSessionId == C.AUDIO_SESSION_ID_UNSET || audioSessionId == 0) {
            releaseLoudnessEnhancer()
            return
        }
        // Audio session changed — drop any prior effect tied to the old one.
        if (audioSessionId != lastAudioSessionId) {
            releaseLoudnessEnhancer()
            lastAudioSessionId = audioSessionId
        }
        // Only attach the effect if the user actually asked for boost. Otherwise leave the
        // audio session untouched (avoids both the device-lock and the cost of attaching
        // an effect we won't use).
        val gainMb = getVolumeBoostMb()
        loudnessLevel?.surroundBoostDb = gainMb / 100.0
        if (gainMb <= 0 || foldDown?.handsToSpatializer == true) {
            releaseLoudnessEnhancer()
            return
        }
        if (loudnessEnhancer != null) return
        try {
            loudnessEnhancer = LoudnessEnhancer(audioSessionId).apply {
                setTargetGain(gainMb)
                enabled = true
            }
        } catch (e: Exception) {
            android.util.Log.w("XPlayer2", "Failed to create LoudnessEnhancer for session $audioSessionId", e)
            loudnessEnhancer = null
        }
    }

    private fun releaseLoudnessEnhancer() {
        try { loudnessEnhancer?.release() } catch (_: Exception) { }
        loudnessEnhancer = null
        // Keep lastAudioSessionId: the audio session is still valid during playback (e.g. when the
        // user cycles the boost to off and back on), so we must be able to re-attach to it.
    }

    private fun boostLabel(mb: Int): String {
        val db = mb / 100
        return if (mb <= 0) getString(R.string.volume_boost_off)
        else getString(R.string.volume_boost_with_value, db)
    }

    /** Current volume-boost button label, e.g. "Boost: off" / "Boost: +12 dB". */
    fun getVolumeBoostLabel(): String = boostLabel(getVolumeBoostMb())

    /** Compact label for the icon-only remote row: always "+N", never "off" — the icon already
     *  says what the button is, this just needs to carry the current dB value. */
    fun getVolumeBoostShortLabel(): String = "+${getVolumeBoostMb() / 100}"

    fun volumeBoostLabels(): List<String> = VOLUME_BOOST_STEPS_MB.map { "+${it / 100}" }

    fun selectedVolumeBoost(): Int = VOLUME_BOOST_STEPS_MB.indexOf(getVolumeBoostMb())

    fun selectVolumeBoost(index: Int) = setVolumeBoostMb(VOLUME_BOOST_STEPS_MB[index])

    /** Cycle volume boost 0 -> +6 -> +12 -> +18 -> +24 dB -> 0; returns the new label. */
    fun cycleVolumeBoost(): String {
        val cur = getVolumeBoostMb()
        val next = VOLUME_BOOST_STEPS_MB.firstOrNull { it > cur } ?: 0
        setVolumeBoostMb(next)
        return boostLabel(next)
    }

    private fun updatePlaybackService() {
        if (presentation != null) {
            startPlaybackService()
        } else {
            stopPlaybackService()
        }
    }

    private fun startPlaybackService() {
        if (serviceBound) {
            // Already bound, just start foreground
            player?.let { playbackService?.startForegroundPlayback(it, currentResolvedTitle) }
            return
        }
        val intent = Intent(this, PlaybackService::class.java)
        try {
            // ContextCompat routes to startForegroundService() on API 26+ (PlaybackService
            // promotes ITSELF in onStartCommand, inside the 5s window, even if this bind never
            // connects) — plain startService() here used to throw
            // BackgroundServiceStartNotAllowedException / "app is in background" because this is
            // called from onPause()/onStop() (see updatePlaybackService()), i.e. exactly when the
            // OS may no longer count the app as foreground. Still guarded: even
            // startForegroundService() can be refused in rare states (API 31+
            // ForegroundServiceStartNotAllowedException) — if so, playback on the external
            // display continues regardless (the service only owns the persistent notification,
            // not the ExoPlayer instance), we just skip the notification rather than crash.
            ContextCompat.startForegroundService(this, intent)
            serviceStartRequested = true
            // Track the bind REQUEST, not just the connect: unbinding must happen for any
            // successful bindService() call even if onServiceConnected never fired (activity
            // left before the connect landed) — otherwise the ServiceConnection leaks.
            serviceBindRequested = bindService(intent, serviceConnection, BIND_AUTO_CREATE)
        } catch (e: Exception) {
            android.util.Log.w("XPlayer2", "Failed to start PlaybackService (external playback continues without it)", e)
        }
    }

    private fun stopPlaybackService() {
        if (!serviceStartRequested && !serviceBindRequested && !serviceBound) return
        playbackService?.stopForegroundPlayback()
        if (serviceBindRequested || serviceBound) {
            try { unbindService(serviceConnection) } catch (_: Throwable) { }
        }
        if (playbackService == null && serviceStartRequested) {
            // We started the (now-foreground) service but never got a binder to stopSelf()
            // through — covers both "bind still pending" and "bindService returned false".
            // Without this the service and its notification would outlive the player.
            try { stopService(Intent(this, PlaybackService::class.java)) } catch (_: Throwable) { }
        }
        serviceStartRequested = false
        serviceBindRequested = false
        serviceBound = false
        playbackService = null
    }

    // --- Custom Track Menu (SBS-aware) — used for audio and subtitle selection ---
    private data class TrackMenuItem(
        val label: String,
        val isAuto: Boolean,
        val isOff: Boolean,
        val group: Tracks.Group?,
        val trackIndexInGroup: Int?
    )

    private fun buildTrackMenuItems(trackType: Int): List<TrackMenuItem> {
        val items = mutableListOf<TrackMenuItem>()
        when (trackType) {
            C.TRACK_TYPE_AUDIO -> items += TrackMenuItem(getString(R.string.player_auto), isAuto = true, isOff = false, group = null, trackIndexInGroup = null)
            C.TRACK_TYPE_TEXT -> items += TrackMenuItem(getString(R.string.subtitle_off), isAuto = false, isOff = true, group = null, trackIndexInGroup = null)
        }
        val tracks = player?.currentTracks ?: return items
        val nameProvider = DefaultTrackNameProvider(resources)
        val names = mutableListOf<TrackNames.Track>()
        // What Media3 says of a track it knows nothing about.
        val unknown = nameProvider.getTrackName(Format.Builder().setSampleMimeType(MimeTypes.AUDIO_AAC).build())
        val first = items.size
        for (i in 0 until tracks.groups.size) {
            val g = tracks.groups[i]
            if (g.type != trackType) continue
            for (j in 0 until g.length) {
                if (!g.isTrackSupported(j)) continue
                val f = g.getTrackFormat(j)
                var channels = f.channelCount
                if (channels < 1 && f.sampleMimeType == MimeTypes.AUDIO_AAC) {
                    channels = f.initializationData.firstOrNull()?.let(TrackNames::aacChannels) ?: channels
                }
                val sound = TrackNames.soundFormat(f.sampleMimeType, channels)
                // Media3 adds the bit rate, which helps nobody to choose. A format named with its
                // layout says the channels itself.
                val plain = f.buildUpon()
                    .setAverageBitrate(Format.NO_VALUE)
                    .setPeakBitrate(Format.NO_VALUE)
                    .apply {
                        val told = sound != null && TrackNames.channelLayout(channels) != null
                        setChannelCount(if (told) Format.NO_VALUE else channels)
                        // With nothing else to say, Media3 would print "Unknown (und)".
                        if (f.language == C.LANGUAGE_UNDETERMINED) setLanguage(null)
                    }
                    .build()
                val name = nameProvider.getTrackName(plain)
                names += TrackNames.Track(
                    if (sound != null && name == unknown) "" else name, f.label,
                    forced = f.selectionFlags and C.SELECTION_FLAG_FORCED != 0,
                    format = sound,
                )
                items += TrackMenuItem("", isAuto = false, isOff = false, group = g, trackIndexInGroup = j)
            }
        }
        TrackNames.distinct(names, getString(R.string.subtitle_forced)).forEachIndexed { i, name ->
            items[first + i] = items[first + i].copy(label = name)
        }
        return items
    }

    // Backward-compat alias used by remote control / public API
    private fun buildAudioMenuItems(): List<TrackMenuItem> = buildTrackMenuItems(C.TRACK_TYPE_AUDIO)

    private fun showTrackMenu(trackType: Int) {
        val audio = trackType != C.TRACK_TYPE_TEXT
        val sheet = playerSheet(getString(if (audio) R.string.select_audio_track else R.string.select_subtitle))
        val isTextDisabled = trackSelector?.parameters?.getRendererDisabled(C.TRACK_TYPE_TEXT) == true ||
            (trackSelector?.parameters?.disabledTrackTypes?.contains(C.TRACK_TYPE_TEXT) == true)
        val items = buildTrackMenuItems(trackType)
        val shown = SoundSheetRows()
        sheet.content {
            items.forEach { item ->
                val isSelected = when {
                    item.isOff -> !audio && isTextDisabled
                    item.isAuto -> false
                    item.group != null && item.trackIndexInGroup != null ->
                        try { item.group.isTrackSelected(item.trackIndexInGroup) } catch (_: Exception) { false }
                    else -> false
                }
                addChoice(item.label, isSelected) { applyTrackSelection(item, trackType) }
            }
            // Under the tracks: they are what the sheet is opened for.
            if (audio) {
                addGroup()
                addAction(boostLabel(getVolumeBoostMb()), key = "boost") { cycleVolumeBoost() }
                val subwoofer = shown.subwoofer(canAddSubwoofer())
                if (subwoofer.shown) {
                    addToggle(
                        getString(R.string.subwoofer), isSubwooferEnabled(), enabled = subwoofer.active
                    ) { setSubwooferEnabled(!isSubwooferEnabled()) }
                }
            }
        }
        showMenuSheet(sheet)
    }

    /** Kept so that it does not outlive the film it lists, or this activity. */
    /**
     * A list over the film. A box that feeds a side-by-side picture to an ordinary 16:9 screen needs
     * it once per eye as well. A phone in the hand does not, and neither does an XREAL host: its
     * glasses split the screen only when it is twice as wide, which the first test catches.
     */
    private fun playerSheet(title: String) = ChoiceSheet(
        this, title,
        mirrored = Sbs3dDialog.isUltraWide(this) ||
            (getStereoSbs() && !isXrealHost() && com.teleteh.xplayer2.ui.util.TvFocus.isTelevision(this)),
    )

    private fun showMenuSheet(sheet: ChoiceSheet) {
        menuSheet = sheet
        sheet.setOnDismissListener { if (menuSheet === sheet) menuSheet = null }
        sheet.show()
    }

    private fun showAudioMenu() = showTrackMenu(C.TRACK_TYPE_AUDIO)
    private fun showSubtitleMenu() = showTrackMenu(C.TRACK_TYPE_TEXT)

    // --- Stream quality picker (sources that offer several qualities) ---

    /** "Auto" is a key in [streamVariants]; on screen it is in the user's language. */
    private fun qualityName(variant: VideoStreamExtractor.StreamVariant): String =
        if (variant.adaptive) getString(R.string.player_auto) else variant.label

    /** Show/hide the player overlay's quality button based on how many qualities the source has. */
    private fun updateQualityButtonVisibility() {
        btnQualityRef?.visibility = if (streamVariants.size > 1) View.VISIBLE else View.GONE
    }

    /**
     * Quality chooser: every variant in its order, the one in force marked. Shown only when there
     * are two or more.
     */
    private fun showQualityMenu() {
        if (streamVariants.size <= 1) return
        val sheet = playerSheet(getString(R.string.quality))
        streamVariants.forEachIndexed { index, variant ->
            sheet.addChoice(qualityName(variant), index == selectedVariantIndex) { selectQuality(index) }
        }
        showMenuSheet(sheet)
    }

    /**
     * Switch the ExoPlayer source to the chosen quality variant, preserving playback position and
     * play/pause state. The stereo (OU/SBS) and resize state live in the activity / OuToSbsGlView
     * and are NOT tied to the media item, so they survive this swap untouched. No-op if the index
     * is out of range or already selected.
     */
    private fun switchQuality(index: Int) {
        val variant = streamVariants.getOrNull(index) ?: return
        if (index == selectedVariantIndex) return
        val exo = player ?: return
        val url = variant.url
        selectedVariantIndex = index
        resolvedStreamUri = Uri.parse(url)
        val pos = exo.currentPosition
        val wasPlaying = exo.playWhenReady
        // The same film from another file or playlist, which names its track in its own way.
        audioTrackPlayed = null
        variantPlayed = false
        tracksDue = true
        val item = MediaItem.Builder()
            .setUri(url)
            .setVariant(variant)
            .apply { exo.currentMediaItem?.mediaMetadata?.let { setMediaMetadata(it) } }
            .build()
        // With the position, not seekTo afterwards: the swap reports "not playing" at once, and
        // that saves the progress.
        exo.setMediaItem(item, pos)
        exo.prepare()
        exo.playWhenReady = wasPlaying
        android.util.Log.i("XPlayer2", "Quality switched to ${variant.label} @${pos}ms (playing=$wasPlaying)")
        AppNotice.show(this, qualityName(variant), Toast.LENGTH_SHORT)
    }

    /** The app's language, then the phone's others — see [PreferredAudio]. */
    private fun preferredAudioLanguages(): Array<String> {
        val locales = resources.configuration.locales
        val tags = (0 until locales.size()).map { locales[it].toLanguageTag() }
        val picked = getSharedPreferences(SOUND_PREFS, MODE_PRIVATE).getString(AUDIO_LANGUAGE_KEY, null)
        return PreferredAudio.languages(tags, picked)
    }

    /** A pick made by hand: applied, and kept for this film. */
    private fun applyTrackSelection(item: TrackMenuItem, trackType: Int) {
        val choice = choicesOf(trackType).firstOrNull { (shown, _) ->
            // Not the whole item: what is selected may have changed while the menu was open.
            shown.group?.mediaTrackGroup == item.group?.mediaTrackGroup && shown.trackIndexInGroup == item.trackIndexInGroup
        }?.second
        if (trackType == C.TRACK_TYPE_AUDIO) {
            pickedAudio = choice
            // "Auto" gives the choice of the language back as well. A track that names none says nothing.
            if (item.isAuto || choice?.language != null) {
                getSharedPreferences(SOUND_PREFS, MODE_PRIVATE).edit()
                    .putString(AUDIO_LANGUAGE_KEY, choice?.language).apply()
            }
        } else {
            pickedText = choice
        }
        selectTrack(item, trackType)
        saveProgress()
        val toastText = when {
            item.isOff -> getString(R.string.subtitle_off)
            item.isAuto -> getString(R.string.player_auto)
            else -> item.label
        }
        AppNotice.show(this, toastText, Toast.LENGTH_SHORT)
    }

    /** The tracks of the menu, each with what is kept of it when it is picked. */
    private fun choicesOf(trackType: Int): List<Pair<TrackMenuItem, TrackChoice>> =
        buildTrackMenuItems(trackType).filter { it.group != null }.mapIndexed { i, item ->
            val format = item.group!!.getTrackFormat(item.trackIndexInGroup!!)
            item to TrackChoice(format.language.takeUnless { it == C.LANGUAGE_UNDETERMINED }, format.label, format.sampleMimeType, format.channelCount, i)
        }

    /** Once for every source loaded: the tracks picked for this film the last time it was open. */
    private fun restorePickedTracks() {
        if (!tracksDue) return
        tracksDue = false
        for ((type, picked) in listOf(C.TRACK_TYPE_AUDIO to pickedAudio, C.TRACK_TYPE_TEXT to pickedText)) {
            val choices = choicesOf(type)
            val at = picked?.findIn(choices.map { it.second }) ?: continue
            selectTrack(choices[at].first, type)
        }
    }

    /** The address of a page, or one with an identity of its own, does not go to another film. */
    private fun atPlainWebAddress(): Boolean = sourceUri.let {
        it != null && it == resolvedStreamUri && recentKeyUri == null && it.scheme?.lowercase() in setOf("http", "https")
    }

    /**
     * Once for a film at a plain web address, when its length is known: is what was kept under this
     * address about this film ([SavedFilms])? If not, it goes back to a film never seen, or to what
     * was kept of this one under its address before.
     */
    private fun settleSaved(exo: ExoPlayer) {
        val uri = sourceUri ?: return
        if (savedSettled || !atPlainWebAddress()) return
        val duration = exo.duration
        if (duration == C.TIME_UNSET || duration <= 0 || exo.isCurrentMediaItemDynamic) return
        savedSettled = true
        // From the history a film comes with the title and the place that were kept there.
        val fromHistory = intent?.getBooleanExtra(EXTRA_FROM_HISTORY, false) == true
        val offered = if (fromHistory) null else intent?.getStringExtra(EXTRA_TITLE)
        val settled = RecentStore(this).settle(OpenedFilm(uri.toString(), offered, duration)) ?: return
        android.util.Log.i("XPlayer2", "Saved data: address had another film=${settled.replaced}, found=${settled.saved != null}")
        val saved = settled.saved
        if (settled.replaced || exo.currentPosition == 0L) exo.seekTo(saved?.lastPositionMs ?: 0L)
        intent?.removeExtra(EXTRA_START_POSITION_MS)
        takeSaved(saved, uri)
        pickedAudio = saved?.audioTrack
        pickedText = saved?.textTrack
        if (!tracksDue) {
            // They were chosen for the film before.
            trackSelector?.let {
                it.parameters = it.buildUponParameters()
                    .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
                    .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                    .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                    .build()
            }
            tracksDue = true
            restorePickedTracks()
        }
        if (fromHistory) {
            // The title was the other film's too, and it may name a 3D layout.
            intent?.removeExtra(EXTRA_FROM_HISTORY)
            intent?.removeExtra(EXTRA_TITLE)
            currentResolvedTitle = null
            exo.currentMediaItem?.let {
                exo.replaceMediaItem(0, it.buildUpon().setMediaMetadata(MediaMetadata.EMPTY).build())
            }
            updateCenterTitle()
            tryProbeTitleFromRetriever()
        }
        applyResizeMode()
        applyRenderMode()
        releaseLoudnessEnhancer()
        rebindLoudnessEnhancer(exo.audioSessionId)
        RemoteControlActivity.currentInstance?.syncControls()
    }

    /** What is kept of the film with its history entry, apart from its place and its tracks. */
    private fun takeSaved(saved: RecentEntry?, source: Uri) {
        sbsShiftEnabled = saved?.sbsShiftEnabled ?: false
        btnShiftRef?.isChecked = sbsShiftEnabled
        resizeMode = saved?.resizeMode ?: 0
        // A manual choice only: without one the layout is found out again from the picture
        // (see applyRenderMode). Neutral until then, so that no wrong cut flashes by.
        manualStereoMode = saved?.let { StereoMode.restoreManual(it.stereoMode, it.stereoAuto) }
        resolvedStereoMode = manualStereoMode
        volumeBoostMb = (saved?.volumeBoostMb ?: defaultBoostMbFor(source)).coerceIn(0, 2400)
        loudnessLevel?.surroundBoostDb = volumeBoostMb / 100.0
    }

    private fun selectTrack(item: TrackMenuItem, trackType: Int) {
        val selector = trackSelector ?: return
        val exo = player ?: return
        val builder = selector.buildUponParameters()
        builder.clearOverridesOfType(trackType)
        if (trackType == C.TRACK_TYPE_AUDIO) builder.setPreferredAudioLanguages(*preferredAudioLanguages())
        if (item.isOff) {
            builder.setTrackTypeDisabled(trackType, true)
        } else {
            builder.setTrackTypeDisabled(trackType, false)
            if (!item.isAuto) {
                val group = item.group ?: return
                val index = item.trackIndexInGroup ?: return
                builder.addOverride(TrackSelectionOverride(group.mediaTrackGroup, listOf(index)))
            }
        }
        // Another dub can be louder or quieter than the one before.
        val playing = item.trackIndexInGroup?.let { item.group?.isTrackSelected(it) } == true
        if (trackType == C.TRACK_TYPE_AUDIO && !playing) loudnessLevel?.startOver()
        selector.parameters = builder.build()
        exo.playWhenReady = exo.playWhenReady
    }

    // Backward-compat alias used by getSelectedAudioTrackIndex/selectAudioTrack remote control API
    private fun applyAudioSelection(item: TrackMenuItem) = applyTrackSelection(item, C.TRACK_TYPE_AUDIO)

    /** The glasses are there, but the system gave them no window: the film is on the phone. */
    private var panelRefused = false
    private var presentationRetries = 0
    private val presentationRetry = Runnable {
        // A film held for its glasses is behind the remote, so this window is stopped.
        if (!isFinishing && !isDestroyed && presentation == null &&
            (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) || panelLostAtMs != 0L)
        ) {
            tryShowExternalPresentation()
            showRemoteControlFront()
        }
    }

    private fun tryShowExternalPresentation() {
        // Find external display for Presentation
        val ext = findPanel() ?: run {
            // The glasses are off: the reconcile ends the film. Dropping the presentation here would
            // hide from it that there was one, and the film would go on on the phone.
            if (presentation != null) scheduleExternalReconcile()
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
        val wantWorldFixed = isPcLinkMode && SPACES_MODE

        // Already showing on this display in the right mode. The system cancels a presentation by
        // itself when its display goes away or changes shape, and the id can come back the same, so
        // holding a reference is not proof that anything is on the glasses.
        if (presentation?.isShowing == true &&
            presentation?.display?.displayId == ext.displayId &&
            presentation?.isWorldFixedDesktop == wantWorldFixed
        ) {
            // One may have been plugged in since.
            otherPanels = DisplayUtils.othersBeside(this, ext)
            return
        }

        // From a television to the glasses: whether they are in the right mode is a new question.
        if (presentation != null && panelLostAtMs == 0L && presentationDisplayId != ext.displayId) autoSwitchedFor3d = false
        dismissPresentation()

        // Create Presentation and route video there
        val pres = ExternalPlayerPresentation(this, ext, wantWorldFixed, hostsExoPlayer = !isPcLinkMode) { surface ->
            // The GL thread reports asynchronously, so this can land after the presentation was
            // dismissed (display removed, show() failed). Acting then would point the player at a
            // dead surface, or clear the local one dismissPresentation() just restored.
            if (presentation == null) return@ExternalPlayerPresentation
            presentationSurface = surface
            if (isPcLinkMode) {
                // PC Link has no ExoPlayer to re-target: the decoder takes the new surface (and
                // detaches on null, when the goggles' panel powers down).
                if (surface != null) glView?.visibility = View.GONE
                updatePcLinkSurface()
                return@ExternalPlayerPresentation
            }
            if (surface != null) {
                player?.let { exo ->
                    exo.setVideoSurface(surface)
                }
                // Hide local GL view - video goes to Presentation only
                glView?.visibility = View.GONE
            } else {
                player?.clearVideoSurface()
            }
        }
        presentation = pres
        foldPlayerLayout?.refresh()
        presentationDisplayId = ext.displayId
        try {
            pres.show()
            otherPanels = DisplayUtils.othersBeside(this, ext)
            presentationRetries = 0
            panelRefused = false
            uiHandler.removeCallbacks(presentationRetry)
            // A panel this cast has had: losing it later is an ending, and one the user can see
            // the cause of. (The reconcile records the same fact, but a presentation can be raised
            // from the lifecycle without one having run.)
            pcLinkSawPanel = true
            
            // Clear main surface - video will render on Presentation
            player?.clearVideoSurface()
            glView?.visibility = View.GONE

            pres.setPlayer(player)
            pres.showPlaybackError(playbackFailure?.let { getString(it.cause.message) })
            // World-fixed desktop: head orientation is polled straight off the glasses IMU each
            // rendered frame (volatile reads; null until telemetry flows, which renders the
            // canvas head-fixed dead ahead — a graceful stand-in, not an error).
            pres.desktopView?.setOrientationProvider { acquiredGlasses?.headOrientationDegrees() }
            // The Presentation's glView is now the active render target — push the full
            // current render config (SBS / source-layout / resize / aspect) and re-derive
            // the mode for this display so resize, OU/SBS and parallax all take effect.
            applyRenderMode()
            onPanelBack()
            // Same for PC Link: the decoder must follow the render target that just changed, and
            // the PC is told about the panel, which nobody could while it was away.
            if (isPcLinkMode) {
                applyPcLinkRenderConfig()
                updatePcLinkSurface()
            }
            pcLinkNoteTick.run()
            updatePcLinkImu()
            if (lazy3dEnabled) reapplyLazy3dToActiveView()
        } catch (e: Throwable) {
            android.util.Log.e("XPlayer2", "Failed to show Presentation (attempt ${presentationRetries + 1})", e)
            try { pres.dismiss() } catch (_: Throwable) { }
            presentation = null
            presentationDisplayId = -1
            presentationSurface = null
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
                panelRefused = true
                panelLostAtMs = 0L
                pausedForPanel = false
                applyPcAudioMute()
            }
            // Restore local rendering
            foldPlayerLayout?.refresh()
            currentPipeline = VideoPipeline.GL
            playerView.videoSurfaceView?.visibility = View.GONE
            glView?.visibility = View.VISIBLE
            glSurface?.let { player?.setVideoSurface(it) }
            // Goes back to the direct surface when this film needs no GL pass.
            applyRenderMode()
            if (isPcLinkMode) updatePcLinkSurface()
        }
        updatePlaybackService()
    }

    private fun dismissPresentation() {
        if (presentation != null) {
            presentation?.dismiss()
            presentation = null
            presentationDisplayId = -1
            presentationSurface = null
            GlassesStage.onPanelReleased?.invoke()
            foldPlayerLayout?.refresh()
            // Restore local GL view, and only it: the pipeline counts as GL while a presentation is up
            playerView.videoSurfaceView?.visibility = View.GONE
            glView?.visibility = View.VISIBLE
            glSurface?.let { player?.setVideoSurface(it) }
            // Local glView is the active target again — re-push render config to it.
            applyRenderMode()
            // …and hand the decoder the local surface, for the same reason.
            if (isPcLinkMode) updatePcLinkSurface()
            // While the glasses change their mode, there is none for a moment.
            if (lazy3dEnabled && !hasLazy3dDisplay() && panelLostAtMs == 0L) {
                // The glasses were the only stereo target (phone screen isn't ultrawide):
                // an SBS pair has nowhere to go now, so shut Lazy 3D down instead of burning
                // inference on a split picture nobody can view.
                setLazy3dEnabled(false)
                btnSbsRef?.let { applySbsButtonVisual(it) }
                RemoteControlActivity.currentInstance?.syncControls()
            } else if (lazy3dEnabled) {
                reapplyLazy3dToActiveView()
            }
            // No presentation → no world-fixed desktop → the IMU has nothing to feed.
            updatePcLinkImu()
            updatePlaybackService()
        }
    }

    // --- External-display (goggles) hot-plug handling ---
    // The XREAL panel has a proximity sensor: taking the goggles off powers the panel down and
    // its external display goes away; putting them on brings it back. Each transition fires a
    // BURST of add/remove/change events (the panel re-enumerates, often with brand-new display
    // ids), so reacting per-event is unreliable — a trailing "added" during removal churn would
    // cancel a pending "gone" check. Instead we debounce a single reconcile that runs once the
    // burst settles and inspects the *final* state. ([displayListener] was declared long ago but
    // never actually registered — this wires it up.)
    private fun registerDisplayListener() {
        if (displayListener != null) return
        val dm = getSystemService(DisplayManager::class.java) ?: return
        val l = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) = scheduleExternalReconcile()
            override fun onDisplayRemoved(displayId: Int) {
                if (displayId == presentationDisplayId) onPanelRemoved()
                scheduleExternalReconcile()
            }
            override fun onDisplayChanged(displayId: Int) {
                // Glasses that change between 2D and 3D keep their display and change its size.
                updateVideoOutput()
                // The phone's own display changes for reasons that are none of our business
                // (rotation, refresh rate, the screen going to sleep) — except during a cast, when
                // display 0 may BE the glasses: a device whose only screen is the headset switches
                // 2D↔3D by changing the shape of display 0 and raises no external-display event at
                // all. The reconcile is debounced and, with a pair attached, ends nothing.
                if (displayId != Display.DEFAULT_DISPLAY || isPcLinkMode) scheduleExternalReconcile()
            }
        }
        dm.registerDisplayListener(l, uiHandler)
        displayListener = l
    }

    private fun unregisterDisplayListener() {
        uiHandler.removeCallbacks(externalReconcile)
        displayListener?.let { getSystemService(DisplayManager::class.java)?.unregisterDisplayListener(it) }
        displayListener = null
    }

    private val externalReconcile = Runnable { reconcileExternalDisplay() }

    /**
     * The one-shot a starting cast arms, because there is no event to wait for when the panel never
     * comes up at all — see [ExternalPanelPolicy.ENTRY_GRACE_MS].
     */
    private val pcLinkPanelGrace = Runnable {
        pcLinkEntryGraceArmed = false
        reconcileExternalDisplay()
    }

    /**
     * Whether the starting cast's [pcLinkPanelGrace] is still pending.
     *
     * While it is, a reconcile that finds no panel keeps quiet rather than ending the session: the
     * grace is the deadline, and the display events that fire in the meantime — glasses being
     * plugged in, the panel re-enumerating, this window's own surface settling — used to cancel it
     * and put the same verdict 1.2 s away instead of 8 s. A cast could therefore die three seconds
     * in, silently (the explanation belonged to the timer, not to the answer), which reads exactly
     * like a crash.
     */
    private var pcLinkEntryGraceArmed = false

    /** An external panel has been up at some point during this cast — see [ExternalPanelPolicy]. */
    private var pcLinkSawPanel = false
    private var pcLinkPrimaryScreen = false
    /** This cast goes on without an external panel: the glasses are this device's own screen. */
    private var pcLinkOnOwnScreen = false

    // Coalesce the hot-plug burst: both add and remove reschedule the SAME check, so it never
    // gets starved by a trailing event and fires once the dust settles.
    private fun scheduleExternalReconcile() {
        uiHandler.removeCallbacks(externalReconcile)
        // A film that is held for the glasses goes on as soon as they are there.
        val back = panelLostAtMs != 0L && findPanel() != null
        uiHandler.postDelayed(externalReconcile, if (back) PANEL_BACK_MS else ExternalPanelPolicy.RECONCILE_DEBOUNCE_MS)
    }

    private fun reconcileExternalDisplay() {
        // PC Link has no ExoPlayer, and this used to return here because of that — so switching
        // the glasses between 2D and 3D mid-cast, which tears the panel down and brings it back
        // at a different size, was never reconciled at all: the presentation was not rebuilt and
        // the phone was left showing this window's empty grey.
        // A presentation without a player is a link still being resolved: unplugging the glasses then
        // must not leave the film to start on a window that no longer exists.
        if (player == null && presentation == null && !isPcLinkMode) return
        val dm = getSystemService(DisplayManager::class.java)
        val ext = findPanel()
        val extAlive = ext != null &&
            (dm?.getDisplay(ext.displayId)?.state ?: Display.STATE_ON) != Display.STATE_OFF
        if (extAlive) {
            pcLinkSawPanel = true
            pcLinkOnOwnScreen = false
            // Panel present (e.g. glasses connected after starting on the phone): move the
            // picture to the goggles, push the saved mode and bring up the remote.
            val shownBefore = presentation
            val wasShowing = shownBefore != null
            tryShowExternalPresentation()
            // The same window on a panel that may have changed shape (2D to 3D): pick the layout again.
            if (!isPcLinkMode && shownBefore != null && presentation === shownBefore &&
                activeDisplayIsUltrawide() != renderedForUltrawide
            ) applyRenderMode()
            if (isPcLinkMode) {
                // The panel just changed shape (a 2D↔3D switch is a teardown and a re-add), so
                // the renderer has to be told what it is looking at now — and the PC too, since
                // its stereo decision follows the glasses. Both happen inside this one call.
                applyPcLinkRenderConfig()
                updatePcLinkSurface()
            }
            if (presentation != null && !wasShowing) {
                // No longer force a remembered glasses mode here (it sometimes restored the wrong one);
                // the panel keeps its current mode and the picker reflects it.
                showRemoteControlFront()
            }
            return
        }
        // No panel. During the entry grace that is not yet an answer — DisplayPort is still
        // negotiating — and the deadline itself will ask.
        if (pcLinkEntryGraceArmed) return
        if (waitsForPanel()) {
            uiHandler.removeCallbacks(externalReconcile)
            uiHandler.postDelayed(externalReconcile, PANEL_POLL_MS)
            return
        }
        val output = if (isPcLinkMode && !pcLinkSawPanel) {
            GlassesPresence.pcLinkOutput(this, primaryConfirmed = pcLinkPrimaryScreen)
        } else GlassesPresence.Output.NONE
        if (ExternalPanelPolicy.shouldEndSession(
                panelAlive = false,
                // Held for its panel, a film may be between two presentations.
                hasPresentation = presentation != null || panelLostAtMs != 0L,
                isPcLink = isPcLinkMode,
                glassesAreOwnScreen = ExternalPanelPolicy.glassesAreTheOnlyScreen(
                    glassesAttached = output == GlassesPresence.Output.HID,
                    panelEverAlive = pcLinkSawPanel,
                    primaryScreenActive = pcLinkPrimaryScreen && output == GlassesPresence.Output.PRIMARY,
                ),
            )
        ) {
            onExternalPanelLost()
        } else if (isPcLinkMode) {
            // Kept: the glasses are this device's own screen, so the picture is already on them
            // and this window is not a fallback but the cast itself. Push the render config once
            // — the panel's shape is the only thing that says whether the PC should send stereo,
            // and on such a device nothing else will report it.
            pcLinkOnOwnScreen = true
            applyPcLinkRenderConfig()
        } else {
            // Glasses that never took the picture are gone: the film on the phone may lie down now.
            panelRefused = false
            updateFilmOrientation()
        }
    }

    // Goggles came off (proximity sensor cut the panel) or the external display was unplugged:
    // just stop, as if the user hit Stop. The position is saved, so they pick the clip back up
    // from Recent when ready. Far simpler and more predictable than juggling player/remote layers.
    private fun onExternalPanelLost() {
        android.util.Log.i("XPlayer2", "External panel gone -> stop playback")
        // Nothing was ever on the glasses for the user to notice going away, so say what happened —
        // otherwise a cast that ends on its own a few seconds after it started reads as a crash.
        // Derived rather than passed in: the explanation belongs to the situation ("this cast never
        // had a panel"), and hanging it off which callback fired meant the same ending was silent
        // when a display event got there before the deadline.
        if (isPcLinkMode && !pcLinkSawPanel) {
            AppNotice.show(this, R.string.pclink_needs_glasses_title, Toast.LENGTH_LONG)
        }
        saveProgress()
        // The glasses are the whole point of a cast: with them gone there is nobody to show the
        // desktop to, and a session left running would go on costing the PC its bitrate and its
        // speakers. Say goodbye properly (the PC gets its sound back) rather than letting the
        // socket rot.
        if (isPcLinkMode) exitPcLink()
        finishAndClose()
    }

    private fun Player.progressForResume() = PlaybackProgress.from(
        currentPosition, duration, playbackState == Player.STATE_ENDED
    )

    /**
     * Saves the position while a film runs. With the picture on the glasses this activity sits
     * stopped behind the remote for the whole film, so no lifecycle callback comes to save it, and
     * a process killed two hours in used to come back at the first minute.
     */
    private val progressAutosave = object : Runnable {
        override fun run() {
            if (player?.isPlaying != true) return
            saveProgress()
            uiHandler.postDelayed(this, PROGRESS_AUTOSAVE_MS)
        }
    }

    /** Under what the film's picture is kept: the key of its history entry. Null for a cast. */
    fun pictureKey(): String? = if (isPcLinkMode) null else (recentKeyUri ?: sourceUri)?.toString()

    /**
     * The film's poster: named by its source, else a picture that lies beside it on a network drive,
     * else the cover inside a Matroska file, which the player itself does not read. An MP4's cover
     * comes with its metadata.
     */
    private fun lookForPoster() {
        val key = pictureKey() ?: return
        val named = intent?.takeIf { InternalLaunch.isInternal(it) }?.getStringExtra(EXTRA_POSTER_URL) ?: extractedPoster
        val file = resolvedStreamUri ?: sourceUri ?: return
        val matroska = listOfNotNull(player?.videoFormat, player?.audioFormat)
            .any { it.containerMimeType?.contains("matroska") == true || it.containerMimeType?.contains("webm") == true }
        PosterStore.lookForPoster(this, key, named, CoverSearch(applicationContext, file, matroska)::find)
    }

    /** For how long this film has played, as [pictureCheck] counts it. */
    private var pictureWaitMs = 0L

    /**
     * Gives a film without a poster a frame of what is playing: the first good one within seconds,
     * and a better one from further in ([FramePolicy]). Nothing is read for it: the frame is the
     * one on the screen. A dark or plain one is refused and the next look takes another.
     */
    private val pictureCheck = object : Runnable {
        override fun run() {
            val exo = player ?: return
            if (!exo.isPlaying) return
            val key = pictureKey() ?: return
            pictureWaitMs += PICTURE_CHECK_MS
            // The search for a pair in the picture takes some seconds. The phone's own view has none.
            val known = manualStereoMode != null || seenStereoMode != null || taggedPair()
            val settled = !drawnByGl() || known || pictureWaitMs >= PICTURE_SETTLE_MS
            // Sound alone has no picture, and the surface may still show an earlier film.
            val look = if (exo.videoFormat == null) FramePolicy.Look.WAIT else FramePolicy.look(
                PosterStore.kept(this@PlayerActivity, key), exo.currentPosition,
                exo.duration.takeIf { it > 0 } ?: 0L, settled, known, PosterStore.isUnsure(this@PlayerActivity, key),
            )
            when (look) {
                FramePolicy.Look.DONE -> return
                FramePolicy.Look.TAKE_FIRST -> capturePicture(key, first = true, known)
                FramePolicy.Look.TAKE_BETTER -> capturePicture(key, first = false, known)
                FramePolicy.Look.WAIT -> Unit
            }
            uiHandler.postDelayed(this, PICTURE_CHECK_MS)
        }
    }

    /** By the file's own mark. A mark for one picture is often wrong, so it settles nothing. */
    private fun taggedPair() =
        detectedSourceStereoMode.let { it == C.STEREO_MODE_LEFT_RIGHT || it == C.STEREO_MODE_TOP_BOTTOM }

    private fun drawnByGl() = activeGlView() != null && (presentation != null || currentPipeline == VideoPipeline.GL)

    private fun capturePicture(key: String, first: Boolean, known: Boolean) {
        val app = applicationContext
        val gl = activeGlView()
        if (gl != null && drawnByGl()) {
            gl.requestStill(PICTURE_LONG_SIDE) { produce -> PosterStore.offerFrame(app, key, first, known, produce) }
            return
        }
        val surfaceView = playerView.videoSurfaceView as? SurfaceView ?: return
        val width = surfaceView.width
        val height = surfaceView.height
        if (width <= 0 || height <= 0 || !surfaceView.holder.surface.isValid) return
        val shrink = PICTURE_LONG_SIDE.toFloat() / maxOf(width, height)
        val bitmap = Bitmap.createBitmap(
            (width * shrink).toInt().coerceAtLeast(1), (height * shrink).toInt().coerceAtLeast(1),
            Bitmap.Config.ARGB_8888
        )
        // On the phone a film that only its name calls a pair is shown whole. Its picture is one
        // eye, if the frame bears the name out. The viewer and the file's own mark know better.
        val nameDecides = manualStereoMode == null && seenStereoMode == null && detectedSourceStereoMode == null
        val named = if (nameDecides) stereoFromName() else null
        val full = namedFullPair()
        runCatching {
            PixelCopy.request(surfaceView, bitmap, { result ->
                if (result == PixelCopy.SUCCESS && key == pictureKey()) {
                    PosterStore.offerFrame(app, key, first, known) { oneEye(bitmap, named, full) }
                }
            }, uiHandler)
        }
    }

    /** Null for a frame that does not say whether the name is right: the next look takes another. */
    private fun oneEye(frame: Bitmap, named: StereoMode?, full: Boolean): Bitmap? {
        if (named == null) return frame
        val pixels = IntArray(frame.width * frame.height)
        frame.getPixels(pixels, 0, frame.width, 0, 0, frame.width, frame.height)
        val layout = StillCut.layout(pixels, frame.width, frame.height) ?: return null
        val cut = StillCut.firstEye(frame.width, frame.height, layout, full) ?: return frame
        val eye = Bitmap.createBitmap(frame, 0, 0, cut.width, cut.height)
        return Bitmap.createScaledBitmap(eye, cut.shownWidth, cut.height, true)
    }

    private fun saveProgress() {
        val uri = sourceUri ?: return
        // Recents are keyed by the durable identity when one was provided (e.g. Yandex Disk's
        // yadi.sk/i/… link), since the actual play URI (a signed href) is ephemeral.
        val keyUri = recentKeyUri ?: uri
        val exo = player ?: return
        // A link that never opened is not a film to go on with, and one that did last time keeps
        // its place.
        if (!sourceOpened) return
        val duration = exo.duration.takeIf { it > 0 } ?: 0L
        // A film cut short ends early, and that is not its end.
        val cut = !canSeek() && exo.currentPosition < duration * 95 / 100
        val progress = PlaybackProgress.from(
            exo.currentPosition, exo.duration, exo.playbackState == Player.STATE_ENDED && !cut
        )
        // Prefer Media3 metadata title if available; fallback to display name/lastPath
        val title = bestTitleForCurrent()
        // Extract optional frame-packing information from URI query (?frame-packing=3|4)
        val framePacking: Int? = try {
            uri.getQueryParameter("frame-packing")?.toIntOrNull()
        } catch (_: Throwable) {
            null
        }
        val entry = RecentEntry(
            uri = keyUri.toString(),
            title = title,
            // It always starts from the beginning when it cannot be wound: the place reached before is kept.
            lastPositionMs = if (progress.completed || canSeek()) progress.resumeMs
                else maxOf(progress.resumeMs, RecentStore(this).find(keyUri.toString())?.lastPositionMs ?: 0L),
            completed = progress.completed,
            durationMs = duration,
            lastPlayedAt = System.currentTimeMillis(),
            framePacking = framePacking,
            sbsShiftEnabled = sbsShiftEnabled,
            sourceType = RecentEntry.detectSourceType(keyUri),
            resizeMode = resizeMode,
            // Automatic results are badges only. Re-evaluate them with the next display and track.
            stereoMode = resolvedStereoMode?.code ?: -1,
            stereoAuto = manualStereoMode == null,
            volumeBoostMb = volumeBoostMb,
            audioTrack = pickedAudio,
            textTrack = pickedText,
        )
        RecentStore(this).upsert(entry)
    }

    private fun resolveStereoMode(): StereoMode? {
        val metadata = when (detectedSourceStereoMode) {
            C.STEREO_MODE_LEFT_RIGHT -> StereoMode.Sbs
            C.STEREO_MODE_TOP_BOTTOM -> StereoMode.Ou
            C.STEREO_MODE_MONO -> StereoMode.Off
            else -> null
        }
        val onGlasses = presentation != null || activeDisplayIsUltrawide()
        return StereoMode.resolve(
            manualStereoMode, metadata,
            SourceLayoutRule.guess(lastVideoWidth, lastVideoHeight, lastVideoRotation, watched = onGlasses),
            seen = seenStereoMode,
            // On the phone the whole frame is the better picture, and nothing there corrects a wrong name.
            named = if (onGlasses) stereoFromName() else null,
        )
    }

    /** How the colours of the newest frame are written. Set on the playback thread. */
    @Volatile private var filmColors = HdrToneMap.Source.SDR

    /** A name that arrives after the picture may say something about its pair. */
    private fun setResolvedTitle(title: String) {
        val before = namedFullPair()
        currentResolvedTitle = title
        if (namedFullPair() != before) applyRenderConfig()
    }

    private fun namedFullPair() = SourceLayoutRule.namesFullPair(currentResolvedTitle) ||
        SourceLayoutRule.namesFullPair(sourceUri?.lastPathSegment)

    private fun stereoFromName() =
        StereoMode.fromName(currentResolvedTitle) ?: StereoMode.fromName(sourceUri?.lastPathSegment)

    /** The glView that currently owns the decoded frames: the Presentation's when glasses are
     *  connected, otherwise the activity's local one. All render-state must target this view. */
    private fun activeGlView(): OuToSbsGlView? = presentation?.renderView ?: glView

    /** Whether the active output display is an ultrawide (≈32:9) panel — i.e. the glasses. */
    private fun activeDisplayIsUltrawide(): Boolean {
        return try {
            val pres = presentation
            if (pres != null) {
                val dm = android.util.DisplayMetrics()
                @Suppress("DEPRECATION") pres.display.getMetrics(dm)
                dm.widthPixels.toFloat() / dm.heightPixels.coerceAtLeast(1) >= ULTRAWIDE_ASPECT
            } else {
                val dm = resources.displayMetrics
                dm.widthPixels.toFloat() / dm.heightPixels.coerceAtLeast(1) >= ULTRAWIDE_ASPECT
            }
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Push the current desired render config to the active GL view. Called whenever the config
     * changes OR the active view changes (presentation created/dismissed), so the freshly
     * active view immediately shows the right thing.
     */
    private fun applyRenderConfig() {
        updateFilmOrientation()
        updateVideoOutput()
        val v = activeGlView() ?: return
        v.setSbsEnabled(getStereoSbs())
        v.setSourceIsSbs(renderSourceIsSbs)
        v.setDuplicateMonoToSbs(renderDuplicateMono)
        v.setOneEyeOnly(showsOneEye())
        v.setSwapEyes(rendererSwapFlag())
        v.setColorSource(filmColors)
        v.updateResizeMode(resizeMode)
        v.setNamedFullPair(namedFullPair())
        if (lastVideoWidth > 0 && lastVideoHeight > 0) {
            v.updateVideoAspectRatio(lastVideoWidth, lastVideoHeight, lastVideoPixelRatio)
        }
    }

    /**
     * Glasses known to be in 2D show the same to both eyes. Unknown screens keep the pair: they
     * may be a 3D television, or glasses that part a half-width pair themselves. On the phone
     * itself an upright pair would be two thin strips.
     */
    private fun showsOneEye(): Boolean =
        if (presentation != null) !activeDisplayIsUltrawide() &&
            (acquiredGlasses?.offeredModes()?.isNotEmpty() == true || GlassesController.attachedSelfManagedLabel(this) != null)
        else isInPictureInPictureMode || resources.configuration.let {
            SourceLayoutRule.tooNarrowForPair(it.screenWidthDp, it.screenHeightDp)
        }

    /** Where the film's picture goes now, for the choice of its size, see [RenditionRule]. */
    private fun videoOutput(): VideoOutput {
        val display = presentation?.display ?: window?.decorView?.display
        // The display's own mode: a television box may draw its menus at 1080p and the film at 4K.
        val size = if (display != null) Util.getCurrentDisplayModeSize(this, display)
        else Util.getCurrentDisplayModeSize(this)
        // The long side across: a phone is turned often, and films are watched lying down.
        val width = maxOf(size.x, size.y)
        val height = minOf(size.x, size.y)
        // A panel this wide is glasses in 3D and always draws each eye by itself. Asked of the size,
        // not of the render flags: those follow a moment after the glasses change their mode. On
        // the phone itself the answer must not change with every turn or a small window.
        val split = width >= height * ULTRAWIDE_ASPECT ||
            (getStereoSbs() || lazy3dEnabled) && !(presentation != null && showsOneEye())
        return VideoOutput(
            width = width,
            height = height,
            splitForEyes = split,
            pixelAspect = HeadLockMath.eyePixelAspect(split, width, height),
            packing = when (stereoMode) {
                StereoMode.Off -> Packing.MONO
                StereoMode.Sbs -> Packing.SBS
                StereoMode.Ou -> Packing.OU
            },
            zoom = if (presentation != null && isHeadLockEnabled()) headLockScale() else 1f,
            namedFull = namedFullPair()
        )
    }

    /**
     * Only a film on the phone's own screen turns it, see [FilmOrientation]. Glasses that are
     * plugged in take the picture in a moment, and while they change their mode they come back.
     */
    private fun updateFilmOrientation() {
        if (isInPictureInPictureMode || isFinishing) return
        val onPhone = !isPcLinkMode && presentation == null && panelLostAtMs == 0L && !isOnExternalDisplay() &&
            isUprightDevice() && foldPlayerLayout?.halfFolded != true &&
            (panelRefused || DisplayUtils.findUltraWideExternalDisplay(this) == null)
        val tracks = player?.currentTracks
        val soundOnly = tracks != null && !tracks.isEmpty && !tracks.containsType(C.TRACK_TYPE_VIDEO)
        val wanted = when (FilmOrientation.of(onPhone, soundOnly, lastVideoWidth, lastVideoHeight, resolvedStereoMode, namedFullPair())) {
            FilmOrientation.UPRIGHT -> ActivityInfo.SCREEN_ORIENTATION_NOSENSOR
            FilmOrientation.LYING -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            FilmOrientation.AS_HELD -> ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
            null -> return
        }
        if (requestedOrientation != wanted) requestedOrientation = wanted
    }

    /** Not a television, a box or glasses as the only screen: theirs lies by nature and must not turn. */
    private fun isUprightDevice(): Boolean {
        val screen = getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)?.mode
            ?: return false
        return screen.physicalHeight > screen.physicalWidth && !com.teleteh.xplayer2.ui.util.TvFocus.isTelevision(this)
    }

    /** Told once the screens have settled: a new choice of size drops what is buffered. */
    private val tellVideoOutput = Runnable {
        // While the glasses change their mode there may be no screen of theirs for a moment.
        if (panelLostAtMs == 0L) (trackSelector as? RenditionTrackSelector)?.show(videoOutput())
    }

    private fun updateVideoOutput() {
        uiHandler.removeCallbacks(tellVideoOutput)
        uiHandler.post(tellVideoOutput)
    }

    /**
     * Decide what to render from the detected source layout. This is the single place that
     * maps "what is this clip" → "how do we show it", per the product rules:
     *
     *   - SBS mode → split the frame left/right per eye (half-SBS passthrough OR full-SBS).
     *   - OU mode  → convert over-under to SBS (the app's signature feature).
     *   - 2D (Off) → do NOT cut. On the glasses' ultrawide panel duplicate the frame into both
     *                eye-halves so it sits centred per eye; Lazy-3D is offered for depth synth.
     *
     * Auto-detection picks the mode from the source layout. Half-SBS (wide) and Half/Full-OU
     * (tall) are detectable by aspect; Full-SBS in a 16:9 frame is NOT (it looks like 2D), so
     * the user can select it explicitly. A manual choice ([manualStereoMode]) sticks
     * for the clip and is persisted.
     */
    private fun applyRenderMode() {
        // PC Link picks its layout from the server's `config`, never from aspect-ratio detection:
        // the desktop canvas is ultrawide by design, which the heuristic below would read as SBS.
        if (isPcLinkMode) {
            updateFilmOrientation()
            applyPcLinkRenderConfig()
            return
        }
        val ultrawide = activeDisplayIsUltrawide()
        renderedForUltrawide = ultrawide
        resolvedStereoMode = resolveStereoMode()
        when (stereoMode) {
            StereoMode.Sbs -> { renderSourceIsSbs = true; renderDuplicateMono = false }
            StereoMode.Ou -> { renderSourceIsSbs = false; renderDuplicateMono = false }
            StereoMode.Off -> {
                renderSourceIsSbs = false
                // On the wide glasses panel, centre 2D per eye by duplicating into both halves.
                renderDuplicateMono = ultrawide
            }
        }
        val aspect = if (lastVideoHeight > 0) lastVideoWidth.toFloat() / lastVideoHeight else 0f
        android.util.Log.i(
            "XPlayer2",
            "applyRenderMode: ${lastVideoWidth}x${lastVideoHeight} aspect=${"%.2f".format(aspect)} stereoMode=$stereoMode sourceIsSbs=$renderSourceIsSbs dup=$renderDuplicateMono manual=$manualStereoMode"
        )
        applyRenderConfig()
        btnSbsRef?.let { applySbsButtonVisual(it) }
        updateStereoControlButtons()
        // The phone-side remote sets its labels once on resume — if the mode was auto-derived
        // here afterwards (e.g. Full-SBS detected on the first frame), refresh it so its SBS
        // button doesn't keep showing "2D" while the picture is correctly SBS.
        RemoteControlActivity.currentInstance?.syncControls()
        applySbsShiftIfNeeded()
        applyVideoPipeline()
        updateStereoWatch()
        matchGlassesToPicture()
    }

    /** The panel shape the last [applyRenderMode] worked for. */
    private var renderedForUltrawide = false

    // --- What the picture itself says about a film without a tag, see [StereoFrameDetector] ---

    private var stereoDetector: StereoFrameDetector? = null
    private var seenStereoMode: StereoMode? = null
    private var watchedView: OuToSbsGlView? = null
    private val watchWorker by lazy {
        java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "StereoWatch").apply { isDaemon = true } }
    }
    private val watchBusy = java.util.concurrent.atomic.AtomicBoolean(false)

    /**
     * Looks at a frame now and then for as long as the answer matters: on a screen for both eyes, or
     * on glasses that can become one, and only when neither the user nor the file has said it. The
     * depth conversion needs the same snapshots, and it is a choice of the user, so it goes first.
     */
    private fun updateStereoWatch() {
        val tagged = taggedPair()
        val view = activeGlView()?.takeIf {
            !isPcLinkMode && !lazy3dEnabled && manualStereoMode == null && !tagged &&
                lastVideoWidth > 0 && (presentation != null || activeDisplayIsUltrawide())
        }
        stereoDetector?.pairExpected = pairExpected()
        if (view === watchedView) return
        stopStereoWatch()
        if (view == null) return
        watchedView = view
        val detector = stereoDetector ?: StereoFrameDetector().also { it.pairExpected = pairExpected(); stereoDetector = it }
        val generation = sourceGeneration
        view.setDepthReadbackIntervalNanos(watchInterval())
        view.setOnFrameReadbackListener { pixels, w, h, _ ->
            if (!watchBusy.compareAndSet(false, true)) return@setOnFrameReadbackListener
            try { watchWorker.execute {
                val seen = try { if (detector.add(pixels, w, h)) detector.layout else null } finally { watchBusy.set(false) }
                if (seen != null) uiHandler.post {
                    if (generation != sourceGeneration || isDestroyed) return@post
                    android.util.Log.i("XPlayer2", "The picture looks like $seen")
                    seenStereoMode = seen
                    if (watchedView === view) view.setDepthReadbackIntervalNanos(watchInterval())
                    applyRenderMode()
                }
            } } catch (_: java.util.concurrent.RejectedExecutionException) {
                // The player closes, and the picture had one more frame.
                watchBusy.set(false)
            }
        }
    }

    private fun pairExpected(): Boolean {
        val shape = SourceLayoutRule.guess(lastVideoWidth, lastVideoHeight, lastVideoRotation)
        return stereoFromName() != null || shape == SourceLayoutRule.SBS ||
            shape == SourceLayoutRule.OU && !SourceLayoutRule.mayBeOrdinary(lastVideoWidth.toFloat() / lastVideoHeight)
    }

    /** Once the picture has said something, it is only watched for a sign that this was wrong. */
    private fun watchInterval() = if (seenStereoMode == null) StereoFrameDetector.INTERVAL_NANOS
    else StereoFrameDetector.LATER_INTERVAL_NANOS

    private fun stopStereoWatch() {
        val view = watchedView ?: return
        watchedView = null
        // The depth conversion may have taken the snapshots over meanwhile, but not at this pace.
        if (depthWorker == null) view.setOnFrameReadbackListener(null)
        view.setDepthReadbackIntervalNanos(depthThermal?.level?.readbackIntervalNanos ?: 0L)
    }

    // --- 2D and 3D mode of the glasses during a film, see [GlassesModeSwitch] ---

    /** Modes still to be tried for the switch in progress, the best first. Null when there is none. */
    private var modesToTry: List<Int>? = null
    private var modeRequestedAtMs = 0L
    private var panelLostAtMs = 0L
    /** The mode before the display went away, and what the glasses said after it. */
    private var modeBeforeLoss: Int? = null
    private var modeAfterLoss: Int? = null
    private var pausedForPanel = false
    private var noisyPauseAtMs = 0L

    /** What the glasses were last switched for by themselves: once is a help, twice is a fight. */
    private var autoSwitchedFor3d = false

    private val modeCheck = Runnable { checkGlassesMode() }

    /**
     * The picture needs both eyes, and the glasses show one: switch them, or say how to. This is
     * done once per film and choice of layout, so whoever puts the glasses back to 2D has it so.
     */
    private fun matchGlassesToPicture() {
        // A desktop has no layout of its own: the PC follows the glasses, never the other way.
        if (isPcLinkMode) return
        if (!(getStereoSbs() || lazy3dEnabled)) {
            // Between two presentations the layout is worked out for the phone, and that says nothing.
            if (presentation != null && panelLostAtMs == 0L) autoSwitchedFor3d = false
            return
        }
        if (presentation == null || modesToTry != null || panelLostAtMs != 0L || autoSwitchedFor3d) return
        // What is known so far may be about another film. Asked again when this one has opened.
        if (!savedSettled && !sourceOpened && atPlainWebAddress()) return
        // Right already. From here on 2D is somebody's choice, made with the glasses' own button.
        if (activeDisplayIsUltrawide()) {
            autoSwitchedFor3d = true
            return
        }
        // An upright picture may be just that, and a name may only sound like 3D. Wait for what the
        // picture says.
        val aspect = if (lastVideoHeight > 0) lastVideoWidth.toFloat() / lastVideoHeight else 0f
        if ((SourceLayoutRule.mayBeOrdinary(aspect) || SourceLayoutRule.guess(lastVideoWidth, lastVideoHeight, lastVideoRotation) == SourceLayoutRule.MONO) &&
            !lazy3dEnabled && manualStereoMode == null && detectedSourceStereoMode == null && seenStereoMode == null) return
        autoSwitchedFor3d = true
        val glasses = acquiredGlasses
        val modes = glasses?.offeredModes().orEmpty()
        if (glasses?.currentState() == GlassesController.ConnectionState.Connected && modes.isNotEmpty()) {
            modeToRestore = glasses.lastMode()
            switchGlasses(GlassesModeSwitch.modesFor(stereo = true, modes), wide = true)
        } else explainGlassesNot3d()
    }

    /** Tries [modes] one after the other until the glasses are in 3D ([wide]), or in 2D. */
    private fun switchGlasses(modes: List<Int>, wide: Boolean) {
        val glasses = acquiredGlasses
        val mode = modes.firstOrNull()
        uiHandler.removeCallbacks(modeCheck)
        wantedPanel3d = wide
        if (glasses == null || mode == null) {
            onSwitchFailed()
            return
        }
        modesToTry = modes.drop(1)
        modeRequestedAtMs = android.os.SystemClock.uptimeMillis()
        panelBrand = glasses.currentBrand() ?: panelBrand
        android.util.Log.i("XPlayer2", "Switching the glasses to 0x${mode.toString(16)}")
        val seq = ++switchSeq
        glasses.setDisplayMode(mode) { ok ->
            if (isFinishing || isDestroyed || seq != switchSeq) return@setDisplayMode
            if (ok) {
                RemoteControlActivity.currentInstance?.syncControls()
                uiHandler.postDelayed(modeCheck, MODE_CHECK_MS)
            } else {
                modeRequestedAtMs = 0L
                // RayNeo is opened by the first command that needs it, after a question to the user.
                if (glasses.currentBrand() == GlassesController.Brand.RAYNEO && glasses.requestRayneoControl(mode) {
                        if (isFinishing || isDestroyed) return@requestRayneoControl
                        wantedPanel3d = wide
                        modesToTry = modes.drop(1)
                        modeRequestedAtMs = android.os.SystemClock.uptimeMillis()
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
        if (panelLostAtMs != 0L) {
            tryNextModeWhileAway(rest)
            return
        }
        if (presentation == null || isFinishing || isDestroyed) {
            modesToTry = null
            return
        }
        acquiredGlasses?.refreshDisplayMode()
        val wide = wantedPanel3d
        if (wide == null) {
            modesToTry = null
            return
        }
        if (activeDisplayIsUltrawide() == wide) {
            modesToTry = null
            modeToRestore = null
            modeRequestedAtMs = 0L
            RemoteControlActivity.currentInstance?.syncControls()
            matchGlassesToPicture() // another film may have been opened meanwhile
        } else switchGlasses(rest, wide)
    }

    /**
     * The command was taken, and no display came back: the phone, the cable or a hub cannot carry
     * that mode. One more is tried, and then the glasses get the mode back that did work.
     */
    private fun tryNextModeWhileAway(rest: List<Int>) {
        val away = android.os.SystemClock.uptimeMillis() - panelLostAtMs
        if (away < NO_PICTURE_MS || findPanel() != null) {
            uiHandler.postDelayed(modeCheck, PANEL_POLL_MS)
            return
        }
        val before = modeToRestore ?: return
        if (!GlassesController.anyAttached(this)) return
        val next = rest.firstOrNull()
        if (next == null) modeToRestore = null
        android.util.Log.w("XPlayer2", "No display in the new mode")
        switchGlasses(if (next != null) listOf(next) else listOf(before), wantedPanel3d ?: return)
    }

    private fun onSwitchFailed() {
        modesToTry = null
        modeToRestore = null
        if (panelLostAtMs != 0L) return // nothing to look at, and the reconcile decides
        modeRequestedAtMs = 0L
        if (wantedPanel3d == true) explainGlassesNot3d()
        else AppNotice.show(this, R.string.glasses_send_failed, Toast.LENGTH_SHORT)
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
    internal fun showGlassesMenu(host: Activity) {
        val glasses = acquiredGlasses ?: return
        if (host.isFinishing || host.isDestroyed) return
        GlassesController.attachedSelfManagedLabel(this)?.let { label ->
            com.teleteh.xplayer2.ui.XbxGuide.show(host, label, offerHide = false)
            return
        }
        val modes = glasses.offeredModes()
        if (modes.isEmpty()) return
        if (glasses.currentState() == GlassesController.ConnectionState.NeedsPermission) {
            glasses.requestPermissionAgain()
            return
        }
        val generation = sourceGeneration
        Sbs3dDialog.builder(host)
            .setTitle(R.string.glasses_mode_title)
            .setItems(modes.map { glasses.modeLabel(host, it) }.toTypedArray()) { _, which ->
                chooseGlassesMode(modes[which], generation)
            }
            .setNegativeButton(R.string.common_cancel, null)
            .show()
    }

    /** One mode of the glasses as a sheet lists it. */
    internal class GlassesModeChoice(val label: String, val checked: Boolean, val pick: () -> Unit)

    /**
     * The modes to list in place, or null when [showGlassesMenu] has to take over: glasses that
     * switch themselves, a missing USB permission, or nothing to offer.
     */
    internal fun glassesModeChoices(host: Activity): List<GlassesModeChoice>? {
        val glasses = acquiredGlasses ?: return null
        if (GlassesController.attachedSelfManagedLabel(this) != null) return null
        val modes = glasses.offeredModes()
        if (modes.isEmpty()) return null
        if (glasses.currentState() == GlassesController.ConnectionState.NeedsPermission) return null
        val wide = activeDisplayIsUltrawide()
        val current = glasses.lastMode().takeIf { GlassesProtocol.is3DMode(it) == wide }
        val generation = sourceGeneration
        return modes.map { mode ->
            GlassesModeChoice(glasses.modeLabel(host, mode), mode == current) {
                chooseGlassesMode(mode, generation)
            }
        }
    }

    private fun chooseGlassesMode(mode: Int, generation: Long) {
        if (generation != sourceGeneration || isFinishing || isDestroyed) return
        val glasses = acquiredGlasses ?: return
        autoSwitchedFor3d = true
        if (panelLostAtMs == 0L) modeToRestore = glasses.lastMode()
        switchGlasses(listOf(mode), GlassesProtocol.is3DMode(mode))
    }

    /** The name of the mode the glasses are in, or null when the remote has nothing to offer. */
    internal fun glassesModeLabel(): String? {
        if (presentation == null) return null
        if (GlassesController.attachedSelfManagedLabel(this) == null && acquiredGlasses?.offeredModes().isNullOrEmpty()) return null
        val wide = activeDisplayIsUltrawide()
        val glasses = acquiredGlasses
        // The panel is the truth, the mode adds the refresh rate when it agrees with it.
        val mode = glasses?.lastMode()?.takeIf { GlassesProtocol.is3DMode(it) == wide && it in glasses.offeredModes() }
        return if (mode != null) glasses.modeLabel(this, mode)
        else getString(if (wide) R.string.glasses_mode_3d_plain else R.string.glasses_mode_2d_plain)
    }

    /**
     * The display with the picture has gone. Hold the film, or the PC Link session, until it is
     * clear why.
     */
    private fun onPanelRemoved() {
        if (panelLostAtMs != 0L || presentation == null) return
        panelLostAtMs = android.os.SystemClock.uptimeMillis()
        applyPcAudioMute()
        modeAfterLoss = null
        modeBeforeLoss = acquiredGlasses?.lastMode()
        // With the sound on the glasses, the player may have paused itself a moment earlier.
        val justSilenced = noisyPauseAtMs != 0L && panelLostAtMs - noisyPauseAtMs < NOISY_BEFORE_LOSS_MS
        player?.let { if (it.playWhenReady || justSilenced) { pausedForPanel = true; it.pause() } }
        val lostAt = panelLostAtMs
        // Twice: at the start of a change the glasses may still name the old mode, or not answer.
        // So the old mode counts only when the second answer has it as well, or there is none.
        var first: Int? = null
        for (delay in MODE_READ_DELAYS_MS) uiHandler.postDelayed({
            if (panelLostAtMs != lostAt) return@postDelayed
            acquiredGlasses?.readDisplayMode { mode ->
                if (panelLostAtMs != lostAt) return@readDisplayMode
                if (delay == MODE_READ_DELAYS_MS.last()) modeAfterLoss = mode ?: modeAfterLoss ?: first
                else if (mode != modeBeforeLoss) modeAfterLoss = mode
                else first = mode
            }
        }, delay)
    }

    /** @return true while the missing display may still be glasses that change their mode. */
    private fun waitsForPanel(): Boolean {
        if (panelLostAtMs == 0L) return false
        val now = android.os.SystemClock.uptimeMillis()
        val brand = panelBrand ?: acquiredGlasses?.currentBrand() ?: GlassesController.attachedModels(this).keys.firstOrNull()
        val verdict = GlassesModeSwitch.judge(
            brand = brand,
            requestedAgoMs = if (modeRequestedAtMs == 0L) null else now - modeRequestedAtMs,
            lostAgoMs = now - panelLostAtMs,
            usbAttached = GlassesController.anyAttached(this),
            modeBefore = modeBeforeLoss,
            modeNow = modeAfterLoss,
        )
        return verdict == GlassesModeSwitch.Verdict.WAIT
    }

    /** The film is on the glasses again: go on from the same place. */
    private fun onPanelBack() {
        panelBrand = acquiredGlasses?.currentBrand() ?: panelBrand
        // To know a change of mode from glasses taken off, their mode has to be known beforehand.
        if (panelLostAtMs == 0L) {
            acquiredGlasses?.refreshDisplayMode()
            return
        }
        android.util.Log.i("XPlayer2", "The glasses are back after ${android.os.SystemClock.uptimeMillis() - panelLostAtMs} ms")
        panelLostAtMs = 0L
        applyPcAudioMute()
        // Until the check below, the display may go once more.
        if (modesToTry == null) modeRequestedAtMs = 0L
        if (pausedForPanel) {
            pausedForPanel = false
            player?.play()
        }
        acquiredGlasses?.refreshDisplayMode()
        if (modesToTry != null) {
            uiHandler.removeCallbacks(modeCheck)
            uiHandler.postDelayed(modeCheck, MODE_CHECK_BACK_MS)
        } else matchGlassesToPicture() // the film may have turned out to be 3D meanwhile
        RemoteControlActivity.currentInstance?.syncControls()
    }

    private fun forgetModeSwitch() {
        pausedForPanel = false
        noisyPauseAtMs = 0L
        autoSwitchedFor3d = false
        explainWhenRemoteIsUp = false
        // Another film opened while the display is away waits for it just the same.
        if (presentation != null && panelLostAtMs != 0L && !isDestroyed) return
        uiHandler.removeCallbacks(modeCheck)
        modesToTry = null
        modeToRestore = null
        wantedPanel3d = null
        switchSeq++
        modeRequestedAtMs = 0L
        panelLostAtMs = 0L
        applyPcAudioMute()
    }

    private var explainWhenRemoteIsUp = false

    /** The phone's remote for what is on the glasses now, when there is one. */
    private fun remoteInFront(): Activity? =
        if (isPcLinkMode) PcLinkRemoteActivity.currentInstance else RemoteControlActivity.currentInstance

    internal fun onRemoteResumed() {
        if (!explainWhenRemoteIsUp) return
        explainWhenRemoteIsUp = false
        if (presentation != null && !activeDisplayIsUltrawide()) explainGlassesNot3d()
    }

    /**
     * Tell the user that a 3D picture is on glasses in 2D, when the app cannot switch them itself.
     * Shown on whichever activity is in front (the remote, when the picture is on the glasses).
     */
    private fun explainGlassesNot3d() {
        // The remote is about to cover this window, and a dialog on it with it.
        if (presentation != null && remoteInFront() == null) {
            explainWhenRemoteIsUp = true
            return
        }
        val host: android.app.Activity = remoteInFront() ?: this
        if (host.isFinishing || host.isDestroyed) return
        // xbx a01 / a01+ switch with their own X button: the generic text does not say how, and the
        // longer guide must not vanish after 5 s, so it stays until OK.
        GlassesController.attachedSelfManagedLabel(this)?.let { label ->
            com.teleteh.xplayer2.ui.XbxGuide.show(host, label, offerHide = false)
            return
        }
        val rayneo = GlassesController.attachedModels(this).containsKey(GlassesController.Brand.RAYNEO)
        try {
            Sbs3dDialog.builder(host)
                .setMessage(if (rayneo) R.string.glasses_rayneo_manual else R.string.glasses_not_3d_warning)
                .setPositiveButton(android.R.string.ok, null)
                .show()
        } catch (t: Throwable) {
            // A dying host window must never take playback down with it.
            android.util.Log.w("XPlayer2", "glasses-not-3D warning failed to show: ${t.message}")
        }
    }

    /**
     * Switch the activity window between SDR and HDR colour mode based on the selected
     * video track. HDR mode requires API 26+ and is silently ignored by devices that don't
     * actually have an HDR-capable display, so it's safe to set unconditionally on supported
     * sources. The DIRECT video pipeline (PlayerView SurfaceView) benefits most — HDR
     * content can then bypass the SDR tone-map that Android would otherwise apply.
     */
    private fun updateHdrColorMode(isHdr: Boolean) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val target = if (isHdr) ActivityInfo.COLOR_MODE_HDR else ActivityInfo.COLOR_MODE_DEFAULT
        if (window.colorMode != target) {
            try {
                window.colorMode = target
                android.util.Log.i("XPlayer2", "Window colorMode = ${if (isHdr) "HDR" else "DEFAULT"}")
            } catch (e: Throwable) {
                android.util.Log.w("XPlayer2", "Failed to set window colorMode", e)
            }
        }
    }

    /**
     * Decide whether to route video through our GL pipeline (OuToSbsGlView) or straight to
     * PlayerView's SurfaceView, and apply the switch on ExoPlayer if it changed.
     *
     * Direct SurfaceView is preferable when no transform is needed: less GPU work, lower
     * battery, and HDR/wide-gamut content reaches the display without an intermediate 8-bit
     * RGB texture pass. We fall back to GL whenever we have to manipulate the picture:
     *   - SBS toggle is ON (OU→SBS or SBS-source split)
     *   - Ultrawide screen + non-stereo source (we duplicate mono into both halves)
     *   - An external Presentation surface owns the output
     */
    private fun applyVideoPipeline() {
        val exo = player ?: return
        updateVideoOutput()
        if (presentation != null) {
            // External display owns the surface; do nothing here.
            currentPipeline = VideoPipeline.GL
            return
        }

        // GL pass is needed whenever we transform the picture: SBS split/convert, or
        // duplicate-mono on an ultrawide panel. Plain mono passthrough goes DIRECT for
        // best quality / battery. lazy3dEnabled is a safety net: its display gate
        // (hasLazy3dDisplay) means GL is normally already on via presentation/ultrawide,
        // but the depth warp + frame readback live in the GL view, so a transitional
        // state must never leave Lazy 3D running on a DIRECT pipeline (it would silently
        // render nothing while burning inference).
        val needsGl = getStereoSbs() || renderDuplicateMono || lazy3dEnabled
        val target = if (needsGl) VideoPipeline.GL else VideoPipeline.DIRECT
        if (target == currentPipeline) return

        currentPipeline = target
        when (target) {
            VideoPipeline.GL -> {
                playerView.videoSurfaceView?.visibility = View.GONE
                glView?.visibility = View.VISIBLE
                glSurface?.let { exo.setVideoSurface(it) }
                android.util.Log.i("XPlayer2", "Pipeline: GL")
            }
            VideoPipeline.DIRECT -> {
                playerView.videoSurfaceView?.visibility = View.VISIBLE
                glView?.visibility = View.GONE
                // Disconnect from GL surface, then rebind PlayerView so it grabs its own surface back.
                exo.clearVideoSurface()
                playerView.player = null
                playerView.player = exo
                android.util.Log.i("XPlayer2", "Pipeline: DIRECT (no GL pass)")
            }
        }
    }

    private fun applyResizeMode() {
        btnResizeModeRef?.text = "${getString(R.string.remote_aspect)} · ${resizeModeLabel(resizeMode)}"
        playerView.pictureMode = resizeMode
        activeGlView()?.updateResizeMode(resizeMode)
    }

    private fun bestTitleForCurrent(): String {
        val cached = currentResolvedTitle
        if (!cached.isNullOrBlank()) return cached
        val uri = sourceUri
        val exo = player
        val metaTitle = exo?.currentMediaItem?.mediaMetadata?.title?.toString()
        if (!metaTitle.isNullOrBlank()) return metaTitle
        if (uri != null) {
            return uri.lastPathSegment ?: uri.toString()
        }
        return metaTitle ?: ""
    }

    private fun updateCenterTitle() {
        val t = bestTitleForCurrent()
        currentResolvedTitle = t
        titleCenterView?.text = t
    }

    private fun tryProbeTitleFromRetriever() {
        val uri = sourceUri ?: return
        val probe = TitleProbe(sourceGeneration, uri.toString())
        val context = applicationContext
        lifecycleScope.launch {
            fun applyTitle(title: String?) {
                if (title.isNullOrBlank() || title == currentResolvedTitle) return
                if (isDestroyed || !probe.matches(sourceGeneration, sourceUri?.toString())) return
                setResolvedTitle(title)
                titleCenterView?.text = title
                saveProgress()
            }

            if (needsDisplayName(currentResolvedTitle, uri.lastPathSegment)) {
                val name = context.contentResolver.displayName(uri)
                if (!probe.matches(sourceGeneration, sourceUri?.toString())) return@launch
                if (needsDisplayName(currentResolvedTitle, uri.lastPathSegment)) applyTitle(name)
            }
            // A name from the library, a drive or a DLNA server is better than the file's own tag,
            // which is often the name of the release. The tag is for a link like ".../24.mkv".
            if (!needsDisplayName(currentResolvedTitle, uri.lastPathSegment)) return@launch
            if (!needsTagTitle(uri.scheme, uri.lastPathSegment)) return@launch
            val title = withContext(Dispatchers.IO) {
                val tag = runCatching {
                    val retriever = MediaMetadataRetriever()
                    try {
                        retriever.setDataSource(context, uri)
                        retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                    } finally {
                        retriever.release()
                    }
                }.getOrNull()
                usefulTitle(tag) ?: titleFromFileHead(uri)
            }
            if (needsDisplayName(currentResolvedTitle, uri.lastPathSegment)) applyTitle(title)
        }
    }

    /** The title inside a Matroska file, else the file name the server gives. Blocking. */
    private fun titleFromFileHead(uri: Uri): String? = runCatching {
        val source = mediaDataSourceFactory().createDataSource()
        try {
            source.open(androidx.media3.datasource.DataSpec.Builder().setUri(uri).setLength(TITLE_HEAD_BYTES.toLong()).build())
            val head = ByteArray(TITLE_HEAD_BYTES)
            var length = 0
            var found = MatroskaTitle.Result(null, more = true)
            while (found.more && length < head.size) {
                val n = source.read(head, length, minOf(head.size - length, TITLE_READ_BYTES))
                if (n == C.RESULT_END_OF_INPUT) break
                length += n
                found = MatroskaTitle.find(head, length)
            }
            usefulTitle(found.title) ?: source.responseHeaders.entries
                .firstOrNull { it.key.equals("Content-Disposition", ignoreCase = true) }
                ?.value?.firstNotNullOfOrNull(::fileNameFromDisposition)
        } finally {
            source.close()
        }
    }.getOrNull()

    /** Use the window that received the tap or D-pad press, including the foreground remote. */
    internal fun showStereoMenu(host: Activity) {
        if (isPcLinkMode || host.isFinishing || host.isDestroyed) return
        val generation = sourceGeneration
        Sbs3dDialog.builder(host)
            .setTitle(R.string.menu_stereo)
            .setSingleChoiceItems(stereoChoiceLabels(host).toTypedArray(), selectedStereoChoice()) { _, index ->
                chooseStereo(host, index, generation)
            }
            .show()
    }

    internal fun stereoChoiceLabels(host: Context): List<String> = StereoChoice.entries.map { choice ->
        host.getString(
            when (choice) {
                StereoChoice.Auto -> R.string.player_auto
                StereoChoice.Flat -> R.string.glasses_mode_2d_plain
                StereoChoice.Sbs -> R.string.menu_stereo_short
                StereoChoice.Ou -> R.string.remote_ou_to_sbs
                StereoChoice.Convert -> R.string.remote_lazy3d
            }
        )
    }

    internal fun selectedStereoChoice(): Int =
        StereoChoice.entries.indexOf(StereoChoice.current(manualStereoMode, lazy3dEnabled))

    /** An entry of [stereoChoiceLabels] was picked on [host]. */
    internal fun chooseStereo(host: Activity, index: Int, generation: Long = sourceGeneration) {
        if (isPcLinkMode || generation != sourceGeneration || isFinishing || isDestroyed) return
        val choice = StereoChoice.entries[index]
        if (choice.depth) {
            if (!lazy3dEnabled) offerDepthModelPicker(host, generation)
        } else {
            applyStereoChoice(choice)
        }
    }

    private fun offerDepthModelPicker(host: Activity, generation: Long) {
        val models = DepthModelManager.DepthModel.entries.filter { it.selectable }
        fun select(model: DepthModelManager.DepthModel) {
            if (generation != sourceGeneration || isFinishing || isDestroyed) return
            fun start(allowMetered: Boolean) {
                if (generation != sourceGeneration || isFinishing || isDestroyed) return
                DepthModelManager.setActiveModel(this, model)
                applyStereoChoice(StereoChoice.Convert, allowMetered)
            }
            val manager = DepthModelManager(applicationContext, model)
            if (manager.isAvailable() || manager.canDownloadAutomatically()) {
                start(allowMetered = false)
            } else {
                Sbs3dDialog.builder(host)
                    .setMessage(R.string.depth_model_confirm_data)
                    .setNegativeButton(R.string.common_cancel, null)
                    .setPositiveButton(R.string.depth_model_download) { _, _ -> start(allowMetered = true) }
                    .show()
            }
        }
        if (models.size == 1) {
            select(models.single())
            return
        }
        val active = DepthModelManager.activeModel(this)
        val labels = models.map { host.getString(it.uiLabelRes) }
        Sbs3dDialog.builder(host)
            .setTitle(R.string.depth_model_picker_title)
            .setSingleChoiceItems(labels.toTypedArray(), models.indexOf(active)) { _, index -> select(models[index]) }
            .show()
    }

    private fun applyStereoChoice(choice: StereoChoice, allowMetered: Boolean = false) {
        manualStereoMode = choice.manual
        // A new choice may need the other mode of the glasses again.
        autoSwitchedFor3d = false
        setLazy3dEnabled(choice.depth, allowMetered)
        applyRenderMode()
        AppNotice.show(this, getStereoModeLabel(), Toast.LENGTH_SHORT)
        saveProgress()
    }

    // "Is any stereo split active" — true for both OU→SBS and SBS modes, false for 2D.
    // Used by the pipeline / shift / save paths that only care whether we're splitting at all.
    private fun getStereoSbs(): Boolean = stereoMode != StereoMode.Off

    /** The swap the renderer is handed right now: the preference for a film, never for a cast. */
    private fun rendererSwapFlag(): Boolean =
        StereoEyeSwap.rendererFlag(pcLink = isPcLinkMode, preference = swapEyes)

    /**
     * Re-read the swap-eyes preference and hand it to every render target. Called on resume, and
     * by [MainActivity] the moment its toolbar switch is flipped while this player is alive behind
     * it: a renderer flag, so the next frame is the other way round and nothing is re-prepared.
     */
    fun applySwapEyesPreference() {
        swapEyes = StereoEyeSwap.isEnabled(this)
        val flag = rendererSwapFlag()
        for (v in listOfNotNull(glView, presentation?.renderView)) v.setSwapEyes(flag)
    }

    // --- SBS vertical shift to approximate 16:9 without bars ---
    private fun applySbsShiftIfNeeded() {
        val gl = activeGlView() ?: return
        if (!sbsShiftEnabled || !getStereoSbs()) {
            gl.setEyeVerticalShiftNormalized(0f, 0f)
            gl.setPerEyeLetterboxPx(0f, referenceHeightPx = 1f)
            return
        }
        val w = lastVideoWidth
        val h = lastVideoHeight
        if (w <= 0 || h <= 0) {
            gl.setEyeVerticalShiftNormalized(0f, 0f)
            gl.setPerEyeLetterboxPx(0f, referenceHeightPx = 1f)
            return
        }
        // Compute desired half height for 16:9 based on HALF video width (each SBS half uses half width)
        val targetHalfH = kotlin.math.round((w / 2f) * 9f / 16f)
        // OU source half height is h/2
        val halfH = h / 2f
        val delta = (targetHalfH - halfH).toInt()
        if (delta <= 0) {
            // Already 16:9 or taller; no padding
            gl.setEyeVerticalShiftNormalized(0f, 0f)
            gl.setPerEyeLetterboxPx(0f, referenceHeightPx = halfH.coerceAtLeast(1f))
            return
        }
        // Fine-tune: use 90% of delta as one-sided pad per half in source pixels
        val pad = delta * 0.9f
        gl.setEyeVerticalShiftNormalized(0f, 0f)
        gl.setPerEyeLetterboxPx(pad, referenceHeightPx = halfH)
    }

    // Entry point used by lifecycle callbacks (config change / resume). The actual decision
    // lives in applyRenderMode(), which is layout-driven and targets the active view.
    private fun updateSbsUi() {
        applyRenderMode()
        foldPlayerLayout?.refresh()
    }

    private fun applySbsButtonVisual(btn: MaterialButton) {
        // Reflect the 4-state mode (2D / Lazy 3D / OU→SBS / SBS): label + filled (active) vs 2D outline.
        btn.text = getStereoModeLabel()
        // Keep the menu available so a real stereo source can bypass a pending download.
        val active = lazy3dEnabled || stereoMode != StereoMode.Off
        btn.isChecked = active
        applyToggleButtonVisual(btn, active)
    }

    /** Filled accent (on) vs outlined-white (off) — shared by the stereo and Lazy-3D toggles. */
    private fun themeColor(attr: Int): Int {
        val tv = android.util.TypedValue()
        theme.resolveAttribute(attr, tv, true)
        return tv.data
    }

    private fun applyToggleButtonVisual(btn: MaterialButton, on: Boolean) {
        if (on) {
            btn.backgroundTintList = ColorStateList.valueOf(themeColor(androidx.appcompat.R.attr.colorPrimary))
            btn.setTextColor(themeColor(com.google.android.material.R.attr.colorOnPrimary))
            btn.strokeColor = ColorStateList.valueOf(Color.TRANSPARENT)
            btn.strokeWidth = 0
        } else {
            btn.backgroundTintList = ColorStateList.valueOf(Color.TRANSPARENT)
            btn.setTextColor(Color.WHITE)
            btn.strokeColor = ColorStateList.valueOf(Color.WHITE)
            btn.strokeWidth = (2 * resources.displayMetrics.density).toInt()
        }
    }

    private fun updateStereoControlButtons() {
        // Vertical padding is meaningful only for OU→SBS.
        btnShiftRef?.visibility = if (isOuSbsMode()) View.VISIBLE else View.GONE
        // With the glasses as the only screen there is no phone remote to set the depth from.
        btnDepthRef?.visibility = if (lazy3dEnabled) View.VISIBLE else View.GONE
        btnDepthRef?.text = getString(R.string.remote_depth, lazy3dStrength())
    }

    /** How deep a converted 2D film looks. */
    private fun showDepthMenu() {
        val sheet = playerSheet("2D→3D")
        sheet.content {
            val depth = lazy3dStrength()
            addStepper(
                getString(R.string.remote_depth, depth),
                getString(R.string.remote_depth_less), getString(R.string.remote_depth_more),
                depth > Lazy3dStrength.MIN, depth < Lazy3dStrength.MAX
            ) {
                stepLazy3dStrength(it)
                updateStereoControlButtons()
            }
        }
        showMenuSheet(sheet)
    }

    // syncSbsButtons no longer needed with single toolbar

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        updateSbsUi()
        // Turned by hand, a pair becomes one picture and back.
        if (presentation == null && !isPcLinkMode) applyRenderConfig()
    }


    // ========== Public methods for RemoteControlActivity ==========

    fun getCurrentTitle(): String = currentResolvedTitle ?: sourceUri?.lastPathSegment ?: ""

    fun getCurrentPosition(): Long = player?.currentPosition ?: 0L

    fun getDuration(): Long = player?.duration?.takeIf { it > 0 } ?: 0L

    /** While the film is held for the glasses: whether it goes on when they are back. */
    fun isPlaying(): Boolean = if (panelLostAtMs != 0L) pausedForPanel else player?.isPlaying ?: false

    fun togglePlayPause() {
        // Held until the glasses are back: the press says what happens then.
        if (panelLostAtMs != 0L) {
            pausedForPanel = !pausedForPanel
            RemoteControlActivity.currentInstance?.onTransportChanged()
            return
        }
        player?.let { exo ->
            // Not play(): after the end of a film it changes nothing. This one starts it over.
            if (exo.isPlaying) exo.pause() else Util.handlePlayButtonAction(exo)
        }
    }

    /**
     * False for a film known to be impossible to wind: a seek would start it from the beginning.
     * One that is still being opened is not known yet, and the seek waits for it.
     */
    private fun canSeek(): Boolean {
        val exo = player ?: return false
        if (!sourceOpened || exo.isCurrentMediaItemSeekable || exo.currentTimeline.isEmpty) return true
        return exo.currentTimeline.getWindow(exo.currentMediaItemIndex, Timeline.Window()).isPlaceholder
    }

    fun seekTo(positionMs: Long) {
        if (!canSeek()) return
        player?.seekTo(positionMs.coerceAtLeast(0))
        flashGlassesOsd()
    }

    fun seekRelative(deltaMs: Long) {
        if (!canSeek()) return
        player?.let { exo ->
            // duration is C.TIME_UNSET (negative) for live streams and while buffering: no upper
            // bound then, or every relative seek would clamp to 0.
            val dur = exo.duration
            val target = (exo.currentPosition + deltaMs).coerceAtLeast(0)
            exo.seekTo(if (dur != C.TIME_UNSET && dur > 0) target.coerceAtMost(dur) else target)
        }
        flashGlassesOsd()
    }

    /** Feedback on the goggles for remote actions: flash the transport OSD there for ~2 s.
     *  No-op when there's no external presentation (phone-only or glasses-as-primary/TV-box
     *  playback, where PlayerActivity's own overlay is the visible UI). */
    fun flashGlassesOsd() {
        presentation?.flashOsd()
    }

    fun isStereoSbsEnabled(): Boolean = getStereoSbs()

    /** True only in OU→SBS mode — the vertical Shift control is meaningful only there. */
    fun isOuSbsMode(): Boolean = stereoMode == StereoMode.Ou

    /** Current stereo-mode label for the remote ("2D" / "2D→3D" / "OU→SBS" / "SBS"). */
    fun getStereoModeLabel(): String = when {
        // "2D→3D" (not the internal "Lazy 3D" codename) — this is what the mode button shows.
        lazy3dEnabled -> lazy3dBusyLabel() ?: "2D→3D"
        stereoMode == StereoMode.Ou -> "OU→SBS"
        stereoMode == StereoMode.Sbs -> "SBS"
        else -> "2D"
    }

    /** Button caption during the busy phase ("2D→3D… 37%" download / "2D→3D…" warm-up), else null. */
    private fun lazy3dBusyLabel(): String? = when {
        lazy3dDownloadPct in 0..99 -> "2D→3D… ${lazy3dDownloadPct}%"
        depthSession?.download != null || depthStarting -> "2D→3D…"
        else -> null
    }

    fun isShiftEnabled(): Boolean = sbsShiftEnabled

    fun toggleShift() {
        sbsShiftEnabled = !sbsShiftEnabled
        btnShiftRef?.isChecked = sbsShiftEnabled
        applySbsShiftIfNeeded()
        saveProgress()
    }

    // --- Lazy 3D (depth-based 2D->3D synthesis) ---

    /** Whether the Lazy-3D toggle is currently on. */
    fun isLazy3dEnabled(): Boolean = lazy3dEnabled

    /** Depth of the converted picture in percent of the default, remembered across films. */
    fun lazy3dStrength(): Int = Lazy3dStrength.sane(
        getSharedPreferences(LAZY3D_PREFS, MODE_PRIVATE).getInt(LAZY3D_STRENGTH_KEY, Lazy3dStrength.MIN)
    )

    /** Remote-control entry point: one notch deeper ([steps] > 0) or flatter. */
    fun stepLazy3dStrength(steps: Int) {
        val next = Lazy3dStrength.step(lazy3dStrength(), steps)
        getSharedPreferences(LAZY3D_PREFS, MODE_PRIVATE).edit().putInt(LAZY3D_STRENGTH_KEY, next).apply()
        lazy3dDivergence = LAZY3D_DIVERGENCE * lazy3dModelScale * next / 100f
        // A paused film gets no new depth map that would bring the value along.
        activeGlView()?.setStereoParams(lazy3dDivergence, depthEstimator?.dynamicConvergence ?: 0.5f)
        activeGlView()?.requestRender()
    }

    /**
     * Coarse status for the remote to show feedback right after the toggle is tapped, so the
     * user isn't tempted to tap again while the (slow, off-thread) startup is still spinning up.
     * "Active" means real data is flowing: IMU samples for an XREAL link, or a ready depth model
     * when there's no IMU link.
     */
    fun lazy3dStatus(): Lazy3dStatus {
        if (!lazy3dEnabled) return Lazy3dStatus.Off
        if (depthEstimator?.isReady() == true) return Lazy3dStatus.Active
        // Still downloading the model or warming up → keep reporting Starting (the ~99 MB DA-V2
        // download can outlast the grace window; don't flip to Active while there's no estimator).
        if (depthSession?.download != null || depthStarting) return Lazy3dStatus.Starting
        // Don't keep the remote's toggle locked forever if startup stalls — after a short grace
        // window report Active so the button becomes tappable again (debug line shows the truth).
        val elapsedMs = (System.nanoTime() - lazy3dEnabledAtNanos) / 1_000_000L
        return if (elapsedMs > lazy3dStartupGraceMs) Lazy3dStatus.Active else Lazy3dStatus.Starting
    }

    /** Used on display loss. An explicit conversion request never requires a device allowlist. */
    private fun hasLazy3dDisplay(): Boolean =
        GlassesController.anyAttached(this) ||   // static USB scan — works even without the main screen
            presentation != null ||
            activeDisplayIsUltrawide()

    /**
     * Turn the Lazy-3D feature on or off. Starting it downloads the depth-estimation TFLite model
     * on first use (~65 MB; only the first run on this device pays this cost), then starts
     * depth-based stereo synthesis. Stopping releases it so the feature costs nothing when off.
     */
    private fun setLazy3dEnabled(enabled: Boolean, allowMetered: Boolean = false) {
        if (enabled == lazy3dEnabled) return
        if (enabled) {
            val session = DepthSession(sourceGeneration)
            depthSession = session
            lazy3dEnabledAtNanos = System.nanoTime()
            updateVideoOutput()
            val mgr = DepthModelManager(applicationContext)
            if (mgr.isAvailable()) {
                // Depth model already cached — start the synthesis half now too.
                startLazy3dDepth(session)
            } else {
                // Fetch the depth model in the background and light up depth synthesis once it lands.
                // Show progress while keeping the direct mode menu available.
                AppNotice.show(this, R.string.lazy3d_downloading, Toast.LENGTH_SHORT)
                lazy3dDownloadPct = 0
                btnSbsRef?.let { applySbsButtonVisual(it) }
                RemoteControlActivity.currentInstance?.syncControls()
                // Store the job before launch: a concurrent prefetch may have just filled the cache.
                session.download = lifecycleScope.launch(start = CoroutineStart.LAZY) {
                    var lastShown = -1
                    val ok = mgr.ensureAvailable(allowMetered = allowMetered) { bytes, total ->
                        if (total > 0) {
                            val pct = (bytes * 100 / total).toInt().coerceIn(0, 99)
                            if (pct != lastShown && pct % 5 == 0) {
                                lastShown = pct
                                runOnUiThread {
                                    if (!session.isCurrent(depthSession, sourceGeneration) ||
                                        session.download == null) return@runOnUiThread
                                    lazy3dDownloadPct = pct
                                    btnSbsRef?.let { applySbsButtonVisual(it) }
                                    RemoteControlActivity.currentInstance?.syncControls()
                                }
                            }
                        }
                    }
                    if (!session.isCurrent(depthSession, sourceGeneration)) return@launch
                    lazy3dDownloadPct = -1
                    session.download = null
                    if (ok) {
                        AppNotice.show(this@PlayerActivity, R.string.lazy3d_downloaded, Toast.LENGTH_SHORT)
                        startLazy3dDepth(session)
                    } else {
                        // Download failed — drop the toggle so the button/status don't claim an
                        // "active" Lazy 3D that will never come, and so the user can simply retry.
                        AppNotice.show(this@PlayerActivity, getString(R.string.lazy3d_download_failed_host, mgr.downloadHost()), Toast.LENGTH_LONG)
                        stopLazy3d()
                        applyVideoPipeline()
                        btnSbsRef?.let { applySbsButtonVisual(it) }
                        RemoteControlActivity.currentInstance?.syncControls()
                    }
                }
                session.download?.start()
            }
            if (!session.isCurrent(depthSession, sourceGeneration)) return
            // For a start that did not go through the main screen, or had no unmetered network
            // then. A new model is used the next time the conversion starts. Not when there is no
            // copy yet: ensureAvailable above is already downloading it.
            if (mgr.isCached()) DepthModelManager.keepCurrent(this)

            // If nothing is starting and nothing is in flight (no depth model / download), there's
            // nothing to enable — drop the toggle back off. Startup is async, so check the in-flight
            // flags rather than the not-yet-assigned estimator.
            if (!depthStarting && depthEstimator == null && session.download == null) {
                android.util.Log.w("XPlayer2", "Lazy 3D: nothing to enable, disabling toggle")
                stopLazy3d()
            }
        } else {
            stopLazy3d()
        }
    }

    /**
     * Depth-based stereo synthesis — works with any goggles, but needs the TFLite
     * depth model installed). Called once the model is present. No-op if already running.
     */
    private fun startLazy3dDepth(session: DepthSession) {
        if (depthEstimator != null || depthStarting) return
        depthStarting = true
        lazy3dDownloadPct = -1   // download done (if any) — now warming up
        btnSbsRef?.let { applySbsButtonVisual(it) }
        RemoteControlActivity.currentInstance?.syncControls()
        lifecycleScope.launch {
          if (!session.isCurrent(depthSession, sourceGeneration)) return@launch
          var startingWorker: DepthFrameWorker? = null
          try {
            // Loading the TFLite model + GPU init takes a couple of seconds — do it off the
            // main thread so the toggle doesn't freeze. GL wiring happens back on the main thread.
            val m = DepthModelManager.activeModel(applicationContext)
            lazy3dModelScale = m.divergenceScale
            lazy3dDivergence = LAZY3D_DIVERGENCE * lazy3dModelScale * lazy3dStrength() / 100f
            val estimator = DepthEstimator(m.inputSize, m.gpuSafe, m::mapDepth, m.convergencePct)
            val worker = DepthFrameWorker(estimator, applicationContext)
            startingWorker = worker
            depthStartingWorker = worker
            val ready = worker.start()
            if (!session.isCurrent(depthSession, sourceGeneration)) {
                // stopLazy3d() ran while we were loading (toggle-off, or an off→on restart whose
                // new startup now owns depthStarting/depthEstimator) — this startup is stale.
                // Release our estimator and leave the shared state strictly alone.
                worker.requestStop()
                return@launch
            }
            depthStarting = false
            depthStartingWorker = null
            if (!ready) {
                worker.requestStop()
                android.util.Log.w("XPlayer2", "Lazy 3D: depth model not loaded on this device")
                // No backend could load the model (NNAPI→GPU→CPU; plain CPU only rejects a
                // corrupt flatbuffer or OOM). A corrupt cached file would brick Lazy 3D on
                // every future attempt — it passes the size check, and when its size matches
                // the remote the update check never replaces it. Delete it so the next enable
                // re-downloads a fresh copy (no-op when the model came from bundled assets).
                // Running out of memory says nothing about the file, so that one is kept.
                if (!estimator.initRanOutOfMemory) DepthModelManager(applicationContext).invalidateCache()
                // Drop the toggle so the button/status reflect reality and retry stays one tap.
                stopLazy3d()
                applyVideoPipeline()
                btnSbsRef?.let { applySbsButtonVisual(it) }
                RemoteControlActivity.currentInstance?.syncControls()
                AppNotice.show(this@PlayerActivity, R.string.lazy3d_unsupported, Toast.LENGTH_LONG)
                return@launch
            }
            depthEstimator = estimator
            depthWorker = worker
            activeGlView()?.setLazy3dStereoEnabled(true)
            activeGlView()?.setStereoParams(divergence = lazy3dDivergence, convergence = estimator.dynamicConvergence)
            activeGlView()?.setOnFrameReadbackListener { pixels, w, h, ts ->
                // Called on the GL thread when a fresh source snapshot is ready.
                worker.submit(pixels, w, h, ts)
            }
            // Resuming after both eyes showed one picture must not blend in the old scene's depth.
            activeGlView()?.setOnDepthResumedListener { estimator.resetTemporal() }
            depthThermal = DepthThermalGovernor(applicationContext).also { it.start() }
            startDepthTick(session, worker, estimator)
            // Warm-up complete. Show the active label.
            btnSbsRef?.let { applySbsButtonVisual(it) }
            RemoteControlActivity.currentInstance?.syncControls()
            android.util.Log.i("XPlayer2", "Lazy 3D: depth synthesis started on ${estimator.backend} (avg inference will appear in logs)")
            // No GPU/NNAPI here → depth runs on CPU; warn that it may be heavy on this device.
            if (estimator.backend?.startsWith("CPU") == true) {
                AppNotice.show(this@PlayerActivity, R.string.lazy3d_slow_cpu, Toast.LENGTH_LONG)
            }
          } catch (e: Throwable) {
            startingWorker?.requestStop()
            if (e is kotlinx.coroutines.CancellationException) throw e   // activity going away — not a failure
            // Any failure spinning up depth (OOM on low-RAM devices, an unexpected delegate error)
            // must not crash the app — disable Lazy 3D and restore the normal picture/toggle state.
            android.util.Log.e("XPlayer2", "Lazy 3D: startup failed, disabling", e)
            if (session.isCurrent(depthSession, sourceGeneration)) {
                // Only the startup that still owns the state may reset it — a stale one (stop or
                // restart happened mid-load) must not clobber the newer startup's flags.
                depthStarting = false
                stopLazy3d()
                applyVideoPipeline()
                btnSbsRef?.let { applySbsButtonVisual(it) }
                RemoteControlActivity.currentInstance?.syncControls()
                val msg = if (e is OutOfMemoryError) R.string.lazy3d_low_memory else R.string.lazy3d_failed
                AppNotice.show(this@PlayerActivity, msg, Toast.LENGTH_LONG)
            }
          }
        }
    }

    /** Pump fresh depth results into the active GL view every ~33 ms. */
    private fun startDepthTick(session: DepthSession, worker: DepthFrameWorker, estimator: DepthEstimator) {
        pendingDepthTick?.let { poseUiHandler.removeCallbacks(it) }
        depthTickLastTs = 0L
        val depthTick = object : Runnable {
            private var ticks = 0
            override fun run() {
                if (!session.isCurrent(depthSession, sourceGeneration)) return
                // Thermal governor → readback pacing. Applied every tick (one volatile store) so
                // it also lands on whichever glView became active after a display switch. Pacing
                // is the single throttle knob: fewer readbacks → fewer inferences (the worker is
                // latest-only) → the NPU/GPU duty cycle drops; at PAUSED the readback stops and
                // the warp keeps using the last depth map (frozen 3D beats a thermal kill).
                val thermal = depthThermal?.tick() ?: DepthThermalGovernor.Level.FULL
                activeGlView()?.setDepthReadbackIntervalNanos(maxOf(
                    thermal.readbackIntervalNanos,
                    (estimator.avgInferenceMs * 1_000_000).toLong()
                ))
                maybeHintThermal(thermal)
                // Push only NEW inferences (latestDepth is a slot, not a queue — it stays set):
                // re-uploading the same map re-ran the GL bilateral refine pass at 30 Hz for
                // nothing, and kept the readback→inference loop spinning even while the video
                // was PAUSED. Gating on the timestamp lets the whole pipeline idle with playback.
                // Timestamp is read BEFORE the depth: the worker publishes depth-then-ts, so this
                // order can at worst re-push one map, never record a ts for a map it didn't push.
                val depthTs = worker.latestDepthTimestampNanos
                val depth = worker.pollLatestDepth()
                if (depth != null && depthTs != depthTickLastTs) {
                    depthTickLastTs = depthTs
                    val bytes = ByteArray(depth.size)
                    for (i in depth.indices) {
                        bytes[i] = (depth[i].coerceIn(0f, 1f) * 255f).toInt().toByte()
                    }
                    activeGlView()?.setDepthMap(bytes, estimator.inputSize, estimator.inputSize)
                    // Follow the dynamic convergence (slow-EMA'd subject depth) so the screen
                    // plane stays locked to the subject as scenes change. Two float stores — cheap.
                    activeGlView()?.setStereoParams(lazy3dDivergence, estimator.dynamicConvergence)
                }
                if (++ticks % 60 == 0) {
                    android.util.Log.i("XPlayer2", "Lazy 3D: avg depth inference ${"%.1f".format(estimator.avgInferenceMs)} ms")
                }
                if (lazy3dEnabled && depthEstimator != null) poseUiHandler.postDelayed(this, 33)
            }
        }
        pendingDepthTick = depthTick
        poseUiHandler.post(depthTick)
    }

    /**
     * One-shot "device is hot" hint on thermal escalation. Quiet for the 15 Hz step (visually
     * indistinguishable); speaks up when depth drops to 7.5 Hz or freezes, at most once per
     * 5 minutes so a sensor bouncing around a threshold can't spam.
     */
    private fun maybeHintThermal(level: DepthThermalGovernor.Level) {
        val prev = depthThermalSeen
        if (level == prev) return
        depthThermalSeen = level
        if (level < prev) return                                    // recovering — silent
        if (level < DepthThermalGovernor.Level.QUARTER) return      // 15 Hz — not worth a toast
        val now = android.os.SystemClock.uptimeMillis()
        if (now - depthThermalToastMs < 300_000L) return
        depthThermalToastMs = now
        val msg = if (level == DepthThermalGovernor.Level.PAUSED) R.string.lazy3d_thermal_paused
        else R.string.lazy3d_thermal_reduced
        AppNotice.show(this, msg, Toast.LENGTH_LONG)
    }

    private fun stopLazy3d() {
        val session = depthSession ?: return
        // Invalidate ownership before cancellation can resume a continuation.
        depthSession = null
        updateVideoOutput()
        session.cancelDownload()
        lazy3dDownloadPct = -1
        depthStarting = false
        depthStartingWorker?.requestStop()
        depthStartingWorker = null
        // --- Immediate, main-thread visual teardown so the picture restores at once. ---
        // We're on the main thread, and the tick runs on the same thread, so removeCallbacks
        // guarantees no tick is mid-flight or will fire again.
        pendingDepthTick?.let { poseUiHandler.removeCallbacks(it) }
        pendingDepthTick = null
        depthThermal?.stop(); depthThermal = null
        depthThermalSeen = DepthThermalGovernor.Level.FULL
        val worker = depthWorker; depthWorker = null
        depthEstimator = null
        // Clear lazy3d state on every possible render target (incl. the active one) so the depth
        // split doesn't linger after a display switch or toggle-off.
        for (v in listOfNotNull(glView, presentation?.renderView)) {
            v.setOnFrameReadbackListener(null)
            v.setOnDepthResumedListener(null)
            v.setLazy3dStereoEnabled(false)
        }
        android.util.Log.i("XPlayer2", "Lazy 3D disabled")
        // --- Slow hardware teardown off the main thread (thread joins + GPU release). A detached
        // thread, not lifecycleScope, so it still completes when stopLazy3d() is called from
        // onDestroy (where the scope is cancelled). ---
        worker?.requestStop()
        if (worker != null) {
            Thread({
                if (!worker.stop()) {
                    android.util.Log.w("XPlayer2", "Lazy 3D: worker still busy; it will release its delegate when the native call returns")
                }
            }, "Lazy3dTeardown").start()
        }
    }

    /**
     * Re-bind the depth-stereo flag, params and readback listener to whatever glView is now
     * active (after a presentation create/dismiss). The IMU/depth worker threads keep running;
     * only the GL-side wiring needs to move to the new view.
     */
    private fun reapplyLazy3dToActiveView() {
        val v = activeGlView() ?: return
        val worker = depthWorker
        if (depthEstimator?.isReady() == true && worker != null) {
            v.setLazy3dStereoEnabled(true)
            v.setStereoParams(divergence = lazy3dDivergence, convergence = depthEstimator?.dynamicConvergence ?: 0.5f)
            v.setOnFrameReadbackListener { pixels, w, h, ts -> worker.submit(pixels, w, h, ts) }
            v.setOnDepthResumedListener { depthEstimator?.resetTemporal() }
            // Carry the thermal pacing over (a fresh view defaults to full rate), and re-arm the
            // tick to re-push the latest depth map — with inference throttled/paused there may be
            // no new inference for a while, and the new view has no depth texture yet.
            v.setDepthReadbackIntervalNanos(
                (depthThermal?.level ?: DepthThermalGovernor.Level.FULL).readbackIntervalNanos
            )
            depthTickLastTs = 0L
        }
    }

    /** Current resize-mode label for the RemoteControlActivity to display. */
    fun getResizeModeLabel(): String = resizeModeLabel(resizeMode)

    fun getResizeMode(): Int = resizeMode

    fun resizeModeLabels(): List<String> = List(RESIZE_MODES) { resizeModeLabel(it) }

    fun setResizeMode(mode: Int) {
        resizeMode = mode.coerceIn(0, RESIZE_MODES - 1)
        applyResizeMode()
        saveProgress()
    }

    private fun resizeModeLabel(mode: Int): String = when (mode) {
        1 -> "16:9"
        2 -> "4:3"
        3 -> "21:9"
        4 -> "32:9"
        5 -> "1:1"
        6 -> "2.39:1"
        else -> getString(R.string.remote_auto)
    }

    /**
     * Get list of audio tracks for remote control
     * Returns list of pairs: (label, index) where index -1 means "Auto"
     */
    fun getAudioTracks(): List<Pair<String, Int>> {
        val result = mutableListOf<Pair<String, Int>>()
        result.add(getString(R.string.player_auto) to -1)
        
        val items = buildAudioMenuItems()
        items.forEachIndexed { index, item ->
            if (!item.isAuto) {
                result.add(item.label to index)
            }
        }
        return result
    }
    
    /**
     * Get currently selected audio track index (-1 for auto)
     */
    fun getSelectedAudioTrackIndex(): Int {
        val items = buildAudioMenuItems()
        items.forEachIndexed { index, item ->
            if (!item.isAuto && item.group != null && item.trackIndexInGroup != null) {
                try {
                    if (item.group.isTrackSelected(item.trackIndexInGroup)) {
                        return index
                    }
                } catch (_: Exception) { }
            }
        }
        return -1 // Auto
    }
    
    /**
     * Select audio track by index (-1 for auto)
     */
    fun selectAudioTrack(index: Int) {
        val items = buildAudioMenuItems()
        val item = if (index < 0) {
            items.firstOrNull { it.isAuto }
        } else {
            items.getOrNull(index)
        }
        item?.let { applyAudioSelection(it) }
    }

    /**
     * Get list of subtitle (text) tracks for remote control.
     * Returns list of pairs: (label, index) where index -1 means "Off".
     */
    fun getSubtitleTracks(): List<Pair<String, Int>> {
        val result = mutableListOf<Pair<String, Int>>()
        result.add(getString(R.string.subtitle_off) to -1)

        val items = buildTrackMenuItems(C.TRACK_TYPE_TEXT)
        items.forEachIndexed { index, item ->
            if (!item.isOff) {
                result.add(item.label to index)
            }
        }
        return result
    }

    /**
     * Get currently selected subtitle track index (-1 when subtitles are off/disabled).
     */
    fun getSelectedSubtitleTrackIndex(): Int {
        val isTextDisabled = trackSelector?.parameters?.getRendererDisabled(C.TRACK_TYPE_TEXT) == true ||
            (trackSelector?.parameters?.disabledTrackTypes?.contains(C.TRACK_TYPE_TEXT) == true)
        if (isTextDisabled) return -1
        val items = buildTrackMenuItems(C.TRACK_TYPE_TEXT)
        items.forEachIndexed { index, item ->
            if (!item.isOff && item.group != null && item.trackIndexInGroup != null) {
                try {
                    if (item.group.isTrackSelected(item.trackIndexInGroup)) {
                        return index
                    }
                } catch (_: Exception) { }
            }
        }
        return -1 // Off
    }

    /**
     * Select subtitle track by index (-1 turns subtitles off).
     */
    fun selectSubtitleTrack(index: Int) {
        val items = buildTrackMenuItems(C.TRACK_TYPE_TEXT)
        val item = if (index < 0) {
            items.firstOrNull { it.isOff }
        } else {
            items.getOrNull(index)
        }
        item?.let { applyTrackSelection(it, C.TRACK_TYPE_TEXT) }
    }

    // --- Stream quality (remote control API) ---

    /** Quality names for the current source: "Auto" where there is one, then highest first. */
    fun getQualityVariants(): List<String> = streamVariants.map { qualityName(it) }

    /** Index of the currently playing quality (0 = highest). */
    fun getSelectedQualityIndex(): Int = selectedVariantIndex

    /** Whether a quality picker should be offered (source exposes ≥2 qualities). */
    fun hasMultipleQualities(): Boolean = streamVariants.size > 1

    /**
     * Remote-control entry point: switch to the quality at [index], preserving position and the
     * stereo/resize state. Routed to the same in-process player the goggles render from.
     */
    fun selectQuality(index: Int) = switchQuality(index)

    /**
     * Ends the film for good. The task of a link holds nothing else, and does not stay behind among
     * the recent apps. With another screen above this one it does stay: that screen would go too.
     */
    private fun leave() {
        val alone = taskOf(this)?.numActivities == 1
        if (alone && begunByLink(this)) finishAndRemoveTask() else finish()
    }

    /** `adb shell dumpsys activity <package>/.player.PlayerActivity`, see scripts/check_smoothness.sh. */
    override fun dump(prefix: String, fd: java.io.FileDescriptor?, writer: java.io.PrintWriter, args: Array<out String>?) {
        super.dump(prefix, fd, writer, args)
        val view = activeGlView()
        view?.let { writer.println("$prefix${it.frameCounts()}") }
        pcDecoder?.let { pc -> (pc.pictureSteps() + listOfNotNull(view?.pictureSteps())).forEach { writer.println("${prefix}pc $it") } }
    }

    fun finishAndClose() {
        // Now, not with onDestroy some time later: the sound went on over the next screen.
        if (!isPcLinkMode) stopLocalPlayback()
        dismissPresentation()
        leave()
    }

    // ------------------------------------------------------------------------------------------
    // PC Link — desktop streaming from a PC (milestone M1)
    // ------------------------------------------------------------------------------------------
    //
    // An additive branch that shares only the *output* half of this activity: the decoded picture
    // goes to whichever OuToSbsGlView is live — the Presentation's when the glasses are connected,
    // the activity's own otherwise — exactly like a file. Everything upstream of the surface is
    // different: no ExoPlayer, no MediaItem, no track selection, no recents, no resume position.
    // The video arrives as Annex-B access units over TCP (PcLinkClient) and is decoded straight to
    // that surface with no pacing (PcStreamDecoder); the PC does the pacing.

    /** One-time setup for a PC Link session, then [connectPcLink]. */
    private fun startPcLink(intent: Intent, host: String) {
        exitPcLink()
        // The other half of the exclusivity, and the one that was already intended: the glasses can
        // only show one thing, so a film — in this activity or in an older one still holding the
        // panel — comes off before the desktop goes on. `onNewIntent` has already released the
        // player when the intent landed here, but a fresh instance reaches this by another road.
        GlassesStage.claim(this)
        stopLocalPlayback()
        pcLinkHost = host
        // The film's world-fixed screen and its IMU wish must not carry over into the desktop:
        // without SPACES_MODE PC Link reuses the film's presentation.
        updatePcLinkImu()
        // A new session even when it is the same PC at the same address: whatever a reader has
        // collected describes the one that just ended, and splicing the two would draw a minute
        // that never happened.
        pcSessionId = PcLinkSession.newSessionId()
        pcLinkLink = PcLinkSession.Link.CONNECTING
        pcLinkControlPort = intent.getIntExtra(PcConnectActivity.EXTRA_PCLINK_CONTROL_PORT, DEFAULT_CONTROL_PORT)
        pcLinkVideoPort = intent.getIntExtra(PcConnectActivity.EXTRA_PCLINK_VIDEO_PORT, DEFAULT_VIDEO_PORT)
        pcLinkServerName = intent.getStringExtra(PcConnectActivity.EXTRA_PCLINK_NAME)
            ?.takeIf { it.isNotBlank() } ?: host
        pcLinkWasPaired = false
        pcLinkServerId = intent.getStringExtra(PcConnectActivity.EXTRA_PCLINK_SERVER_ID)
            ?.takeIf { it.isNotBlank() }
        // Fresh session, fresh panel history: whether a panel ever came up is a fact about *this*
        // cast, and it decides both whether losing it is an ending and whether that ending needs
        // explaining. A presentation already on screen is a panel already seen.
        pcLinkSawPanel = presentation != null
        pcLinkOnOwnScreen = false
        pcLinkPrimaryScreen = intent.getBooleanExtra(PcConnectActivity.EXTRA_PCLINK_PRIMARY_SCREEN, false)
        // Not a media item: nothing to resume, nothing to put in Recents (saveProgress() bails on a
        // null sourceUri, which is exactly what we want).
        sourceUri = null
        recentKeyUri = null
        currentResolvedTitle = pcLinkServerName
        // Stand the whole ExoPlayer UI down. PlayerView with no player closes its shutter — an
        // opaque black view drawn ON TOP of glView — so leaving it visible would hide the stream.
        playerView.player = null
        playerView.visibility = View.GONE
        // Only claim the local view when the glasses aren't already showing the picture.
        if (presentation == null) glView?.visibility = View.VISIBLE
        // A remote left over from a previous file session drives an ExoPlayer that no longer
        // exists, and there is no PC Link transport for it to control.
        RemoteControlActivity.currentInstance?.finish()
        // A presentation carried over from a file session hosts the flat OuToSbsGlView; PC Link
        // on the glasses wants the world-fixed VirtualDesktopGlView. The mode is baked into the
        // presentation, so recreate it (only when we're in a state to show one — otherwise
        // onStart/onResume's tryShowExternalPresentation does it).
        if (presentation != null && presentation?.isWorldFixedDesktop != true &&
            lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        ) {
            tryShowExternalPresentation()
        }
        applyPcLinkRenderConfig()
        // Our own surface listener replaces the one initializePlayer() installs; in PC Link mode
        // that never runs, and on a mode switch the other side re-installs its own.
        glView?.setOnSurfaceReadyListener { surface ->
            glSurface = surface
            if (isPcLinkMode) updatePcLinkSurface()
        }
        ensurePcLinkOverlay()
        setPcLinkStatus(getString(R.string.pclink_connecting), dim = false)
        connectPcLink()
        // The door proved a pair of glasses is plugged in, not that its screen is up. Give the panel
        // its grace and then let the rule that governs *losing* it decide — that rule was only ever
        // wired to a transition, so a cast that never had a panel was never asked about at all, and
        // ran on with the desktop flattened into this window, the PC's speakers held, and no remote
        // (showRemoteControlFront makes none without a presentation).
        uiHandler.removeCallbacks(pcLinkPanelGrace)
        pcLinkEntryGraceArmed = true
        uiHandler.postDelayed(pcLinkPanelGrace, ExternalPanelPolicy.ENTRY_GRACE_MS)
    }

    /** The client ran out of time to retry. Not set when the PC refused us: that needs the user. */
    private var pcLinkGaveUp = false

    /** What the PC Link screens say in place of "Disconnected": this one may be behind them. */
    private var pcLinkRefusal: Int? = null

    /** Opens the link again after the client gave up on it. */
    internal fun reconnectPcLink() {
        if (isPcLinkMode && pcLinkGaveUp) connectPcLink()
    }

    /** Opens (or re-opens, after a background trip) the link. */
    private fun connectPcLink() {
        val host = pcLinkHost ?: return
        if (pcLinkClient != null) return
        pcLinkGaveUp = false
        pcLinkRefusal = null
        pcLatencyFloorUs = Long.MAX_VALUE
        pcLatencyUs = 0L
        val decoder = PcStreamDecoder(pcDecoderListener)
        pcDecoder = decoder
        pcLinkConfig?.let { decoder.configure(it.mime, it.width, it.height) }
        updatePcLinkSurface()
        val client = PcLinkClient(
            context = applicationContext,
            host = host,
            controlPort = pcLinkControlPort,
            videoPort = pcLinkVideoPort,
            listener = pcLinkListener,
            authProvider = { pcLinkAuth() }
        )
        pcLinkClient = client
        // A reconnect (this is a fresh client — backgrounding tore the last one down) starts out
        // asking for audio, because `hello` carrying caps is itself the request. Re-assert a mute
        // the user made before, or the PC would resume spending 1.5 Mbit/s on sound we discard.
        if (pcAudioMuted) client.setAudioEnabled(false)
        // before `hello`, which is what carries it. Not while the display is away: see
        // applyPcLinkRenderConfig.
        if (panelLostAtMs == 0L) reportPcLinkEye()
        client.connect(lifecycleScope)
        // Say what the glasses are showing straight away (protocol.md §2.16). The PC decides what
        // to do with it — with its own setting on "follow the glasses", being told "3d" is what
        // turns its desktop into stereo — and until it is told anything it keeps its default and
        // sends mono. There was no report at all until a *change* was noticed, so the commonest
        // case of the lot, glasses already in 3D before the cast started, got mono forever.
        if (panelLostAtMs == 0L) client.reportGlasses(glassesAreStereo())
        // …and again whenever the glasses say their mode changed. Recomputed from the panel rather
        // than taken from the event, because the event's mode is `lastReportedMode` — the last
        // thing *we* commanded — which is right for XREAL and simply never moves for a brand the
        // controller cannot read back. The measurement is brand-agnostic.
        acquiredGlasses?.setPlaybackListener { _, _ ->
            runOnUiThread {
                // The hop off the glasses' thread outlives the session it was posted in: the
                // listener is dropped on disconnect, but a callback already in flight is not, and
                // pushing a PC Link render config onto a film's view would re-cut its picture.
                if (!isPcLinkMode) return@runOnUiThread
                // The renderer is handed the same fact in the same call, which is how a pair of
                // glasses in 2D stopped showing two half-width copies of the desktop.
                applyPcLinkRenderConfig()
                // A mode switch tears the panel down and brings it back at a different size, so
                // the shape read a moment ago is quite possibly the old one; take it again once
                // the hot-plug burst settles.
                scheduleExternalReconcile()
            }
        }
        if (pcDebugView?.visibility == View.VISIBLE) startPcLinkDebugTicker()
    }

    /**
     * The stored pairing this connection should authenticate with, or null to speak the
     * unauthenticated M1 flow (a PC we've never paired with, or one the user has since forgotten).
     *
     * Called by [PcLinkClient] on its IO thread once per connection attempt — which is what it
     * needs to be: the token [PcConnectActivity] saw during its own handshake died with that
     * control session (protocol.md §2.13), so the player authenticates its own connection, and
     * every reconnect authenticates again with a fresh challenge.
     */
    private fun pcLinkAuth(): PcLinkAuth? {
        val serverId = pcLinkServerId ?: return null
        var store = pcLinkStore ?: PcLinkPairingStore(applicationContext).also { pcLinkStore = it }
        // Exactly this PC: PcConnectActivity has already resolved which pairing belongs to the
        // address, so there is nothing here for the FSM's other candidates to rescue.
        var pairing = store.get(serverId)
        // AndroidKeyStore can fail for a moment. This runs on the client's IO thread, so ask again
        // before telling the user to pair anew. With a new store: this one may have been created
        // during the failure, and then it has no key to open anything with.
        var retries = 0
        while (pairing == null && retries++ < 3 && store.isPaired(serverId)) {
            Thread.sleep(150)
            store = PcLinkPairingStore(applicationContext).also { pcLinkStore = it }
            pairing = store.get(serverId)
        }
        if (pairing != null) {
            pcLinkWasPaired = true
        } else if (!pcLinkWasPaired && !store.isPaired(serverId)) {
            return null   // never paired: the id is only what discovery advertised
        } else if (store.isLockedOut(serverId)) {
            // The pairing is good, the Keystore is not: that is for the client's own retry, not for
            // the user to pair again.
            pcLinkStore = null
            throw IllegalStateException("Keystore unavailable")
        }
        // A pairing that existed and cannot be used now (forgotten mid-session, or its key no longer
        // opens) must not turn into a session with no authentication at all, which anyone at that
        // address could answer. No candidates makes the client report `unknown_client`, and the
        // user is offered to pair again.
        val authStore = store
        return PcLinkAuth(
            // With no candidates the client stops before it uses the identity. The stored one is not
            // touched then: while the Keystore fails, reading it would replace it with a new one.
            identity = if (pairing != null) {
                try {
                    store.identity()
                } catch (e: IllegalStateException) {
                    pcLinkStore = null   // built while the Keystore was failing; the next attempt makes a new one
                    throw e
                }
            } else PcLinkPairingCrypto.generateIdentity(),
            candidates = listOfNotNull(pairing),
            // §2.18.7's record, and the reason the player writes to the store at all: a pairing made
            // against a version-1 PC selected 1 at its ceremony, so a reconnect that negotiates 2 is
            // the only moment its pin can ever be raised. Without this the phone would offer the
            // downgrade window back on every connection.
            persist = { authStore.noteEncryption(it.serverId, it.encryption) }
        )
    }

    /**
     * Drops the sockets and the codec but stays in PC Link mode — what backgrounding does, so a
     * phone in a pocket isn't decoding a desktop nobody is looking at.
     */
    private fun disconnectPcLink(sayGoodbye: Boolean = false) {
        stopPcLinkDebugTicker()
        acquiredGlasses?.setPlaybackListener(null)
        val client = pcLinkClient
        pcLinkClient = null
        if (sayGoodbye && client != null) {
            // `set_audio: false` is what hands the computer its own speakers back: xpl-server keeps
            // them silenced for as long as sound is reaching the glasses and releases the hold the
            // moment it stops flowing. Dropping the socket releases them too — the hold restores on
            // any way the session ends — but only once the PC notices, and until then the user's
            // desktop is mute for no reason it can see. So the message goes out first and the
            // socket outlives it by a beat.
            client.setAudioEnabled(false)
            client.detachListener()
            closePcFarewell()
            pcFarewellClient = client
            uiHandler.postDelayed(pcFarewell, PCLINK_FAREWELL_MS)
        } else {
            closePcFarewell()
            client?.close()
        }
        pcDecoder?.release()
        pcDecoder = null
        // The audio path is session-scoped like the decoder: the next `config` rebuilds it, and a
        // phone in a pocket must not hold a live AudioTrack (or the glasses' audio route) open.
        pcAudio?.release()
        pcAudio = null
        updatePcLinkAudioButton()
    }

    /**
     * A client kept alive past the end of its session so its farewell can leave — see
     * [disconnectPcLink]. Never more than one, and never past the next thing that happens: a
     * client left retrying against a PC nobody is watching is a socket and a reconnect ladder
     * leaking out of a dead session.
     */
    private var pcFarewellClient: PcLinkClient? = null
    private val pcFarewell = Runnable {
        pcFarewellClient?.close()
        pcFarewellClient = null
    }

    private fun closePcFarewell() {
        uiHandler.removeCallbacks(pcFarewell)
        pcFarewellClient?.close()
        pcFarewellClient = null
    }

    /** Leaves PC Link mode entirely and gives the normal player UI its window back. */
    private fun exitPcLink() {
        if (!isPcLinkMode) return
        // The entry grace belongs to a session that is over. (A stray fire is already harmless —
        // reconcileExternalDisplay returns early once this is no longer PC Link mode — but a
        // pending "no panel, end it" against the next session is not something to leave lying.)
        uiHandler.removeCallbacks(pcLinkPanelGrace)
        pcLinkEntryGraceArmed = false
        pcLinkSawPanel = false
        pcLinkPrimaryScreen = false
        // Leaving the mode is the user going somewhere else, so the PC is told rather than left to
        // work it out. Backgrounding (`disconnectPcLink()` on its own) is not: the session is
        // coming back, and re-muting it on the way out would only have to be undone.
        disconnectPcLink(sayGoodbye = true)
        // A world-fixed presentation is PC Link-only: drop it so whatever comes next (a file, or
        // nothing) gets the normal OuToSbsGlView presentation recreated by the usual lifecycle
        // paths. This also turns the IMU off via updatePcLinkImu() inside dismissPresentation().
        if (presentation?.isWorldFixedDesktop == true) dismissPresentation()
        pcLinkHost = null
        pcLinkNoteTick.run()
        // The other way round: the film's world-fixed screen applies again on the presentation
        // that PC Link was using.
        updatePcLinkImu()
        pcLinkServerName = ""
        pcLinkServerId = null
        pcLinkWasPaired = false
        pcLinkStore = null
        pcLinkRepairPending = false
        pcLinkConfig = null
        pcLinkSourceIsSbs = false
        pcVideoWidth = 0
        pcVideoHeight = 0
        pcAudioMuted = false
        // Deliberately not cleared by `disconnectPcLink()` alongside the track: a parked session
        // has not stopped having sound, and the reconnect re-asserts the user's choice. Leaving the
        // mode is where the PC's answer stops meaning anything.
        pcAudioOffered = false
        pcLastRenderedPtsUs = 0L
        stopPcLinkDebugTicker()
        uiHandler.removeCallbacks(restPcChips)
        (pcOverlay?.parent as? ViewGroup)?.removeView(pcOverlay)
        pcOverlay = null
        pcStatusView = null
        pcAudioButton = null
        pcDebugView = null
        playerView.visibility = View.VISIBLE
        // The cast and its remote have one lifetime between them: whichever side ends first takes
        // the other with it, so the user is never left holding a remote for a session that stopped
        // (nor — the older fault — dropped onto this activity's own empty window). Re-entrant from
        // the remote's own exit, and a no-op there: it has already started leaving.
        PcLinkRemoteActivity.currentInstance?.onSessionEnded()
    }

    /**
     * The surface handoff, and the single place that decides which one is live:
     *
     * * glasses connected → the [ExternalPlayerPresentation]'s GL view owns the picture, so the
     *   decoder renders into [presentationSurface];
     * * no glasses (or the panel just went away) → the activity's own glView, [glSurface].
     *
     * Both surfaces arrive asynchronously (GLSurfaceView creates them on its own thread) and can
     * disappear at any moment when the goggles are taken off; passing null detaches the codec
     * until one comes back. The decoder rebuilds itself and asks for a fresh IDR on every change,
     * so a swap costs one sync frame and nothing else.
     */
    private fun updatePcLinkSurface() {
        val surface = if (presentation != null) presentationSurface else glSurface
        pcDecoder?.setSurface(surface)
    }

    /**
     * Whether the glasses' panel is currently the ultrawide side-by-side one — measured, in the
     * order [StereoPanel] lays out, from whichever screen the picture is actually reaching the
     * eyes through.
     *
     * Being wrong is expensive both ways: stereo for a flat panel puts two half-width desktops on
     * it, flat for a stereo panel stretches one desktop across both eyes, which cannot be fused.
     */
    private fun glassesAreStereo(): Boolean = StereoPanel.isStereo(
        // The panel we are drawing on is the authority, and it is measured, not remembered — see
        // [StereoPanel] and `c4e62cd` for what asking the glasses over USB instead cost us.
        externalPanel = measureDisplay(presentation?.display),
        // …and where there is no external panel, this device's own screen may itself be the
        // glasses (a TV box, a pocket PC in desktop mode). A phone's own screen answers "flat"
        // here, which is exactly right: with the desktop flattened into this window there is no
        // second eye to send.
        ownScreen = measureDisplay(ownDisplay()),
        remembered3d = acquiredGlasses?.let { GlassesProtocol.is3DMode(it.lastMode()) } ?: false,
    )

    /**
     * Tells the PC how many pixels one eye is shown. The phone's own screen does not count, only
     * one that is the glasses; the panel does before anything is drawn on it.
     */
    private fun reportPcLinkEye() {
        val client = pcLinkClient ?: return
        // A cast kept without a panel is on the glasses only where there is no screen to touch: on a
        // phone it is on the phone, until the glasses' panel comes up.
        val glassesAreOwnScreen = pcLinkPrimaryScreen || (pcLinkOnOwnScreen &&
            (com.teleteh.xplayer2.ui.util.TvFocus.isTelevision(this) || GlassesPresence.ownScreen(this) != GlassesPresence.OwnScreen.UPRIGHT))
        val panel = presentation?.display ?: DisplayUtils.findUltraWideExternalDisplay(this)
        val eye = StereoPanel.eye(
            externalPanel = measureDisplay(panel),
            ownScreen = if (glassesAreOwnScreen) measureDisplay(ownDisplay()) else null,
        ) ?: return
        client.reportEye(eye.widthPx, eye.heightPx)
    }

    /** [display]'s real pixel size, or null when there is no such display or it will not answer. */
    private fun measureDisplay(display: Display?): StereoPanel.Size? = display?.let {
        try {
            val metrics = android.util.DisplayMetrics().also { m -> it.getRealMetrics(m) }
            StereoPanel.Size(metrics.widthPixels, metrics.heightPixels)
        } catch (_: Throwable) {
            null
        }
    }

    /** The display this activity's own window is on — the phone's screen, or the glasses. */
    private fun ownDisplay(): Display? = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) display
        else @Suppress("DEPRECATION") windowManager.defaultDisplay
    } catch (_: Throwable) {
        null
    }

    /**
     * Pushes the server's `config` into whichever renderer is live:
     *
     * * glasses presentation → the world-fixed [VirtualDesktopGlView]: canvas geometry
     *   (angular width / distance), stereo packing and frame size — head tracking does the rest;
     * * phone-local fallback → the flat [OuToSbsGlView] (a phone isn't head-tracked): a plain
     *   full-screen picture, no OU→SBS conversion, no auto-detection (which
     *   would read a 32:9 canvas as side-by-side content). The one thing honoured is the server
     *   saying its stream *is* already SBS.
     *
     * …and, in the same breath, tells the PC what the glasses are showing (protocol.md §2.16).
     * That belongs here because it is the same measurement the renderer is being handed, and this
     * runs at every moment it can change: entering the mode, a `config` landing, a presentation
     * created or dismissed, the panel reconciled after a hot-plug.
     */
    private fun applyPcLinkRenderConfig() {
        val stereoPanel = glassesAreStereo()
        // The PC is told the same fact, from the same measurement, at the same moment — this is
        // the single place either side learns what the glasses are showing, so they cannot drift
        // apart again. Cheap to repeat: the client sends `glasses` only when the answer changed
        // (and once more after a reconnect, which starts with the server knowing nothing).
        // While the glasses change their mode there is no panel to measure, and the PC would
        // turn its desktop to 2D, or to the phone's size, for those two seconds.
        if (panelLostAtMs == 0L) {
            pcLinkClient?.reportGlasses(stereoPanel)
            reportPcLinkEye()
        }
        presentation?.desktopView?.let { desktop ->
            pcLinkConfig?.let { c -> desktop.setCanvas(c.canvasAngularWidthDeg, c.canvasDistanceM) }
            desktop.setSourceIsSbs(pcLinkSourceIsSbs)
            // What the panel is, which is a different question from how the stream is packed:
            // glasses sitting in 2D are an ordinary flat display and must be drawn once.
            desktop.setPanelIsStereo(stereoPanel)
            if (pcVideoWidth > 0 && pcVideoHeight > 0) {
                desktop.setVideoSize(pcVideoWidth, pcVideoHeight)
            }
            return
        }
        val v = activeGlView() ?: return
        // SBS *output* only when the screen is the glasses' 3D panel. In 2D they are an ordinary
        // 1920x1080 external display — below `findUltraWideExternalDisplay`'s threshold, so no
        // presentation is made and this window is simply mirrored into them. Splitting it in two
        // there is what put a pair of half-width desktops on a flat panel.
        v.setSbsEnabled(pcLinkSourceIsSbs && stereoPanel)
        v.setSourceIsSbs(pcLinkSourceIsSbs)
        // A flat desktop in glasses that stand in 3D: once for each eye. The PC sends one for a
        // second or two after every connection, until its depth is ready, and all the time with 3D
        // off there. Drawn once, it lay across both eyes and each of them saw a half.
        v.setDuplicateMonoToSbs(stereoPanel && !pcLinkSourceIsSbs)
        // Never for a cast, whatever the film preference says — see StereoEyeSwap.rendererFlag.
        v.setSwapEyes(rendererSwapFlag())
        v.setColorSource(HdrToneMap.Source.SDR)
        // The desktop's shape is known exactly and is used as it is: see RESIZE_MODE_SOURCE_ASPECT.
        // A side-by-side pair gets the same treatment per eye, once the desktop's shape has been
        // read back off the frame: the server packs the pair at the desktop's own width as
        // readily as at twice it and announces both as "sbs" — see PcLinkFrameLayout.
        v.updateResizeMode(RESIZE_MODE_SOURCE_ASPECT)
        if (pcVideoWidth > 0 && pcVideoHeight > 0) {
            v.updateVideoAspectRatio(pcVideoWidth, pcVideoHeight)
        }
    }

    /**
     * Builds, rebuilds or tears down the audio path to match what `config.audio` announced —
     * §2.2's "single wire truth". Main thread (that is where `onConfig` lands).
     *
     * The three transitions that matter:
     *
     * * **absent → present**: the PC has audio for us. Build a player for that exact format.
     * * **present → absent**: either side muted, or the PC's capture died. Drop the player; video
     *   is untouched, because the two never shared anything but the socket.
     * * **format change**: rebuild, since AudioTrack's rate and channel mask are fixed at build.
     *
     * A device that refuses to open the track tells the PC to stop sending (§12) rather than
     * pretending: the bandwidth is wasted otherwise, and the user gets an honest muted state.
     */
    private fun applyPcLinkAudioConfig(format: PcAudioFormat?) {
        // First, and before any of the early returns below: every `config` is the PC restating what
        // it has, including the one with no audio that acknowledges our own mute.
        pcAudioOffered = PcLinkAudioRouting.offeredAfterConfig(
            configHasAudio = format != null,
            wasOffered = pcAudioOffered,
            mutedHere = pcAudioMuted
        )
        val current = pcAudio
        if (format == null) {
            if (current != null) {
                current.release()
                pcAudio = null
            }
            updatePcLinkAudioButton()
            return
        }
        if (current != null && current.format == format) {
            updatePcLinkAudioButton()
            return
        }
        current?.release()
        val player = PcAudioPlayer(format) { message ->
            runOnUiThread {
                if (!isPcLinkMode) return@runOnUiThread
                android.util.Log.w("XPlayer2", "PC Link audio: $message")
                pcAudio?.release()
                pcAudio = null
                failPcLinkAudio()
            }
        }
        pcAudio = player
        player.setMuted(pcAudioMuted || panelLostAtMs != 0L)
        if (!player.start()) {
            player.release()
            pcAudio = null
            failPcLinkAudio()
        }
        updatePcLinkAudioButton()
    }

    /**
     * This phone couldn't play what the PC offered (§12: no output device, an engine error).
     *
     * Tell the PC to stop spending the bandwidth, and show the same muted state a deliberate mute
     * shows — which is honest (there is no sound) and, unlike a vanished button, leaves the user a
     * way back: unmuting asks for audio again, and the PC answers with a fresh `config`.
     */
    private fun failPcLinkAudio() {
        pcAudioMuted = true
        pcLinkClient?.setAudioEnabled(false)
        updatePcLinkAudioButton()
    }

    /**
     * Also silent while the display is away: the glasses' audio may go with it, and the computer's
     * sound must not come out of the phone meanwhile. Only here; the PC is not told.
     */
    private fun applyPcAudioMute() {
        pcAudio?.setMuted(pcAudioMuted || panelLostAtMs != 0L)
    }

    /** The overlay's speaker button: mute locally now, ask the PC to stop sending right after. */
    private fun togglePcLinkMute() {
        if (!isPcLinkMode) return
        pcAudioMuted = !pcAudioMuted
        applyPcAudioMute()
        // Local gate first (instant), wire second (saves the 1.5 Mbit/s). The PC acknowledges by
        // re-sending `config` with or without `audio`, which flows back through onConfig.
        pcLinkClient?.setAudioEnabled(!pcAudioMuted)
        updatePcLinkAudioButton()
    }

    /**
     * Whether this session has sound to route at all — what the overlay's speaker button and the
     * remote's switch are both drawn from, asked in one place so the two cannot drift apart.
     */
    private fun pcHasSoundToRoute(): Boolean = PcLinkAudioRouting.hasSoundToRoute(
        offered = pcAudioOffered,
        playing = pcAudio != null,
        mutedHere = pcAudioMuted
    )

    /**
     * Shows the speaker button only while there is audio to mute — a PC that sends none (an older
     * server, or one whose capture failed) gets no dead control, and the debug overlay is where
     * "why is there no sound" is answered.
     *
     * Muted stays visible: it is the one state the user has to be able to undo. So does the moment
     * after unmuting, when the PC has stopped sending and its answer is still on the wire — see
     * [PcLinkAudioRouting].
     */
    private fun updatePcLinkAudioButton() {
        val button = pcAudioButton ?: return
        val visible = isPcLinkMode && pcHasSoundToRoute()
        button.visibility = if (visible) View.VISIBLE else View.GONE
        if (!visible) return
        button.text = getString(
            if (pcAudioMuted) R.string.pclink_audio_muted else R.string.pclink_audio_on
        )
        dimPcChip(button, !pcAudioMuted)
    }

    /**
     * The remote's way to the two buttons over the PC's picture: the first press only shows where it
     * stands, and after a few quiet seconds the buttons go back to their faint selves.
     * True when the press was spent on that.
     */
    private fun wakePcChips(keyCode: Int): Boolean {
        val arrow = keyCode in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_CENTER
        if (!arrow && keyCode != KeyEvent.KEYCODE_ENTER) return false
        val chips = listOfNotNull(pcAudioButton, pcStatusView).filter { it.visibility == View.VISIBLE }
        if (chips.isEmpty()) return false
        uiHandler.removeCallbacks(restPcChips)
        uiHandler.postDelayed(restPcChips, PC_CHIPS_AWAKE_MS)
        if (chips.any { it.isFocused }) return false
        chips.forEach { it.isFocusable = true }
        chips.first().requestFocus()
        return true
    }

    private val restPcChips = Runnable {
        listOfNotNull(pcAudioButton, pcStatusView).forEach { it.isFocusable = false }
    }

    /** Faint over the picture while all is well, but never while the remote stands on it. */
    private fun dimPcChip(chip: View, dim: Boolean) {
        chip.tag = dim
        chip.alpha = if (dim && !chip.isFocused) 0.35f else 1f
    }

    /**
     * Re-anchors the virtual desktop dead ahead of wherever the user is looking right now —
     * gyro-only yaw drifts over a long session, and this is the one-gesture fix. Reached from
     * the phone remote's touchpad long-press and a long-press on the PC Link status overlay.
     */
    override fun recenterPcLink() {
        if (!isPcLinkMode) return
        presentation?.desktopView?.recenter()
    }

    /** Whether this player is running a PC Link session (for the phone remote's gesture routing). */
    fun isPcLinkActive(): Boolean = isPcLinkMode

    // ------------------------------------------------------------------------------------------
    // PcLinkSession.Host — what the PC-Mirror tab reads and drives
    // ------------------------------------------------------------------------------------------

    /**
     * One reading of this session, or null when this instance isn't running one.
     *
     * Counters, not rates — the caller has its own clock (see [PcLinkSession.Stats]). Everything
     * here is a plain field read on the main thread, so it costs nothing to ask once a second and
     * there is nothing to keep updated while nobody is asking.
     */
    override fun pcLinkStats(): PcLinkSession.Stats? {
        if (!isPcLinkMode) return null
        val client = pcLinkClient
        val audio = pcAudio
        val buffer = audio?.buffer
        val videoPts = pcLastRenderedPtsUs
        val audioPts = buffer?.lastPlayedPtsUs ?: 0L
        return PcLinkSession.Stats(
            sessionId = pcSessionId,
            serverName = pcLinkServerName,
            // A session with no client is parked, not streaming: with no glasses attached, this
            // activity drops the sockets when it stops (see onStop) and rebuilds them when it comes
            // back. Reporting the last state it saw would leave the tab saying "streaming" over a
            // frozen zero. With the glasses on — the case this tab is for — nothing is dropped and
            // this is the client's own state.
            link = if (client == null) PcLinkSession.Link.FAILED else pcLinkLink,
            // Both restart at zero when a dropped link is rebuilt (a new decoder, a new client),
            // which is why the contract tells readers to floor a negative difference at zero.
            framesRendered = pcDecoder?.framesRendered ?: 0L,
            videoBytes = client?.videoBytes?.get() ?: 0L,
            droppedFrames = pcDecoder?.droppedFrames ?: 0L,
            // Null all the way through rather than a zero: a parked or refused session has no client
            // to ask, and until the first pong lands the client has no answer either.
            rttMs = client?.lastRttUs?.div(1000f),
            codec = pcLinkConfig?.mime?.removePrefix("video/"),
            width = pcLinkConfig?.width ?: 0,
            height = pcLinkConfig?.height ?: 0,
            stereo = pcLinkConfig?.stereo,
            audioRateHz = audio?.format?.rate ?: 0,
            audioChannels = audio?.format?.channels ?: 0,
            audioBufferedMs = buffer?.bufferedMs ?: 0,
            // Ours (the stream ran dry) and the platform's (the track ran dry) are one fact to a
            // reader who is not debugging the feeder.
            audioDropouts = (buffer?.underruns ?: 0L) + (audio?.platformUnderruns?.toLong() ?: 0L),
            audioSkewMs = if (videoPts > 0L && audioPts > 0L) (videoPts - audioPts) / 1000L else null,
            audioToGlasses = !pcAudioMuted,
            audioAvailable = pcHasSoundToRoute(),
            // The client's own answer, not a remembered one: `config.input` is a standing statement
            // the PC repeats and can retract mid-session (§2.19.1), so this has to be read fresh
            // like every other field here.
            input = client?.inputAvailability,
            // Same rule as `input`: `depth` is a standing statement the PC re-sends whenever anything
            // in it changes (§2.20.2), so it is read fresh rather than remembered.
            depth = client?.depthState,
            pcStats = client?.pcStats,
            mediaEncrypted = client?.mediaEncrypted,
            mediaDowngraded = client?.mediaDowngraded == true,
            refusal = pcLinkRefusal
        )
    }

    /**
     * The 3D-slider path of this session (§2.20.3), or null when there is no session.
     *
     * The same bare pass-through as [pcLinkInput]: whether there is anything to adjust is the PC's
     * answer (`depth.active`), carried in [pcLinkStats], and nothing here may add a gate of its own.
     */
    override fun pcLinkDepth(): com.teleteh.xplayer2.data.network.PcLinkDepthSender? {
        if (!isPcLinkMode) return null
        return pcLinkClient?.depth
    }

    /**
     * The input path of this session (§2.19), or null when the PC has not granted input.
     *
     * A bare pass-through — the negotiation, the encryption gate and the "not before the video
     * connection" rule all live in [PcLinkClient], which is the only place that knows the answers.
     * Nothing here may add a condition of its own: a second gate is a second thing to get wrong.
     */
    override fun pcLinkInput(): PcLinkInputSender? {
        if (!isPcLinkMode) return null
        return pcLinkClient?.input
    }

    /**
     * The routing switch on the tab. Routed through the same [togglePcLinkMute] the overlay button
     * uses rather than repeating it: the local gate, the `set_audio` on the wire that hands the
     * PC's own speakers back, and the button's own label all move together there.
     */
    override fun setPcLinkAudioToGlasses(enabled: Boolean) {
        if (!isPcLinkMode) return
        if (enabled == !pcAudioMuted) return
        togglePcLinkMute()
    }

    /** The tab's disconnect. Same ending as an eviction: the session stops and the window goes. */
    override fun endPcLink() {
        if (!isPcLinkMode) return
        exitPcLink()
        finish()
    }

    // Last IMU state we asked GlassesController for, so lifecycle churn doesn't spam USB
    // start/stop commands (setImuStreaming is idempotent but each start is blocking USB I/O).
    private var pcImuStreaming = false

    /**
     * The on-demand IMU discipline (CLAUDE.md): stream head telemetry ONLY while the world-fixed
     * desktop is actually on the glasses — same rule as MainActivity's head-gesture menu. Called
     * from every place the answer can change: presentation created/dismissed, PC Link entered/
     * exited. No-op without a glasses controller (player launched with no MainActivity), in which
     * case the desktop renders head-fixed until one exists.
     */
    private fun updatePcLinkImu() {
        // A film on the glasses with the world-fixed screen switched on needs the same stream.
        // PC Link keeps its own renderer and its own rule, so the two never apply at once.
        val film = if (isPcLinkMode) null else presentation?.renderView
        val headLock = film != null && isHeadLockEnabled()
        // The fourth value is the IMU session: a restarted stream counts from zero again, and the
        // renderer re-centres when it sees a new session. The fifth is how rough the ride is
        // (0..1), which makes a following screen lazier in a vehicle being thrown about.
        if (headLock) film?.setOrientationProvider {
            acquiredGlasses?.let { g ->
                g.headOrientationDegrees()?.let {
                    floatArrayOf(it[0], it[1], it[2], g.imuSession.toFloat(), g.rideRoughness())
                }
            }
        }
        presentation?.renderView?.setSmoothFollow(headLockMode() == HEAD_LOCK_FOLLOW)
        presentation?.renderView?.setScreenScale(headLockScale())
        presentation?.renderView?.setRollWithHead(isTiltLockEnabled())
        presentation?.renderView?.setCurved(isCurvedScreenEnabled())
        presentation?.renderView?.setWorldFixed(headLock)
        val want = (isPcLinkMode && presentation?.isWorldFixedDesktop == true) || headLock
        uiHandler.removeCallbacks(imuKeepAlive)
        if (want) uiHandler.postDelayed(imuKeepAlive, IMU_KEEPALIVE_MS)
        if (want == pcImuStreaming) return
        pcImuStreaming = want
        acquiredGlasses?.setImuStreaming(want, IMU_OWNER)
    }

    /**
     * Repeats "still wanted" every [IMU_KEEPALIVE_MS] while the world-fixed desktop needs the IMU.
     * One request is not enough: a start takes USB traffic and is dropped when anything stops the
     * stream meanwhile, and the glasses re-enumerate on a display-mode change. A repeat is free
     * while the stream runs (issue #17).
     */
    private val imuKeepAlive = object : Runnable {
        override fun run() {
            if (isFinishing || isDestroyed || !pcImuStreaming) return
            if (acquiredGlasses == null) {
                acquireGlasses()
            }
            acquiredGlasses?.setImuStreaming(true, IMU_OWNER)
            uiHandler.postDelayed(this, IMU_KEEPALIVE_MS)
        }
    }

    // --- World-fixed screen (3-DoF) for films -----------------------------------------------------

    /**
     * The user's wish, remembered across films: [HEAD_LOCK_OFF] (the screen rides with the head),
     * [HEAD_LOCK_PINNED] (it stays where it was put) or [HEAD_LOCK_FOLLOW] (pinned, but it comes
     * back in front once the head has turned well away). Off by default: head tracking starts
     * only when the user turns it on from the remote.
     */
    fun headLockMode(): Int =
        getSharedPreferences(HEAD_LOCK_PREFS, MODE_PRIVATE).getInt(HEAD_LOCK_MODE_KEY, HEAD_LOCK_OFF)

    fun isHeadLockEnabled(): Boolean = headLockMode() != HEAD_LOCK_OFF

    /** Whether the screen is pinned right now — the wish is on and the glasses are reporting. */
    fun isHeadLockTracking(): Boolean = presentation?.renderView?.isHeadTracking() == true

    /** Remote-control entry point: off → follow → pinned → off. Returns the new mode. */
    fun cycleHeadLockMode(): Int {
        val next = when (headLockMode()) {
            HEAD_LOCK_OFF -> HEAD_LOCK_FOLLOW
            HEAD_LOCK_FOLLOW -> HEAD_LOCK_PINNED
            else -> HEAD_LOCK_OFF
        }
        getSharedPreferences(HEAD_LOCK_PREFS, MODE_PRIVATE).edit().putInt(HEAD_LOCK_MODE_KEY, next).apply()
        updatePcLinkImu()
        updateVideoOutput()
        return next
    }

    /** Size of the pinned screen, remembered across films ([HeadLockMath.DEFAULT_SCREEN_SCALE]). */
    fun headLockScale(): Float =
        getSharedPreferences(HEAD_LOCK_PREFS, MODE_PRIVATE)
            .getFloat(HEAD_LOCK_SCALE_KEY, HeadLockMath.DEFAULT_SCREEN_SCALE)

    /** Remote-control entry point: one notch larger ([steps] > 0) or smaller. Returns the new size. */
    fun stepHeadLockScale(steps: Int): Float {
        val next = HeadLockMath.stepScreenScale(headLockScale(), steps)
        getSharedPreferences(HEAD_LOCK_PREFS, MODE_PRIVATE).edit().putFloat(HEAD_LOCK_SCALE_KEY, next).apply()
        presentation?.renderView?.setScreenScale(next)
        updateVideoOutput()
        return next
    }

    /** Tilt lock: the pinned screen leans with the head instead of keeping the room's horizon. */
    fun isTiltLockEnabled(): Boolean =
        getSharedPreferences(HEAD_LOCK_PREFS, MODE_PRIVATE).getBoolean(HEAD_LOCK_TILT_KEY, false)

    fun toggleTiltLock(): Boolean {
        val on = !isTiltLockEnabled()
        getSharedPreferences(HEAD_LOCK_PREFS, MODE_PRIVATE).edit().putBoolean(HEAD_LOCK_TILT_KEY, on).apply()
        presentation?.renderView?.setRollWithHead(on)
        return on
    }

    /** Curved screen: the pinned screen is wrapped round the viewer instead of lying flat. The default. */
    fun isCurvedScreenEnabled(): Boolean =
        getSharedPreferences(HEAD_LOCK_PREFS, MODE_PRIVATE).getBoolean(HEAD_LOCK_CURVED_KEY, true)

    fun toggleCurvedScreen(): Boolean {
        val on = !isCurvedScreenEnabled()
        getSharedPreferences(HEAD_LOCK_PREFS, MODE_PRIVATE).edit().putBoolean(HEAD_LOCK_CURVED_KEY, on).apply()
        presentation?.renderView?.setCurved(on)
        return on
    }

    /** Put the pinned screen dead ahead of wherever the user is looking now (yaw drifts). */
    fun recenterHeadLock() {
        presentation?.renderView?.recenter()
    }

    /** The message is shown once per screen; the status line says it for as long as it lasts (§2.18.7). */
    private var pcDowngradeShown = false

    private val pcLinkListener = object : PcLinkClient.Listener {
        /**
         * Whether what a client is saying still concerns us.
         *
         * A client outlives the session that owned it twice over: [close] races its own reader, and
         * a handover keeps one alive on purpose so its farewell can leave. The `config` that
         * arrives in either gap used to be applied — and `applyPcLinkAudioConfig` would then build
         * a fresh AudioTrack, putting the PC's sound back on top of the film we just made room for.
         * Both callbacks below run on Main, after whatever cleared these fields.
         */
        private val isLive: Boolean get() = isPcLinkMode && pcLinkClient != null

        override fun onState(state: PcLinkState) {
            if (!isLive) return
            when (state) {
                is PcLinkState.Connecting -> {
                    pcLinkLink = PcLinkSession.Link.CONNECTING
                    setPcLinkStatus(getString(R.string.pclink_connecting), dim = false)
                }
                is PcLinkState.Streaming -> {
                    pcLinkLink = PcLinkSession.Link.STREAMING
                    if (pcLinkClient?.mediaDowngraded == true && !pcDowngradeShown) {
                        pcDowngradeShown = true
                        AppNotice.show(this@PlayerActivity, R.string.pclink_media_downgraded, Toast.LENGTH_LONG)
                    }
                    setPcLinkStatus(pcLinkStreamingStatus(), dim = true)
                }
                is PcLinkState.Reconnecting -> {
                    pcLinkLink = PcLinkSession.Link.RECONNECTING
                    setPcLinkStatus(
                        "$pcLinkServerName — ${getString(R.string.pclink_stream_reconnecting, state.attempt)}" +
                            // By now it is not a hiccup, and the reason is worth reading.
                            if (state.attempt > 8) "\n${state.reason}" else "",
                        dim = false
                    )
                }
                is PcLinkState.Failed -> {
                    // The client is done. Let go of it, so that coming back here connects again, and
                    // the decoder and the audio do not run on for nothing.
                    disconnectPcLink()
                    pcLinkGaveUp = true
                    pcLinkLink = PcLinkSession.Link.FAILED
                    setPcLinkStatus(
                        "$pcLinkServerName — ${getString(R.string.pclink_stream_disconnected, state.reason)}",
                        dim = false
                    )
                }
                is PcLinkState.AuthFailed -> onPcLinkAuthFailed(state.reason)
            }
        }

        override fun onConfig(config: PcLinkStreamConfig) {
            if (!isLive) return
            pcLinkConfig = config
            pcLinkSourceIsSbs = config.isSbs
            pcVideoWidth = config.width
            pcVideoHeight = config.height
            pcDecoder?.configure(config.mime, config.width, config.height)
            applyPcLinkRenderConfig()
            applyPcLinkAudioConfig(config.audio)
            android.util.Log.i(
                "XPlayer2",
                "PC Link config: ${config.mime} ${config.width}x${config.height}@${config.fps} " +
                    "${config.stereo} audio=${config.audio?.let { "${it.codec} ${it.rate}/${it.channels}" } ?: "none"}"
            )
        }

        /**
         * The 3D sliders' truth (§2.20.2), handed to the remote the moment it lands rather than on
         * its next one-second poll. The poll would get there too — [pcLinkStats] carries the same
         * state — but a Reset that takes a second to show, or a slider that sits where the finger
         * left it while the PC has already clamped it, reads as a broken control to someone who
         * cannot see the phone and is judging by the picture.
         */
        override fun onDepth(state: com.teleteh.xplayer2.data.network.PcDepthState) {
            if (!isLive) return
            PcLinkRemoteActivity.currentInstance?.onDepth(state)
        }

        /** The PC's own numbers (§2.21), at the message rate — the rate the spec asks for. */
        override fun onPcStats(stats: com.teleteh.xplayer2.data.network.PcStreamStats) {
            if (!isLive) return
            PcLinkRemoteActivity.currentInstance?.onPcStats(stats)
        }

        /** Network thread — straight into the decoder, no main-thread hop. */
        override fun onVideoFrame(frame: PcVideoFrame) {
            pcDecoder?.submit(frame)
        }

        /**
         * Network thread, same as [onVideoFrame] — the chunks share that socket. Straight into
         * the jitter buffer; the feeder thread inside the player is what talks to AudioTrack.
         */
        override fun onAudioChunk(ptsUs: Long, payload: ByteArray) {
            pcAudio?.submit(ptsUs, payload)
        }
    }

    /**
     * The PC refused our stored key. Two outcomes, and the difference is the whole of §8.4:
     *
     * * `unknown_client` — the PC has genuinely forgotten this phone. Nothing here can fix that, so
     *   we hand the user back to [PcConnectActivity] with [PcConnectActivity.EXTRA_PCLINK_REPAIR],
     *   which offers a fresh ceremony *behind a tap*. Never automatically: a re-pair must always
     *   resurface the 6-digit code, or a MITM could strip the pairing invisibly.
     * * anything else — `bad_proof`, an unverifiable server proof, a `protocol` refusal — is an
     *   impostor or corruption signal. We say so and offer nothing; the client has already stopped
     *   retrying, and "Forget this PC" stays a deliberate long-press on the connect screen.
     */
    private fun onPcLinkAuthFailed(reason: PairingFailure) {
        if (!isPcLinkMode) return
        disconnectPcLink()
        if (reason == PairingFailure.UNKNOWN_TO_PC) {
            pcLinkRepairPending = true
            // With the picture on the glasses the link keeps running while this activity is
            // stopped (see onStop), and a stopped activity may not launch another one — so the
            // bounce is made by the remote in front of us instead. With neither of us started
            // (a parked session, no glasses) it waits for onStart, and the overlay says why.
            if (!bouncePcLinkRepair()) {
                setPcLinkStatus(
                    "$pcLinkServerName — ${getString(R.string.pclink_stream_unknown_client)}",
                    dim = false
                )
            }
            return
        }
        val message = when (reason) {
            PairingFailure.AUTH_FAILED -> R.string.pclink_stream_auth_failed
            // §2.18.7: the pin says this PC has run encrypted before and this session did not.
            PairingFailure.ENCRYPTION_REQUIRED -> R.string.pclink_stream_encryption_required
            else -> R.string.pclink_stream_auth_error
        }
        pcLinkRefusal = message
        setPcLinkStatus("$pcLinkServerName — ${getString(message)}", dim = false)
    }

    /**
     * Hands the user back to [PcConnectActivity] with the re-pair request, if anyone is in a
     * position to. Returns true once that's under way — the caller must then not re-open the link,
     * which would only earn the same refusal.
     *
     * During a cast this activity is *stopped* behind [PcLinkRemoteActivity] and may not launch
     * anything, and it never comes back to STARTED while the remote is up — so waiting for its own
     * `onStart` waited forever and the remote sat on a bare "Disconnected" with no route to the
     * ceremony. The app is in the foreground either way, so the launch is simply made by whichever
     * screen is in front (see [PcLinkRemotePolicy.repairLauncher]).
     */
    internal fun bouncePcLinkRepair(): Boolean {
        if (!pcLinkRepairPending) return false
        val remote = PcLinkRemoteActivity.currentInstance
            ?.takeIf { it.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) }
        val launcher = PcLinkRemotePolicy.repairLauncher(
            playerStarted = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED),
            remoteStarted = remote != null
        )
        val intent = Intent(this, PcConnectActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra(PcConnectActivity.EXTRA_PCLINK_REPAIR, true)
            putExtra(PcConnectActivity.EXTRA_PCLINK_PRIMARY_SCREEN, pcLinkPrimaryScreen)
            putExtra(PcConnectActivity.EXTRA_PCLINK_HOST, pcLinkHost)
            putExtra(PcConnectActivity.EXTRA_PCLINK_CONTROL_PORT, pcLinkControlPort)
            putExtra(PcConnectActivity.EXTRA_PCLINK_VIDEO_PORT, pcLinkVideoPort)
            putExtra(PcConnectActivity.EXTRA_PCLINK_NAME, pcLinkServerName)
            putExtra(PcConnectActivity.EXTRA_PCLINK_SERVER_ID, pcLinkServerId)
        }
        when (launcher) {
            PcLinkRemotePolicy.RepairLauncher.PLAYER -> startActivity(intent)
            // Already leaving of its own accord: keep the request pending rather than dropping it.
            PcLinkRemotePolicy.RepairLauncher.REMOTE ->
                if (remote?.startRepair(intent) != true) return false
            PcLinkRemotePolicy.RepairLauncher.NOBODY -> return false
        }
        pcLinkRepairPending = false
        // Still the usual ending: onDestroy runs exitPcLink(), so the PC gets its speakers back.
        finish()
        return true
    }

    private val pcDecoderListener = object : PcStreamDecoder.Listener {
        override fun onRequestIdr() {
            pcLinkClient?.requestIdr()
        }

        override fun onDecoderError(message: String) {
            runOnUiThread {
                if (!isPcLinkMode) return@runOnUiThread
                setPcLinkStatus("$pcLinkServerName — decoder: $message", dim = false)
                pcDecoderErrorShown = true
            }
        }

        /** Codec callback thread: volatile access only, and one post when an error is over. */
        override fun onFrameRendered(ptsUs: Long) {
            if (pcDecoderErrorShown) {
                pcDecoderErrorShown = false
                runOnUiThread {
                    if (isPcLinkMode && pcLinkLink == PcLinkSession.Link.STREAMING) {
                        setPcLinkStatus(pcLinkStreamingStatus(), dim = true)
                    }
                }
            }
            val delta = android.os.SystemClock.elapsedRealtimeNanos() / 1000L - ptsUs
            if (delta < pcLatencyFloorUs) pcLatencyFloorUs = delta
            pcLatencyUs = delta - pcLatencyFloorUs
            // Both streams carry the server's clock, so the difference between this and the pts
            // of the audio at the DAC is the A/V skew — free to compute, and the only honest way
            // to check lipsync without a slow-motion camera (audio-design §9).
            pcLastRenderedPtsUs = ptsUs
        }

        override fun onVideoSize(width: Int, height: Int) {
            runOnUiThread {
                if (!isPcLinkMode || width <= 0 || height <= 0) return@runOnUiThread
                pcVideoWidth = width
                pcVideoHeight = height
                applyPcLinkRenderConfig()
            }
        }
    }

    // --- overlay: connection state + a tappable latency/throughput readout ---------------------

    private fun ensurePcLinkOverlay() {
        if (pcStatusView != null) return
        val root = findViewById<ViewGroup>(android.R.id.content) ?: return
        val pad = (12 * resources.displayMetrics.density).toInt()
        val chips = android.widget.FrameLayout(this)
        val status = TextView(this).apply {
            com.teleteh.xplayer2.ui.util.TvFocus.ring(this)
            setTextColor(Color.WHITE)
            setBackgroundColor("#B0000000".toColorInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setPadding(pad, pad / 2, pad, pad / 2)
            isClickable = true
            // The overlay is also the toggle: there is no other UI in this mode, and the debug
            // readout is exactly what a "why is it laggy?" report needs.
            setOnClickListener { togglePcLinkDebug() }
            // …and the re-center handle: long-press snaps the world-fixed desktop back to dead
            // ahead (gyro yaw drifts over a long session). Harmless no-op on the phone fallback.
            setOnLongClickListener {
                if (presentation?.desktopView == null) return@setOnLongClickListener false
                recenterPcLink()
                setPcLinkStatus(getString(R.string.pclink_recentered), dim = false)
                uiHandler.postDelayed({
                    if (isPcLinkMode && pcLinkLink == PcLinkSession.Link.STREAMING) setPcLinkStatus(pcLinkStreamingStatus(), dim = true)
                }, 1200L)
                true
            }
        }
        chips.addView(
            status,
            android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = android.view.Gravity.TOP or android.view.Gravity.START
                setMargins(pad, pad, pad, pad)
            }
        )
        // The mute control. Its own tap target opposite the status line: the status line is
        // already the debug toggle, and muting must never be one mis-tap away from that.
        val audio = TextView(this).apply {
            com.teleteh.xplayer2.ui.util.TvFocus.ring(this)
            setTextColor(Color.WHITE)
            setBackgroundColor("#B0000000".toColorInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setPadding(pad, pad / 2, pad, pad / 2)
            isClickable = true
            visibility = View.GONE
            setOnClickListener { togglePcLinkMute() }
        }
        chips.addView(
            audio,
            android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = android.view.Gravity.TOP or android.view.Gravity.END
                setMargins(pad, pad, pad, pad)
            }
        )
        val debug = TextView(this).apply {
            setTextColor("#80FF80".toColorInt())
            setBackgroundColor("#B0000000".toColorInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.MONOSPACE
            setPadding(pad, pad / 2, pad, pad / 2)
            visibility = View.GONE
        }
        chips.addView(
            debug,
            android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = android.view.Gravity.BOTTOM or android.view.Gravity.START
                setMargins(pad, pad, pad, pad)
            }
        )
        // Out of reach of the focus until a remote asks: the first view able to take it would get it at
        // once and stand bright, ringed, over the desktop for the whole session.
        listOf(status, audio).forEach { chip ->
            chip.isFocusable = false
            chip.setOnFocusChangeListener { v, _ -> dimPcChip(v, v.tag == true) }
        }
        val overlay = com.teleteh.xplayer2.ui.SbsMirrorLayout(this).apply {
            addView(chips)
            attachOverlay()
        }
        root.addView(overlay)
        pcOverlay = overlay
        pcStatusView = status
        pcAudioButton = audio
        pcDebugView = debug
        updatePcLinkAudioButton()
    }

    /** The status line while everything is fine: the PC, and that its picture lost the encryption. */
    private fun pcLinkStreamingStatus(): String =
        if (pcLinkLink != PcLinkSession.Link.STREAMING || pcLinkClient?.mediaDowngraded != true) pcLinkServerName
        else "$pcLinkServerName — ${getString(R.string.pclink_state_streaming_clear)}"

    /** What is wrong with the desktop, or null while all is well. */
    private var pcLinkTrouble: String? = null

    /**
     * The viewer in the glasses does not see the phone. When the connection goes, the last picture
     * stays, and without a word it looks as if the PC hung.
     */
    private val pcLinkNoteTick = object : Runnable {
        override fun run() {
            uiHandler.removeCallbacks(this)
            if (!isPcLinkMode) {
                presentation?.showNote(null)
                return
            }
            val silent = pcLinkLink == PcLinkSession.Link.STREAMING &&
                (pcLinkClient?.silentMs ?: 0L) > PcLinkClient.SILENT_MS
            presentation?.showNote(
                pcLinkTrouble ?: if (silent) "$pcLinkServerName — ${getString(R.string.pclink_state_reconnecting)}" else null
            )
            uiHandler.postDelayed(this, PCLINK_NOTE_INTERVAL_MS)
        }
    }

    private fun setPcLinkStatus(text: String, dim: Boolean) {
        pcLinkTrouble = if (dim) null else text
        pcLinkNoteTick.run()
        val view = pcStatusView ?: return
        view.text = text
        // Dimmed = "everything is fine": still there (and still tappable) but out of the way of
        // the picture. Anything else stays fully legible.
        dimPcChip(view, dim)
    }

    private fun togglePcLinkDebug() {
        val debug = pcDebugView ?: return
        if (debug.visibility == View.VISIBLE) {
            debug.visibility = View.GONE
            stopPcLinkDebugTicker()
        } else {
            debug.visibility = View.VISIBLE
            startPcLinkDebugTicker()
        }
    }

    private fun startPcLinkDebugTicker() {
        stopPcLinkDebugTicker()
        pcStatsAtMs = 0L
        val tick = object : Runnable {
            override fun run() {
                updatePcLinkDebugText()
                uiHandler.postDelayed(this, PCLINK_DEBUG_INTERVAL_MS)
            }
        }
        pcDebugTicker = tick
        uiHandler.post(tick)
    }

    private fun stopPcLinkDebugTicker() {
        pcDebugTicker?.let { uiHandler.removeCallbacks(it) }
        pcDebugTicker = null
    }

    private fun updatePcLinkDebugText() {
        val view = pcDebugView ?: return
        val client = pcLinkClient
        val decoder = pcDecoder
        val now = android.os.SystemClock.elapsedRealtime()
        val frames = decoder?.framesRendered ?: 0L
        val bytes = client?.videoBytes?.get() ?: 0L
        if (pcStatsAtMs > 0L && now > pcStatsAtMs) {
            val dt = (now - pcStatsAtMs) / 1000f
            pcStatsFps = (frames - pcStatsFrames) / dt
            pcStatsMbps = (bytes - pcStatsBytes) * 8f / dt / 1_000_000f
        }
        pcStatsAtMs = now
        pcStatsFrames = frames
        pcStatsBytes = bytes
        val config = pcLinkConfig
        view.text = buildString {
            append(config?.let { "${it.mime.removePrefix("video/")} ${it.width}x${it.height} ${it.stereo}" }
                ?: "no config")
            append("\nfps ").append("%.1f".format(pcStatsFps))
            append("  drop ").append(decoder?.droppedFrames ?: 0L)
            append("  frames ").append(frames)
            append("\nrate ").append("%.1f".format(pcStatsMbps)).append(" Mbps")
            append("  resync ").append(client?.resyncBytes?.get() ?: 0L).append(" B")
            append("\nlat +").append(pcLatencyUs / 1000L).append(" ms")
            append("  rtt ").append("%.1f".format((client?.lastRttUs ?: 0L) / 1000f)).append(" ms")
            appendPcLinkAudioDebug(client)
        }
    }

    /**
     * The audio line of the debug overlay: buffer depth, the corrections the jitter buffer has
     * had to make, and the A/V skew — which is what a "the sound is out of sync" report needs and
     * what §9's field measurement is checked against.
     *
     * Skew is (video pts rendered − audio pts at the DAC) on the server's own clock: positive
     * means audio is behind the picture, the direction the design deliberately chose.
     */
    private fun StringBuilder.appendPcLinkAudioDebug(client: PcLinkClient?) {
        val audio = pcAudio
        if (audio == null) {
            append("\naudio ").append(if (pcAudioMuted) "muted" else "none")
            return
        }
        val buffer = audio.buffer
        append("\naudio ").append(audio.format.rate / 1000).append("k/")
            .append(audio.format.channels).append("ch")
        if (audio.isMuted) append(" muted")
        append("  buf ").append(buffer.bufferedMs).append(" ms")
        // Ours (the stream ran dry) and the platform's (the track ran dry, which our silence is
        // there to prevent) — a rising second number means the feeder isn't keeping up locally.
        append("  under ").append(buffer.underruns).append("/").append(audio.platformUnderruns)
        append("\ncorr -").append(buffer.driftDrops).append("/+").append(buffer.driftInserts)
        append("  resync ").append(buffer.hardResyncs)
        append("  gap ").append(buffer.discontinuities)
        append("  drop ").append(client?.audioDropped?.get() ?: 0L)
        val videoPts = pcLastRenderedPtsUs
        val audioPts = buffer.lastPlayedPtsUs
        if (videoPts > 0L && audioPts > 0L) {
            append("  skew ").append((videoPts - audioPts) / 1000L).append(" ms")
        }
    }
}
