package com.teleteh.xplayer2.player

import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Display
import android.view.Surface
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.util.UnstableApi
import com.teleteh.xplayer2.R
import com.teleteh.xplayer2.data.glasses.GlassesController
import com.teleteh.xplayer2.data.glasses.GlassesPresence
import com.teleteh.xplayer2.data.glasses.GlassesProtocol
import com.teleteh.xplayer2.data.network.PairingFailure
import com.teleteh.xplayer2.data.network.PcAudioFormat
import com.teleteh.xplayer2.data.network.PcDepthState
import com.teleteh.xplayer2.data.network.PcLinkAuth
import com.teleteh.xplayer2.data.network.PcLinkClient
import com.teleteh.xplayer2.data.network.PcLinkWire
import com.teleteh.xplayer2.data.network.PcLinkInputReadiness
import com.teleteh.xplayer2.data.network.PcLinkDepthSender
import com.teleteh.xplayer2.data.network.PcLinkInputProtocol
import com.teleteh.xplayer2.data.network.PcLinkInputSender
import com.teleteh.xplayer2.data.network.PcLinkPairingCrypto
import com.teleteh.xplayer2.data.network.PcLinkPairingStore
import com.teleteh.xplayer2.data.network.PcLinkState
import com.teleteh.xplayer2.data.network.PcLinkStreamConfig
import com.teleteh.xplayer2.data.network.PcStreamStats
import com.teleteh.xplayer2.data.network.PcVideoFrame
import com.teleteh.xplayer2.ui.network.PcConnectActivity
import com.teleteh.xplayer2.ui.pclink.PcLinkRemoteActivity
import com.teleteh.xplayer2.ui.pclink.PcLinkRemotePolicy
import com.teleteh.xplayer2.ui.util.AppNotice
import com.teleteh.xplayer2.ui.util.DisplayUtils
import com.teleteh.xplayer2.ui.util.TvFocus

/**
 * One PC Link session: a PC streams its desktop here, so there is no media item and no ExoPlayer at
 * all. The video arrives as Annex-B access units over TCP ([PcLinkClient]) and is decoded straight
 * to a surface with no pacing ([PcStreamDecoder]); the PC does the pacing.
 *
 * It shares only the *output* half of [PlayerActivity]: the picture goes to whichever
 * [OuToSbsGlView] is live, the Presentation's when the glasses are connected, the activity's own
 * otherwise, exactly like a file. The activity owns the screens and says so through [Screen]; this
 * class owns the link, the decoder, the sound and what is said about them.
 *
 * Main thread, except where a member says otherwise. [isActive] is the switch: outside a session
 * nothing here means anything.
 */
@UnstableApi
internal class PcLinkCast(
    private val activity: AppCompatActivity,
    private val screen: Screen
) : PcLinkSession.Host {

    /** What the session needs from the player whose screens it draws on. */
    interface Screen {
        /** What is on the glasses. */
        val presentation: ExternalPlayerPresentation?

        /**
         * The live surface: the one on the glasses while something is shown there, else the one of
         * the player's own window. Null while it is not there yet.
         */
        val pictureSurface: Surface?

        /** The flat view the picture is on now. */
        fun activeView(): OuToSbsGlView?

        /** The player's hold on the glasses' USB link. */
        val glasses: GlassesController?

        /** The glasses' display is away for a moment, as it is while they change their mode. */
        val panelAway: Boolean

        /** Whether the renderer has to swap the eyes. */
        val swapEyes: Boolean

        /** Ends whatever is on the glasses, a film of this player included. */
        fun takeGlasses()

        /** Puts the film player's own screen away for a desktop called [title]. */
        fun standFilmDown(title: String)

        /** …and brings it back. */
        fun showFilmControls()

        /** From now on the window's surface is handed to [updateSurface]. */
        fun watchLocalSurface()

        fun dropPresentation()

        /** Looks at the displays now, or once their events have settled. */
        fun reconcile()
        fun scheduleReconcile()

        /** Whether head tracking is needed may have changed. */
        fun updateImu()
    }

    private val uiHandler = Handler(Looper.getMainLooper())

    private var pcHost: String? = null
    private var pcControlPort: Int = 0
    private var pcVideoPort: Int = 0
    private var pcName: String = ""
    /** The PC's identity fingerprint, when [PcConnectActivity] paired or re-authenticated with it. */
    private var pcServerId: String? = null
    /** This session has used a stored pairing. Set on the client's IO thread, see [auth]. */
    @Volatile private var wasPaired = false
    /** A `unknown_client` refusal waiting to hand the user back to [PcConnectActivity]. */
    private var repairPending = false
    // Built on demand from the client's IO thread (see [auth]), read from there only.
    @Volatile private var pairings: PcLinkPairingStore? = null
    @Volatile private var pcClient: PcLinkClient? = null
    // Read from the network reader thread (onVideoFrame), so volatile.
    @Volatile private var pcDecoder: PcStreamDecoder? = null
    private var pcConfig: PcLinkStreamConfig? = null
    private var sourceIsSbs = false
    private var pcVideoWidth = 0
    private var pcVideoHeight = 0
    // The PC's system audio, when the server negotiated any. Null the whole time `config.audio`
    // is absent, which is exactly the pre-audio behaviour. Read from the network reader thread.
    private val audioOwner = PcLinkAudioOwner<PcAudioPlayer> { it.release() }
    private val pcAudio: PcAudioPlayer? get() = audioOwner.current
    /** The user's mute choice, kept across reconnects and format changes within one session. */
    private var pcAudioMuted = false
    /**
     * The PC's own answer to "do you have sound for us", as its last `config` gave it. A separate
     * fact from [pcAudio] being alive, because our own mute is acknowledged by a `config` with no
     * audio and so destroys the track — see [PcLinkAudioRouting], which owns both rules.
     */
    private var pcAudioOffered = false
    private var overlay: PcLinkOverlay? = null
    private val avSkew = PcAvSkew()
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
    private var link = PcLinkSession.Link.CONNECTING

    /** True from the launch with the PC Link extras until [exit]. */
    val isActive: Boolean get() = pcHost != null

    /** For `dumpsys`. */
    fun pictureSteps(): List<String>? = pcDecoder?.pictureSteps()

    /**
     * The one-shot a starting cast arms, because there is no event to wait for when the panel never
     * comes up at all — see [ExternalPanelPolicy.ENTRY_GRACE_MS].
     */
    private val panelGrace = Runnable {
        panelGraceArmed = false
        screen.reconcile()
    }

    /**
     * Whether the starting cast's [panelGrace] is still pending.
     *
     * While it is, a reconcile that finds no panel keeps quiet rather than ending the session: the
     * grace is the deadline, and the display events that fire in the meantime — glasses being
     * plugged in, the panel re-enumerating, the player's own surface settling — used to cancel it
     * and put the same verdict 1.2 s away instead of 8 s. A cast could therefore die three seconds
     * in, silently (the explanation belonged to the timer, not to the answer), which reads exactly
     * like a crash.
     */
    var panelGraceArmed = false
        private set

    /** An external panel has been up at some point during this cast — see [ExternalPanelPolicy]. */
    var sawPanel = false

    /** The user confirmed that this device's own screen is the glasses. */
    var primaryScreen = false
        private set

    /** This cast goes on without an external panel: the glasses are this device's own screen. */
    var onOwnScreen = false

    /** One-time setup for a PC Link session, then [connect]. */
    fun start(intent: Intent, host: String) {
        exit()
        // The other half of the exclusivity, and the one that was already intended: the glasses can
        // only show one thing, so a film — in this player or in an older one still holding the
        // panel — comes off before the desktop goes on. `PlayerActivity.onNewIntent` has already released the
        // player when the intent landed here, but a fresh instance reaches this by another road.
        screen.takeGlasses()
        pcHost = host
        // The film's world-fixed screen and its IMU wish must not carry over into the desktop:
        // without SPACES_MODE PC Link reuses the film's presentation.
        screen.updateImu()
        // A new session even when it is the same PC at the same address: whatever a reader has
        // collected describes the one that just ended, and splicing the two would draw a minute
        // that never happened.
        pcSessionId = PcLinkSession.newSessionId()
        link = PcLinkSession.Link.CONNECTING
        pcControlPort = intent.getIntExtra(PcConnectActivity.EXTRA_PCLINK_CONTROL_PORT, DEFAULT_CONTROL_PORT)
        pcVideoPort = intent.getIntExtra(PcConnectActivity.EXTRA_PCLINK_VIDEO_PORT, DEFAULT_VIDEO_PORT)
        pcName = intent.getStringExtra(PcConnectActivity.EXTRA_PCLINK_NAME)
            ?.takeIf { it.isNotBlank() } ?: host
        wasPaired = false
        pcServerId = intent.getStringExtra(PcConnectActivity.EXTRA_PCLINK_SERVER_ID)
            ?.takeIf { it.isNotBlank() }
        // Fresh session, fresh panel history: whether a panel ever came up is a fact about *this*
        // cast, and it decides both whether losing it is an ending and whether that ending needs
        // explaining. A presentation already on screen is a panel already seen.
        sawPanel = screen.presentation != null
        onOwnScreen = false
        primaryScreen = intent.getBooleanExtra(PcConnectActivity.EXTRA_PCLINK_PRIMARY_SCREEN, false)
        screen.standFilmDown(pcName)
        applyRenderConfig()
        // Our own surface listener replaces the one the film player installs; in PC Link mode
        // that never runs, and on a mode switch the other side re-installs its own.
        screen.watchLocalSurface()
        if (overlay == null) {
            overlay = PcLinkOverlay.show(
                activity, onMute = ::toggleMute, onRecenter = ::recenterFromOverlay, debugText = ::debugText
            )
            updateAudioButton()
        }
        setStatus(activity.getString(R.string.pclink_connecting), dim = false)
        connect()
        // The door proved a pair of glasses is plugged in, not that its screen is up. Give the panel
        // its grace and then let the rule that governs *losing* it decide — that rule was only ever
        // wired to a transition, so a cast that never had a panel was never asked about at all, and
        // ran on with the desktop flattened into the player's window, the PC's speakers held, and no remote
        // (the player makes none without a presentation).
        uiHandler.removeCallbacks(panelGrace)
        panelGraceArmed = true
        uiHandler.postDelayed(panelGrace, ExternalPanelPolicy.ENTRY_GRACE_MS)
    }

    /** The client ran out of time to retry. Not set when the PC refused us: that needs the user. */
    private var gaveUp = false

    /** What the PC Link screens say in place of "Disconnected": this one may be behind them. */
    private var refusal: Int? = null

    /** Opens the link again after the client gave up on it. */
    fun reconnect() {
        if (isActive && gaveUp) connect()
    }

    /** Opens (or re-opens, after a background trip) the link. */
    fun connect() {
        val host = pcHost ?: return
        if (pcClient != null) return
        gaveUp = false
        refusal = null
        pcLatencyFloorUs = Long.MAX_VALUE
        pcLatencyUs = 0L
        val decoder = PcStreamDecoder(decoderListener)
        pcDecoder = decoder
        pcConfig?.let { decoder.configure(it.mime, it.width, it.height) }
        updateSurface()
        lateinit var client: PcLinkClient
        client = PcLinkClient(
            context = activity.applicationContext,
            host = host,
            controlPort = pcControlPort,
            videoPort = pcVideoPort,
            listener = clientListener { pcClient === client },
            authProvider = { auth() }
        )
        pcClient = client
        // A reconnect (this is a fresh client — backgrounding tore the last one down) starts out
        // asking for audio, because `hello` carrying caps is itself the request. Re-assert a mute
        // the user made before, or the PC would resume spending 1.5 Mbit/s on sound we discard.
        if (pcAudioMuted) client.setAudioEnabled(false)
        // before `hello`, which is what carries it. Not while the display is away: see
        // applyRenderConfig.
        if (!screen.panelAway) reportEye()
        client.connect(activity.lifecycleScope)
        // Say what the glasses are showing straight away (protocol.md §2.16). The PC decides what
        // to do with it — with its own setting on "follow the glasses", being told "3d" is what
        // turns its desktop into stereo — and until it is told anything it keeps its default and
        // sends mono. There was no report at all until a *change* was noticed, so the commonest
        // case of the lot, glasses already in 3D before the cast started, got mono forever.
        if (!screen.panelAway) client.reportGlasses(glassesAreStereo())
        // …and again whenever the glasses say their mode changed. Recomputed from the panel rather
        // than taken from the event, because the event's mode is `lastReportedMode` — the last
        // thing *we* commanded — which is right for XREAL and simply never moves for a brand the
        // controller cannot read back. The measurement is brand-agnostic.
        screen.glasses?.setPlaybackListener { _, _ ->
            activity.runOnUiThread {
                // The hop off the glasses' thread outlives the session it was posted in: the
                // listener is dropped on disconnect, but a callback already in flight is not, and
                // pushing a PC Link render config onto a film's view would re-cut its picture.
                if (!isActive) return@runOnUiThread
                // The renderer is handed the same fact in the same call, which is how a pair of
                // glasses in 2D stopped showing two half-width copies of the desktop.
                applyRenderConfig()
                // A mode switch tears the panel down and brings it back at a different size, so
                // the shape read a moment ago is quite possibly the old one; take it again once
                // the hot-plug burst settles.
                screen.scheduleReconcile()
            }
        }
        overlay?.resumeDebug()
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
    private fun auth(): PcLinkAuth? {
        val serverId = pcServerId ?: return null
        var store = pairings ?: PcLinkPairingStore(activity.applicationContext).also { pairings = it }
        // Exactly this PC: PcConnectActivity has already resolved which pairing belongs to the
        // address, so there is nothing here for the FSM's other candidates to rescue.
        var pairing = store.get(serverId)
        // AndroidKeyStore can fail for a moment. This runs on the client's IO thread, so ask again
        // before telling the user to pair anew. With a new store: this one may have been created
        // during the failure, and then it has no key to open anything with.
        var retries = 0
        while (pairing == null && retries++ < 3 && store.isPaired(serverId)) {
            Thread.sleep(150)
            store = PcLinkPairingStore(activity.applicationContext).also { pairings = it }
            pairing = store.get(serverId)
        }
        if (pairing != null) {
            wasPaired = true
        } else if (!wasPaired && !store.isPaired(serverId)) {
            return null   // never paired: the id is only what discovery advertised
        } else if (store.isLockedOut(serverId)) {
            // The pairing is good, the Keystore is not: that is for the client's own retry, not for
            // the user to pair again.
            pairings = null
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
                    pairings = null   // built while the Keystore was failing; the next attempt makes a new one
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
    fun disconnect(sayGoodbye: Boolean = false) {
        overlay?.pauseDebug()
        screen.glasses?.setPlaybackListener(null)
        val client = pcClient
        pcClient = null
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
            uiHandler.postDelayed(pcFarewell, FAREWELL_MS)
        } else {
            closePcFarewell()
            client?.close()
        }
        pcDecoder?.release()
        pcDecoder = null
        // The audio path is session-scoped like the decoder: the next `config` rebuilds it, and a
        // phone in a pocket must not hold a live AudioTrack (or the glasses' audio route) open.
        audioOwner.replace(null)
        avSkew.reset()
        updateAudioButton()
    }

    /**
     * A client kept alive past the end of its session so its farewell can leave — see
     * [disconnect]. Never more than one, and never past the next thing that happens: a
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
    fun exit() {
        if (!isActive) return
        // The entry grace belongs to a session that is over. (A stray fire is already harmless —
        // the player's reconcile returns early once this is no longer PC Link mode — but a
        // pending "no panel, end it" against the next session is not something to leave lying.)
        uiHandler.removeCallbacks(panelGrace)
        panelGraceArmed = false
        sawPanel = false
        primaryScreen = false
        // Leaving the mode is the user going somewhere else, so the PC is told rather than left to
        // work it out. Backgrounding (`disconnect()` on its own) is not: the session is
        // coming back, and re-muting it on the way out would only have to be undone.
        disconnect(sayGoodbye = true)
        // A world-fixed presentation is PC Link-only: drop it so whatever comes next (a file, or
        // nothing) gets the normal OuToSbsGlView presentation recreated by the usual lifecycle
        // paths. This also turns the IMU off via [Screen.dropPresentation].
        if (screen.presentation?.isWorldFixedDesktop == true) screen.dropPresentation()
        pcHost = null
        noteTick.run()
        // The other way round: the film's world-fixed screen applies again on the presentation
        // that PC Link was using.
        screen.updateImu()
        pcName = ""
        pcServerId = null
        wasPaired = false
        pairings = null
        repairPending = false
        pcConfig = null
        sourceIsSbs = false
        pcVideoWidth = 0
        pcVideoHeight = 0
        pcAudioMuted = false
        // Deliberately not cleared by `disconnect()` alongside the track: a parked session
        // has not stopped having sound, and the reconnect re-asserts the user's choice. Leaving the
        // mode is where the PC's answer stops meaning anything.
        pcAudioOffered = false
        overlay?.remove()
        overlay = null
        screen.showFilmControls()
        // The cast and its remote have one lifetime between them: whichever side ends first takes
        // the other with it, so the user is never left holding a remote for a session that stopped
        // (nor — the older fault — dropped onto the player's own empty window). Re-entrant from
        // the remote's own exit, and a no-op there: it has already started leaving.
        PcLinkRemoteActivity.currentInstance?.onSessionEnded()
    }

    /**
     * The surface handoff, and the single place that decides which one is live:
     *
     * * glasses connected → the [ExternalPlayerPresentation]'s GL view owns the picture;
     * * no glasses (or the panel just went away) → the player's own view.
     *
     * Both surfaces arrive asynchronously (GLSurfaceView creates them on its own thread) and can
     * disappear at any moment when the goggles are taken off; passing null detaches the codec
     * until one comes back. The decoder rebuilds itself and asks for a fresh IDR on every change,
     * so a swap costs one sync frame and nothing else.
     */
    fun updateSurface() {
        pcDecoder?.setSurface(screen.pictureSurface)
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
        externalPanel = measureDisplay(screen.presentation?.display),
        // …and where there is no external panel, this device's own screen may itself be the
        // glasses (a TV box, a pocket PC in desktop mode). A phone's own screen answers "flat"
        // here, which is exactly right: with the desktop flattened into the player's window there is no
        // second eye to send.
        ownScreen = measureDisplay(ownDisplay()),
        remembered3d = screen.glasses?.let { GlassesProtocol.is3DMode(it.lastMode()) } ?: false,
    )

    /**
     * Tells the PC how many pixels one eye is shown. The phone's own screen does not count, only
     * one that is the glasses; the panel does before anything is drawn on it.
     */
    private fun reportEye() {
        val client = pcClient ?: return
        // A cast kept without a panel is on the glasses only where there is no screen to touch: on a
        // phone it is on the phone, until the glasses' panel comes up.
        val glassesAreOwnScreen = primaryScreen || (onOwnScreen &&
            (TvFocus.isTelevision(activity) || GlassesPresence.ownScreen(activity) != GlassesPresence.OwnScreen.UPRIGHT))
        val panel = screen.presentation?.display ?: DisplayUtils.findUltraWideExternalDisplay(activity)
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

    /** The display the player's own window is on — the phone's screen, or the glasses. */
    private fun ownDisplay(): Display? = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) activity.display
        else @Suppress("DEPRECATION") activity.windowManager.defaultDisplay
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
    fun applyRenderConfig() {
        val stereoPanel = glassesAreStereo()
        // The PC is told the same fact, from the same measurement, at the same moment — this is
        // the single place either side learns what the glasses are showing, so they cannot drift
        // apart again. Cheap to repeat: the client sends `glasses` only when the answer changed
        // (and once more after a reconnect, which starts with the server knowing nothing).
        // While the glasses change their mode there is no panel to measure, and the PC would
        // turn its desktop to 2D, or to the phone's size, for those two seconds.
        if (!screen.panelAway) {
            pcClient?.reportGlasses(stereoPanel)
            reportEye()
        }
        screen.presentation?.desktopView?.let { desktop ->
            pcConfig?.let { c -> desktop.setCanvas(c.canvasAngularWidthDeg, c.canvasDistanceM) }
            desktop.setSourceIsSbs(sourceIsSbs, pcConfig?.packing)
            // What the panel is, which is a different question from how the stream is packed:
            // glasses sitting in 2D are an ordinary flat display and must be drawn once.
            desktop.setPanelIsStereo(stereoPanel)
            if (pcVideoWidth > 0 && pcVideoHeight > 0) {
                desktop.setVideoSize(pcVideoWidth, pcVideoHeight)
            }
            return
        }
        val v = screen.activeView() ?: return
        v.setCastDesktop()
        // SBS *output* only when the screen is the glasses' 3D panel. In 2D they are an ordinary
        // 1920x1080 external display — below `findUltraWideExternalDisplay`'s threshold, so no
        // presentation is made and the player's window is simply mirrored into them. Splitting it in two
        // there is what put a pair of half-width desktops on a flat panel.
        v.setSbsEnabled(sourceIsSbs && stereoPanel)
        v.setSourceIsSbs(sourceIsSbs)
        // A flat desktop in glasses that stand in 3D: once for each eye. The PC sends one for a
        // second or two after every connection, until its depth is ready, and all the time with 3D
        // off there. Drawn once, it lay across both eyes and each of them saw a half.
        v.setDuplicateMonoToSbs(stereoPanel && !sourceIsSbs)
        // Never for a cast, whatever the film preference says — see StereoEyeSwap.rendererFlag.
        v.setSwapEyes(screen.swapEyes)
        v.setColorSource(HdrToneMap.Source.SDR)
        // The desktop's shape is known exactly and is used as it is: see RESIZE_MODE_SOURCE_ASPECT.
        // A side-by-side pair gets the same treatment per eye, once the desktop's shape has been
        // read back off the frame: the server packs the pair at the desktop's own width as
        // readily as at twice it and announces both as "sbs" — see PcLinkFrameLayout.
        v.setCastPacking(pcConfig?.packing)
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
    private fun applyAudioConfig(format: PcAudioFormat?) {
        // First, and before any of the early returns below: every `config` is the PC restating what
        // it has, including the one with no audio that acknowledges our own mute.
        pcAudioOffered = PcLinkAudioRouting.offeredAfterConfig(
            configHasAudio = format != null,
            wasOffered = pcAudioOffered,
            mutedHere = pcAudioMuted
        )
        val current = pcAudio
        if (format == null) {
            audioOwner.replace(null)
            updateAudioButton()
            return
        }
        if (current != null && current.format == format) {
            updateAudioButton()
            return
        }
        audioOwner.replace(null)
        // PcAudioPlayer only reports errors after start(), when its identity is installed.
        lateinit var player: PcAudioPlayer
        player = PcAudioPlayer(format) { message ->
            activity.runOnUiThread {
                if (!isActive || !audioOwner.releaseIfCurrent(player)) return@runOnUiThread
                android.util.Log.w("XPlayer2", "PC Link audio: $message")
                failAudio()
            }
        }
        audioOwner.replace(player)
        player.setMuted(pcAudioMuted || screen.panelAway)
        // start() can both report the error synchronously and return false. The owner gate
        // ensures either path handles it once, without touching a later replacement.
        if (!player.start() && audioOwner.releaseIfCurrent(player)) {
            failAudio()
        }
        updateAudioButton()
    }

    /**
     * This phone couldn't play what the PC offered (§12: no output device, an engine error).
     *
     * Tell the PC to stop spending the bandwidth, and show the same muted state a deliberate mute
     * shows — which is honest (there is no sound) and, unlike a vanished button, leaves the user a
     * way back: unmuting asks for audio again, and the PC answers with a fresh `config`.
     */
    private fun failAudio() {
        pcAudioMuted = true
        pcClient?.setAudioEnabled(false)
        updateAudioButton()
    }

    /**
     * Also silent while the display is away: the glasses' audio may go with it, and the computer's
     * sound must not come out of the phone meanwhile. Only here; the PC is not told.
     */
    fun applyAudioMute() {
        pcAudio?.setMuted(pcAudioMuted || screen.panelAway)
    }

    /** The overlay's speaker button: mute locally now, ask the PC to stop sending right after. */
    private fun toggleMute() {
        if (!isActive) return
        pcAudioMuted = !pcAudioMuted
        applyAudioMute()
        // Local gate first (instant), wire second (saves the 1.5 Mbit/s). The PC acknowledges by
        // re-sending `config` with or without `audio`, which flows back through onConfig.
        pcClient?.setAudioEnabled(!pcAudioMuted)
        updateAudioButton()
    }

    /**
     * Whether this session has sound to route at all — what the overlay's speaker button and the
     * remote's switch are both drawn from, asked in one place so the two cannot drift apart.
     */
    private fun hasSoundToRoute(): Boolean = PcLinkAudioRouting.hasSoundToRoute(
        offered = pcAudioOffered,
        playing = pcAudio != null,
        mutedHere = pcAudioMuted
    )

    private fun updateAudioButton() {
        overlay?.showAudio(visible = isActive && hasSoundToRoute(), muted = pcAudioMuted)
    }

    /** A key of the remote, before anything else sees it. True when it only showed the two buttons. */
    fun wakeChips(keyCode: Int): Boolean = overlay?.wake(keyCode) == true

    /**
     * Re-anchors the virtual desktop dead ahead of wherever the user is looking right now —
     * gyro-only yaw drifts over a long session, and this is the one-gesture fix. Reached from
     * the phone remote's touchpad long-press and a long-press on the PC Link status overlay.
     */
    override fun recenterPcLink() {
        if (!isActive) return
        screen.presentation?.desktopView?.recenter()
    }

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
        if (!isActive) return null
        val client = pcClient
        val audio = pcAudio
        val buffer = audio?.buffer
        return PcLinkSession.Stats(
            sessionId = pcSessionId,
            serverName = pcName,
            // A session with no client is parked, not streaming: with no glasses attached, this
            // player drops the sockets when it stops (see its onStop) and rebuilds them when it comes
            // back. Reporting the last state it saw would leave the tab saying "streaming" over a
            // frozen zero. With the glasses on — the case this tab is for — nothing is dropped and
            // this is the client's own state.
            link = if (client == null) PcLinkSession.Link.FAILED else link,
            // Both restart at zero when a dropped link is rebuilt (a new decoder, a new client),
            // which is why the contract tells readers to floor a negative difference at zero.
            framesRendered = pcDecoder?.framesRendered ?: 0L,
            videoBytes = client?.videoBytes?.get() ?: 0L,
            droppedFrames = pcDecoder?.droppedFrames ?: 0L,
            // Null all the way through rather than a zero: a parked or refused session has no client
            // to ask, and until the first pong lands the client has no answer either.
            rttMs = client?.lastRttUs?.div(1000f),
            codec = pcConfig?.mime?.removePrefix("video/"),
            width = pcConfig?.width ?: 0,
            height = pcConfig?.height ?: 0,
            stereo = pcConfig?.stereo,
            contentWidth = pcConfig?.let(PcLinkInputProtocol::contentWidthOf) ?: 0,
            audioRateHz = audio?.format?.rate ?: 0,
            audioChannels = audio?.format?.channels ?: 0,
            audioBufferedMs = buffer?.bufferedMs ?: 0,
            // Ours (the stream ran dry) and the platform's (the track ran dry) are one fact to a
            // reader who is not debugging the feeder.
            audioDropouts = (buffer?.underruns ?: 0L) + (audio?.platformUnderruns?.toLong() ?: 0L),
            audioSkewMs = avSkew.ms,
            audioToGlasses = !pcAudioMuted,
            audioAvailable = hasSoundToRoute(),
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
            refusal = refusal,
            pictureReady = client?.pictureReady == true
        )
    }

    /**
     * The 3D-slider path of this session (§2.20.3), or null when there is no session.
     *
     * The same bare pass-through as [pcLinkInput]: whether there is anything to adjust is the PC's
     * answer (`depth.active`), carried in [pcLinkStats], and nothing here may add a gate of its own.
     */
    override fun pcLinkDepth(): PcLinkDepthSender? {
        if (!isActive) return null
        return pcClient?.depth
    }

    /** The game controllers of this session, or null when there is no session. */
    override fun pcLinkPads(): com.teleteh.xplayer2.data.network.PcLinkPads? = if (isActive) pcClient?.pads else null

    override fun showPcLinkPadMode(isMouse: Boolean) {
        screen.presentation?.showPadMode(isMouse) ?: overlay?.showPadMode(isMouse)
    }

    /**
     * The input path of this session (§2.19), or null when the PC has not granted input.
     *
     * A bare pass-through — the negotiation, the encryption gate and the "not before the video
     * connection" rule all live in [PcLinkClient], which is the only place that knows the answers.
     * Nothing here may add a condition of its own: a second gate is a second thing to get wrong.
     */
    override fun pcLinkInput(): PcLinkInputSender? {
        if (!isActive) return null
        return pcClient?.input
    }

    /**
     * The routing switch on the tab. Routed through the same [toggleMute] the overlay button
     * uses rather than repeating it: the local gate, the `set_audio` on the wire that hands the
     * PC's own speakers back, and the button's own label all move together there.
     */
    override fun setPcLinkAudioToGlasses(enabled: Boolean) {
        if (!isActive) return
        if (enabled == !pcAudioMuted) return
        toggleMute()
    }

    /** The tab's disconnect. Same ending as an eviction: the session stops and the window goes. */
    override fun endPcLink() {
        if (!isActive) return
        exit()
        activity.finish()
    }

    /** The message is shown once per screen; the status line says it for as long as it lasts (§2.18.7). */
    private var pcDowngradeShown = false

    private fun clientListener(ownsClient: () -> Boolean) = object : PcLinkClient.Listener {
        /**
         * Whether what a client is saying still concerns us.
         *
         * A client outlives the session that owned it twice over: [PcLinkClient.close] races its own reader, and
         * a handover keeps one alive on purpose so its farewell can leave. The `config` that
         * arrives in either gap used to be applied — and `applyAudioConfig` would then build
         * a fresh AudioTrack, putting the PC's sound back on top of the film we just made room for.
         * Both callbacks below run on Main, after whatever cleared these fields.
         */
        private val isLive: Boolean get() = isActive && ownsClient()

        override fun onState(state: PcLinkState) {
            if (!isLive) return
            when (state) {
                is PcLinkState.Connecting -> {
                    link = PcLinkSession.Link.CONNECTING
                    lowSignal = false // the PC says it anew over each connection
                    setStatus(activity.getString(R.string.pclink_connecting), dim = false)
                }
                is PcLinkState.Streaming -> {
                    link = PcLinkSession.Link.STREAMING
                    if (pcClient?.mediaDowngraded == true && !pcDowngradeShown) {
                        pcDowngradeShown = true
                        AppNotice.show(activity, R.string.pclink_media_downgraded, Toast.LENGTH_LONG)
                    }
                    showStreamingStatus()
                }
                is PcLinkState.Reconnecting -> {
                    link = PcLinkSession.Link.RECONNECTING
                    setStatus(
                        "$pcName — ${activity.getString(R.string.pclink_stream_reconnecting, state.attempt)}" +
                            // By now it is not a hiccup, and worth more words.
                            if (state.attempt > 8) "\n${unreachable(state.reason)}" else "",
                        dim = false
                    )
                }
                is PcLinkState.Failed -> {
                    // The client is done. Let go of it, so that coming back here connects again, and
                    // the decoder and the audio do not run on for nothing.
                    disconnect()
                    gaveUp = true
                    link = PcLinkSession.Link.FAILED
                    setStatus(
                        "$pcName — ${activity.getString(R.string.pclink_stream_disconnected, unreachable(state.reason))}",
                        dim = false
                    )
                }
                is PcLinkState.AuthFailed -> onAuthFailed(state.reason)
            }
        }

        override fun onWireStarted(wire: PcLinkWire) {
            if (!isLive || pcClient?.ownsWire(wire) != true) return
            pcDecoder?.beginWire(wire)
        }

        override fun onConfig(config: PcLinkStreamConfig) {
            if (!isLive) return
            pcConfig = config
            sourceIsSbs = config.isSbs
            // Once a connection: the size is cleared when it ends.
            if (pcVideoWidth == 0) com.teleteh.xplayer2.util.Diagnostics.pcLinkStarted(config.width, config.height)
            pcVideoWidth = config.width
            pcVideoHeight = config.height
            pcDecoder?.configure(config.mime, config.width, config.height)
            applyRenderConfig()
            applyAudioConfig(config.audio)
            android.util.Log.i(
                "XPlayer2",
                "PC Link config: ${config.mime} ${config.width}x${config.height}@${config.fps} " +
                    "${config.stereo} packing=${config.packing?.wire ?: "none"} audio=${config.audio?.let { "${it.codec} ${it.rate}/${it.channels}" } ?: "none"}"
            )
        }

        /**
         * The 3D sliders' truth (§2.20.2), handed to the remote the moment it lands rather than on
         * its next one-second poll. The poll would get there too — [pcLinkStats] carries the same
         * state — but a Reset that takes a second to show, or a slider that sits where the finger
         * left it while the PC has already clamped it, reads as a broken control to someone who
         * cannot see the phone and is judging by the picture.
         */
        override fun onDepth(state: PcDepthState) {
            if (!isLive) return
            PcLinkRemoteActivity.currentInstance?.onDepth(state)
        }

        /** The PC's own numbers (§2.21), at the message rate — the rate the spec asks for. */
        override fun onPcStats(stats: PcStreamStats) {
            if (!isLive) return
            PcLinkRemoteActivity.currentInstance?.onPcStats(stats)
        }

        override fun onLinkQuality(low: Boolean) {
            if (isLive) lowSignal = low
        }

        /** Network thread — straight into the decoder, no main-thread hop. */
        override fun onVideoFrame(frame: PcVideoFrame) = Unit

        override fun onVideoFrame(frame: PcVideoFrame, wire: PcLinkWire) {
            if (isLive && pcClient?.ownsWire(wire) == true) pcDecoder?.submit(frame, wire)
        }

        /**
         * Network thread, same as [onVideoFrame] — the chunks share that socket. Straight into
         * the jitter buffer; the feeder thread inside the player is what talks to AudioTrack.
         */
        override fun onAudioChunk(ptsUs: Long, payload: ByteArray) {
            if (isLive) pcAudio?.submit(ptsUs, payload)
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
    private fun onAuthFailed(reason: PairingFailure) {
        if (!isActive) return
        disconnect()
        if (reason == PairingFailure.UNKNOWN_TO_PC) {
            repairPending = true
            // With the picture on the glasses the link keeps running while the player is
            // stopped (see its onStop), and a stopped activity may not launch another one — so the
            // bounce is made by the remote in front of us instead. With neither of us started
            // (a parked session, no glasses) it waits for its onStart, and the overlay says why.
            if (!bounceRepair()) {
                setStatus(
                    "$pcName — ${activity.getString(R.string.pclink_stream_unknown_client)}",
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
        refusal = message
        setStatus("$pcName — ${activity.getString(message)}", dim = false)
    }

    /**
     * Hands the user back to [PcConnectActivity] with the re-pair request, if anyone is in a
     * position to. Returns true once that's under way — the caller must then not re-open the link,
     * which would only earn the same refusal.
     *
     * During a cast the player is *stopped* behind [PcLinkRemoteActivity] and may not launch
     * anything, and it never comes back to STARTED while the remote is up — so waiting for its own
     * `onStart` waited forever and the remote sat on a bare "Disconnected" with no route to the
     * ceremony. The app is in the foreground either way, so the launch is simply made by whichever
     * screen is in front (see [PcLinkRemotePolicy.repairLauncher]).
     */
    fun bounceRepair(): Boolean {
        if (!repairPending) return false
        val remote = PcLinkRemoteActivity.currentInstance
            ?.takeIf { it.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) }
        val launcher = PcLinkRemotePolicy.repairLauncher(
            playerStarted = activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED),
            remoteStarted = remote != null
        )
        val intent = Intent(activity, PcConnectActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra(PcConnectActivity.EXTRA_PCLINK_REPAIR, true)
            putExtra(PcConnectActivity.EXTRA_PCLINK_PRIMARY_SCREEN, primaryScreen)
            putExtra(PcConnectActivity.EXTRA_PCLINK_HOST, pcHost)
            putExtra(PcConnectActivity.EXTRA_PCLINK_CONTROL_PORT, pcControlPort)
            putExtra(PcConnectActivity.EXTRA_PCLINK_VIDEO_PORT, pcVideoPort)
            putExtra(PcConnectActivity.EXTRA_PCLINK_NAME, pcName)
            putExtra(PcConnectActivity.EXTRA_PCLINK_SERVER_ID, pcServerId)
        }
        when (launcher) {
            PcLinkRemotePolicy.RepairLauncher.PLAYER -> activity.startActivity(intent)
            // Already leaving of its own accord: keep the request pending rather than dropping it.
            PcLinkRemotePolicy.RepairLauncher.REMOTE ->
                if (remote?.startRepair(intent) != true) return false
            PcLinkRemotePolicy.RepairLauncher.NOBODY -> return false
        }
        repairPending = false
        // Still the usual ending: the player's onDestroy runs exit(), so the PC gets its speakers back.
        activity.finish()
        return true
    }

    private val decoderListener = object : PcStreamDecoder.Listener {
        override fun onRequestIdr(wire: PcLinkWire) {
            pcClient?.takeIf { it.ownsWire(wire) }?.requestIdr()
        }

        override fun onDecoderError(message: String, wire: PcLinkWire) {
            activity.runOnUiThread {
                if (!isActive || pcClient?.ownsWire(wire) != true) return@runOnUiThread
                setStatus("$pcName — decoder: $message", dim = false)
                pcDecoderErrorShown = true
            }
        }

        /** Codec callback thread: volatile access only, and one post when an error is over. */
        override fun onFrameRendered(ptsUs: Long, wire: PcLinkWire) {
            val client = pcClient ?: return
            val readiness = client.pictureRendered(wire)
            if (readiness == PcLinkInputReadiness.Rendered.STALE) return
            if (readiness == PcLinkInputReadiness.Rendered.FIRST || pcDecoderErrorShown) {
                pcDecoderErrorShown = false
                activity.runOnUiThread {
                    if (isActive && pcClient === client && client.ownsWire(wire) &&
                        link == PcLinkSession.Link.STREAMING
                    ) showStreamingStatus()
                }
            }
            val delta = SystemClock.elapsedRealtimeNanos() / 1000L - ptsUs
            if (delta < pcLatencyFloorUs) pcLatencyFloorUs = delta
            pcLatencyUs = delta - pcLatencyFloorUs
            // Both streams carry the server's clock, so the difference between this and the pts
            // of the audio at the DAC is the A/V skew — free to compute, and the only honest way
            // to check lipsync without a slow-motion camera (audio-design §9).
            avSkew.onPicture(ptsUs, pcAudio?.buffer?.takeIf { it.isPlaying }?.lastPlayedPtsUs)
        }

        override fun onVideoSize(width: Int, height: Int, wire: PcLinkWire) {
            activity.runOnUiThread {
                if (!isActive || pcClient?.ownsWire(wire) != true || width <= 0 || height <= 0) return@runOnUiThread
                pcVideoWidth = width
                pcVideoHeight = height
                applyRenderConfig()
            }
        }
    }

    /** A long press on the status line. False when there is no world-fixed desktop to re-centre. */
    private fun recenterFromOverlay(): Boolean {
        if (screen.presentation?.desktopView == null) return false
        recenterPcLink()
        setStatus(activity.getString(R.string.pclink_recentered), dim = false)
        uiHandler.postDelayed({
            if (isActive && link == PcLinkSession.Link.STREAMING) showStreamingStatus()
        }, 1200L)
        return true
    }

    /** What to do about a PC that is away. The reason itself is an exception's text: for the log. */
    private fun unreachable(reason: String): String {
        android.util.Log.i("XPlayer2", "PC Link: $reason")
        return activity.getString(R.string.pclink_paired_unreachable)
    }

    /** Transport can be healthy before the first picture (e.g. sound precedes the IDR). */
    private fun showStreamingStatus() {
        val ready = pcClient?.pictureReady == true
        setStatus(
            if (ready) streamingStatus() else activity.getString(R.string.pclink_connecting),
            dim = ready
        )
    }

    /** The status line while everything is fine: the PC, and that its picture lost the encryption. */
    private fun streamingStatus(): String =
        if (link != PcLinkSession.Link.STREAMING || pcClient?.mediaDowngraded != true) pcName
        else "$pcName — ${activity.getString(R.string.pclink_state_streaming_clear)}"

    /** What is wrong with the desktop, or null while all is well. */
    private var trouble: String? = null

    /**
     * The viewer in the glasses does not see the phone. When the connection goes, the last picture
     * stays, and without a word it looks as if the PC hung.
     */
    private val noteTick = object : Runnable {
        override fun run() {
            uiHandler.removeCallbacks(this)
            showLowSignal()
            if (!isActive) {
                screen.presentation?.showNote(null)
                return
            }
            screen.presentation?.showNote(
                trouble ?: if (isSilent) "$pcName — ${activity.getString(R.string.pclink_state_reconnecting)}" else null
            )
            uiHandler.postDelayed(this, NOTE_INTERVAL_MS)
        }
    }

    /** Connected, but nothing has come from the PC for a while. */
    private val isSilent: Boolean
        get() = link == PcLinkSession.Link.STREAMING && (pcClient?.silentMs ?: 0L) > PcLinkClient.SILENT_MS

    /** The PC sends less than full quality, because the link does not carry more. */
    private var lowSignal = false
        set(value) {
            field = value
            showLowSignal()
        }

    /** Only over a live picture: a link that is gone has its own words. */
    private fun showLowSignal() {
        val low = lowSignal && isActive && link == PcLinkSession.Link.STREAMING && trouble == null && !isSilent
        screen.presentation?.showLowSignal(low)
        // The player's own window shows the desktop only when the glasses are the one screen.
        overlay?.showLowSignal(low && screen.presentation == null)
    }

    /** The note on the glasses, for a presentation that has just come up. */
    fun refreshNote() = noteTick.run()

    private fun setStatus(text: String, dim: Boolean) {
        trouble = if (dim) null else text
        noteTick.run()
        overlay?.showStatus(text, dim)
    }

    /** The readout behind the status line. [first] after a pause: there is no rate to show yet. */
    private fun debugText(first: Boolean): String {
        if (first) pcStatsAtMs = 0L
        val client = pcClient
        val decoder = pcDecoder
        val now = SystemClock.elapsedRealtime()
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
        val config = pcConfig
        return buildString {
            append(config?.let { "${it.mime.removePrefix("video/")} ${it.width}x${it.height} ${it.stereo}" }
                ?: "no config")
            append("\nfps ").append("%.1f".format(pcStatsFps))
            append("  drop ").append(decoder?.droppedFrames ?: 0L)
            append("  frames ").append(frames)
            append("\nrate ").append("%.1f".format(pcStatsMbps)).append(if (client?.overUdp == true) " Mbps UDP" else " Mbps")
            append("  resync ").append(client?.resyncBytes?.get() ?: 0L).append(" B")
            append("\nlat +").append(pcLatencyUs / 1000L).append(" ms")
            append("  rtt ").append("%.1f".format((client?.lastRttUs ?: 0L) / 1000f)).append(" ms")
            appendAudioDebug(client)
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
    private fun StringBuilder.appendAudioDebug(client: PcLinkClient?) {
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
        avSkew.ms?.let { append("  skew ").append(it).append(" ms") }
    }

    private companion object {
        // Fallbacks only: the ports actually used are the ones the server advertised in its
        // discovery reply and carried on the intent (the spec forbids hardcoding them).
        const val DEFAULT_CONTROL_PORT = 48631
        const val DEFAULT_VIDEO_PORT = 48632
        const val NOTE_INTERVAL_MS = 1_000L

        // How long a client outlives its session so its farewell `set_audio` can leave. See
        // [disconnect].
        const val FAREWELL_MS = 300L
    }
}
