package com.teleteh.xplayer2.player

import android.animation.ValueAnimator
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.drawable.Drawable
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.GestureDetector
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.AnimationUtils
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.ViewFlipper
import androidx.activity.result.contract.ActivityResultContracts
import kotlin.math.abs
import androidx.activity.addCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.graphics.drawable.toDrawable
import androidx.core.graphics.toColorInt
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.util.UnstableApi
import com.google.android.material.button.MaterialButton
import com.teleteh.xplayer2.MainActivity
import com.teleteh.xplayer2.R
import com.teleteh.xplayer2.data.PosterStore
import com.teleteh.xplayer2.ui.sheet.ChoiceSheet
import com.teleteh.xplayer2.ui.util.DisplayUtils
import com.teleteh.xplayer2.ui.util.FilmPad
import com.teleteh.xplayer2.ui.util.SceneryDrawable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/**
 * Remote control activity for controlling video playback on external display.
 * This activity runs on the phone screen while PlayerActivity runs on glasses/external display.
 */
@androidx.annotation.OptIn(UnstableApi::class)
class RemoteControlActivity : AppCompatActivity(), PlayerRemote {

    override val screen: android.app.Activity get() = this

    private val failureDialog = PlaybackFailureDialog(this)

    override fun syncPlaybackFailure() {
        val player = PlayerLink.player
        if (player?.playbackFailure != null && !lockOverlay.isLocked) {
            dim.cancel()
            dim.wake()
        }
        failureDialog.update(player)
    }

    private lateinit var tvTitle: TextView
    private lateinit var tvPosition: TextView
    private lateinit var tvDuration: TextView
    private lateinit var seekBar: SeekBar
    private lateinit var btnPlayPause: ImageButton
    private lateinit var btnPrevious: ImageButton
    private lateinit var btnNext: ImageButton
    private lateinit var btnFormat: MaterialButton
    private var pocketHint: androidx.appcompat.app.AlertDialog? = null
    private lateinit var btnAudio: MaterialButton
    private lateinit var btnSubtitle: MaterialButton
    private lateinit var btnHeadLock: MaterialButton
    private lateinit var btnRecenter: MaterialButton
    private lateinit var btnPocket: MaterialButton
    /** The sheet that is up, if any: the player changes things under it. */
    private var sheet: ChoiceSheet? = null
    /** A screen too low for the three switches: they live on a sheet of their own. */
    private var switchesOnSheet = false
    private lateinit var lockOverlay: RemoteLockOverlay
    private var pocketLock: android.os.PowerManager.WakeLock? = null
    private var isResumedNow = false

    private fun isPocketModeEnabled(): Boolean =
        getSharedPreferences(POCKET_PREFS, MODE_PRIVATE).getBoolean(POCKET_KEY, false)

    /**
     * Pocket mode: while the remote is up, hold the same proximity lock the dialler holds during a
     * call. Cover the top of the phone — pocket, face down on a tray table — and its own screen
     * switches off and stops taking touches, while the phone itself stays awake and goes on
     * feeding the glasses.
     *
     * This is the nearest thing there is to "screen off, film on". The power button cannot be
     * used for it: that puts the whole phone to sleep, and the DisplayPort output the glasses
     * live on goes with it, which no app can prevent. Off by default, because a hand resting over
     * the sensor blanks the remote too.
     */
    private fun updatePocketLock() {
        val want = isResumedNow && isPocketModeEnabled()
        if (want) {
            if (pocketLock == null) {
                val pm = getSystemService(android.os.PowerManager::class.java)
                val level = android.os.PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK
                if (pm != null && pm.isWakeLockLevelSupported(level)) {
                    pocketLock = pm.newWakeLock(level, "xplayer2:pocket").apply { setReferenceCounted(false) }
                }
            }
            pocketLock?.let { if (!it.isHeld) it.acquire() }
        } else {
            pocketLock?.let { if (it.isHeld) it.release() }
        }
    }
    private lateinit var tvTouchFeedback: TextView
    private lateinit var remoteFlipper: ViewFlipper
    private lateinit var iconButtonsPage: android.widget.ImageView
    private lateinit var iconTouchpadPage: android.widget.ImageView

    private val handler = Handler(Looper.getMainLooper())
    private val updateRunnable = object : Runnable {
        override fun run() {
            updateProgress()
            // Refresh the title too: for online sources (VK/OK) it's resolved asynchronously
            // after extraction/metadata, so a one-shot title in onResume would stay "video-…".
            updateTitle()
            updateBackdrop()
            handler.postDelayed(this, 500)
        }
    }

    // Touchpad state — the eyes-free gesture surface at the top of the remote.
    private lateinit var gestureDetector: GestureDetector
    private var audioManager: AudioManager? = null
    private lateinit var haptics: RemoteHaptics
    private enum class SwipeAxis { NONE, HORIZONTAL, VERTICAL }
    private var swipeAxis = SwipeAxis.NONE
    private var volumeAccumPx = 0f
    private var feedbackFade: ValueAnimator? = null

    // Variable-speed seekbar scrubbing state — see setupSeekbarScrubbing().
    private lateinit var tvScrubInfo: TextView
    private var isScrubbing = false
    private var scrubProgress = 0f
    private var scrubSpeed = 1f
    private var lastScrubX = 0f
    private var lastLiveSeekMs = 0L
    private var scrubInfoFade: ValueAnimator? = null


    // The phone going black while the film is on the goggles — mechanics in [RemoteScreenDim],
    // policy here: only dim while something is actually playing.
    private lateinit var dim: RemoteScreenDim
    // Tracks play/pause transitions so we only act (arm/disarm the dim timer, wake the screen)
    // on a change, not on every 500 ms poll tick — see updatePlayPauseButton().
    private var lastKnownPlaying: Boolean? = null

    override fun attachBaseContext(newBase: android.content.Context) {
        // The remote is dark in either theme, so its icons, sliders and menus have to be too. Set
        // any later, this would build the screen twice.
        delegate.localNightMode = AppCompatDelegate.MODE_NIGHT_YES
        super.attachBaseContext(newBase)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PlayerLink.remoteUp(this)
        setContentView(R.layout.activity_remote_control)
        findViewById<com.teleteh.xplayer2.ui.fold.FoldRemoteLayout>(R.id.foldRemoteRoot).observe(this)
        // Keep the *device* awake for the whole session. The glasses are a DisplayPort output, so
        // if the phone times out and sleeps, the goggles go dark and the film waits. This stops
        // the OS screen-timeout while the remote is up; the phone can still dim to black (below)
        // and keep feeding the glasses. (Pressing the hardware power button still sleeps the whole
        // device — that's an OS limitation we can't override.)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        tvTitle = findViewById(R.id.tvTitle)
        tvPosition = findViewById(R.id.tvPosition)
        tvDuration = findViewById(R.id.tvDuration)
        seekBar = findViewById(R.id.seekBar)
        btnPlayPause = findViewById(R.id.btnPlayPause)
        btnFormat = findViewById(R.id.btnFormat)
        btnAudio = findViewById(R.id.btnAudio)
        findViewById<com.teleteh.xplayer2.ui.fold.RemoteActionRow>(R.id.rowSwitches).preferredSide =
            (16 * resources.displayMetrics.density).toInt()
        btnSubtitle = findViewById(R.id.btnSubtitle)
        btnHeadLock = findViewById(R.id.btnHeadLock)
        btnRecenter = findViewById(R.id.btnRecenter)
        findViewById<com.teleteh.xplayer2.ui.fold.TransportLayout>(R.id.transport).wordsUnder =
            findViewById(R.id.tvButtonPageHint)
        findViewById<View>(R.id.cardTransport).addOnLayoutChangeListener { _, _, top, _, bottom, _, _, _, _ ->
            val low = bottom - top < RECENTER_NEEDS_DP * resources.displayMetrics.density
            // Posted: a view must not change its size in the middle of a layout.
            if (low != btnRecenter.text.isEmpty()) btnRecenter.post { placeRecenter(low) }
        }
        btnPocket = findViewById(R.id.btnPocket)
        tvTouchFeedback = findViewById(R.id.tvTouchFeedback)
        tvScrubInfo = findViewById(R.id.tvScrubInfo)
        remoteFlipper = findViewById(R.id.remoteFlipper)
        iconButtonsPage = findViewById(R.id.iconButtonsPage)
        iconTouchpadPage = findViewById(R.id.iconTouchpadPage)

        audioManager = getSystemService(AudioManager::class.java)
        haptics = RemoteHaptics(this)
        setupTouchpad()
        setupButtonPageGestures()
        setupPageHandle()

        // Play/Pause
        btnPlayPause.setOnClickListener {
            hapticClick()
            PlayerLink.player?.togglePlayPause()
            updatePlayPauseButton()
        }

        // Rewind 10s
        findViewById<ImageButton>(R.id.btnRewind).setOnClickListener {
            hapticSeekBack()
            PlayerLink.player?.seekRelative(-10000)
        }

        // Forward 10s
        findViewById<ImageButton>(R.id.btnForward).setOnClickListener {
            hapticSeekForward()
            PlayerLink.player?.seekRelative(10000)
        }

        btnPrevious = findViewById(R.id.btnPrevious)
        btnPrevious.setOnClickListener {
            hapticClick()
            PlayerLink.player?.playPrevious()
        }
        btnNext = findViewById(R.id.btnNext)
        btnNext.setOnClickListener {
            hapticClick()
            PlayerLink.player?.playNext()
        }

        // SeekBar. This listener only matters for D-pad/TV key events now — finger input is fully
        // consumed by the scrubbing touch handler below, which sets progress with fromUser=false.
        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    PlayerLink.player?.seekTo(progress.toLong())
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                hapticClick()
            }
        })
        setupSeekbarScrubbing()

        btnFormat.setOnClickListener {
            hapticClick()
            showFormatSheet()
        }
        btnAudio.setOnClickListener {
            hapticTick()
            showAudioSheet()
        }
        // Subtitles are off by default, so this is the way to switch one on (and back off) while
        // the picture is on the goggles and the phone is the remote.
        btnSubtitle.setOnClickListener {
            hapticTick()
            showSubtitleSheet()
        }
        findViewById<MaterialButton>(R.id.btnPicture).setOnClickListener {
            hapticTick()
            showPictureSheet()
        }

        // World-fixed screen (3-DoF): pin the picture in the room, and put it back in front.
        btnHeadLock.setOnClickListener {
            hapticClick()
            cycleHeadLock()
        }
        btnRecenter.setOnClickListener {
            hapticClick()
            PlayerLink.player?.recenterHeadLock()
        }

        // Lock screen: black, touch-proof, glasses keep playing — see [RemoteLockOverlay].
        lockOverlay = RemoteLockOverlay(this, onHaptic = { hapticHeavy() }) {
            // Back to the lit remote; the idle dim takes over again from here.
            updateButtons()
            dim.schedule()
        }
        // Unlocking is a touch-and-hold, and every key is swallowed while locked: without a
        // touchscreen (a TV or box with a D-pad remote) the lock could never be undone.
        if (!hasTouchscreen()) {
            findViewById<MaterialButton>(R.id.btnLockScreen).visibility = View.GONE
        }
        findViewById<MaterialButton>(R.id.btnLockScreen).setOnClickListener {
            hapticHeavy()
            lockScreen()
        }

        // Pocket mode — see [updatePocketLock].
        btnPocket.setOnClickListener {
            hapticClick()
            togglePocketMode()
        }

        // On a low screen the touchpad and the controls keep their size, and the switches move to
        // a sheet. A large font needs more height for the same rows.
        val config = resources.configuration
        switchesOnSheet = config.screenHeightDp < 480 + 120 * maxOf(1f, config.fontScale)
        findViewById<View>(R.id.rowSwitches).visibility = if (switchesOnSheet) View.GONE else View.VISIBLE
        findViewById<MaterialButton>(R.id.btnMore).apply {
            visibility = if (switchesOnSheet) View.VISIBLE else View.GONE
            setOnClickListener {
                hapticTick()
                showMoreSheet()
            }
        }

        // Stop button - finish both activities
        findViewById<MaterialButton>(R.id.btnStop).setOnClickListener {
            hapticHeavy()
            // This one first: the film then is alone in its task and can take the task with it.
            finish()
            PlayerLink.player?.finishAndClose()
        }
        
        // Dimming exists so the phone doesn't glow at the user while the picture is on the
        // goggles — only a concern while video is actually playing. Paused, keep the remote lit:
        // the user is very likely looking at it to decide what to do next.
        dim = RemoteScreenDim(this, handler) {
            // Nor behind the explanation of the pocket mode: touches there do not reach this window.
            pocketHint?.isShowing != true && sheet == null &&
                PlayerLink.player?.isPlaying() == true
        }
        dim.attach()

        // Make D-pad / TV focus obvious on every button (the default highlight is too subtle).
        RemoteStyling.applyTvFocusHighlight(this)

        // Give D-pad navigation a definite starting point — without this, on a TV/box without a
        // touchscreen the first key press has nothing focused to react to.
        btnPlayPause.isFocusableInTouchMode = false
        btnPlayPause.isFocusable = true
        btnPlayPause.post { btnPlayPause.requestFocus() }

        // Back press: jump straight to MainActivity instead of revealing PlayerActivity behind us.
        // Without this, swipe-back from the remote pops the back stack to PlayerActivity, which
        // then redraws its full player UI on the phone even though the glasses still own the
        // video — confusing for users and looks like a second concurrent player.
        onBackPressedDispatcher.addCallback(this) {
            if (lockOverlay.isLocked) return@addCallback   // a back swipe in a pocket is not a wish
            val player = PlayerLink.player
            if (player?.openedFromList == true) {
                finish()
                player.finishAndClose()
                return@addCallback
            }
            // The library ends the film when it comes up, with the position saved.
            DisplayUtils.startOnPrimaryDisplay(
                this@RemoteControlActivity, PlayerActivity.libraryIntent(this@RemoteControlActivity)
            )
            finish()
        }
    }
    
    /**
     * The eyes-free control surface: while the picture is on the goggles, the user can't see the
     * phone, so precise button taps are hopeless. The touchpad turns the top half of the remote
     * into coarse gestures, each confirmed by a DISTINCT vibration so the hand knows what
     * happened without looking:
     *   tap            -> play/pause          (single click, instant)
     *   fling right    -> +10 s               (one tick)
     *   fling left     -> −10 s               (two ticks — direction is feelable)
     *   drag up/down   -> media volume        (light tick per step)
     *   long-press     -> flash OSD on glasses (heavy click)
     *
     * The touchpad only works while the screen is lit. After 5 s idle the screen slowly fades
     * (5 s) to true black; while dark, ANY touch anywhere just wakes it (and is consumed, so
     * nothing underneath can be mis-tapped) — see dispatchTouchEvent.
     */
    private fun setupTouchpad() {
        val touchpad = findViewById<View>(R.id.touchpad)
        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        val volumeStepPx = resources.displayMetrics.density * 48f  // ~one step per 48 dp of drag

        gestureDetector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean {
                swipeAxis = SwipeAxis.NONE
                volumeAccumPx = 0f
                return true
            }

            fun tapPlayPause() {
                val player = PlayerLink.player ?: return
                player.togglePlayPause()
                hapticClick()
                // togglePlayPause is synchronous on ExoPlayer, so the flipped state is readable
                // immediately — show what the tap DID, not what was before.
                showTouchFeedback(if (player.isPlaying()) "▶" else "⏸")
                updatePlayPauseButton()
            }

            override fun onSingleTapUp(e: MotionEvent): Boolean {
                tapPlayPause()
                return true
            }

            override fun onScroll(
                e1: MotionEvent?, e2: MotionEvent,
                distanceX: Float, distanceY: Float
            ): Boolean {
                val startX = e1?.x ?: return false
                val startY = e1.y
                // Lock the gesture to one axis once movement is unambiguous, so a sloppy
                // horizontal seek-swipe can't also nudge the volume.
                if (swipeAxis == SwipeAxis.NONE) {
                    val totalDx = abs(e2.x - startX)
                    val totalDy = abs(e2.y - startY)
                    if (totalDx > touchSlop * 2 || totalDy > touchSlop * 2) {
                        swipeAxis = if (totalDx > totalDy) SwipeAxis.HORIZONTAL else SwipeAxis.VERTICAL
                    }
                }
                if (swipeAxis == SwipeAxis.VERTICAL) {
                    // distanceY is positive when the finger moves UP -> volume up.
                    volumeAccumPx += distanceY
                    while (volumeAccumPx >= volumeStepPx) {
                        volumeAccumPx -= volumeStepPx
                        adjustVolume(up = true)
                    }
                    while (volumeAccumPx <= -volumeStepPx) {
                        volumeAccumPx += volumeStepPx
                        adjustVolume(up = false)
                    }
                }
                return true
            }

            override fun onFling(
                e1: MotionEvent?, e2: MotionEvent,
                velocityX: Float, velocityY: Float
            ): Boolean {
                if (swipeAxis != SwipeAxis.HORIZONTAL || abs(velocityX) < 600) return false
                val player = PlayerLink.player ?: return true
                if (velocityX > 0) {
                    player.seekRelative(10_000)
                    hapticSeekForward()
                    showTouchFeedback("⏩ +10s")
                } else {
                    player.seekRelative(-10_000)
                    hapticSeekBack()
                    showTouchFeedback("⏪ −10s")
                }
                return true
            }

            override fun onLongPress(e: MotionEvent) {
                hapticHeavy()
                val player = PlayerLink.player
                if (player?.isPcLinkActive() == true) {
                    // PC Link: long-press re-centers the world-fixed virtual desktop to wherever
                    // the head points right now (gyro yaw drifts over a long session).
                    PcLinkSession.recenter()
                    showTouchFeedback("⌖")
                    return
                }
                if (player?.isHeadLockEnabled() == true && player.isHeadLockTracking()) {
                    // Same eyes-free gesture as PC Link: bring the pinned screen back in front.
                    player.recenterHeadLock()
                    showTouchFeedback("⌖")
                    return
                }
                // Placeholder until the glasses OSD menu lands: long-press just flashes the
                // transport OSD in the goggles so the user can check position without acting.
                player?.flashGlassesOsd()
                showTouchFeedback("ⓘ")
            }
        })

        touchpad.setOnTouchListener { v, ev ->
            if (ev.actionMasked == MotionEvent.ACTION_UP) v.performClick()
            gestureDetector.onTouchEvent(ev)
            true
        }
    }

    /**
     * The button page has plenty of dead space around/between the three transport buttons, so it
     * gets the same YouTube-style shortcuts as the touchpad, minus volume (that stays touchpad-
     * only): tap empty space = play/pause, swipe or double-tap left/right = ±10 s. This overlay
     * sits BEHIND the buttons in z-order (added first in the XML), so a touch that lands on an
     * actual button is consumed by the button itself and never reaches here — only touches that
     * miss every button fall through to this layer.
     *
     * Unlike the touchpad (which has no double-tap, so a single tap can fire instantly via
     * onSingleTapUp), play/pause here waits for onSingleTapConfirmed — the ~300 ms double-tap
     * timeout — so a double-tap-to-seek doesn't also toggle playback. Same trade-off YouTube's
     * own app makes.
     *
     * Double-tap only seeks in the outer thirds of the area, like YouTube's own gesture zones —
     * the middle third is a dead zone so a double-tap near the play/pause button can't also seek.
     * Feedback lives ABOVE the buttons (not behind/under them) so it's never obscured.
     */
    private fun setupButtonPageGestures() {
        val area = findViewById<View>(R.id.buttonPageGestureArea)
        val tvFeedback = findViewById<TextView>(R.id.tvButtonPageFeedback)

        fun seek(forward: Boolean) {
            val player = PlayerLink.player ?: return
            if (forward) {
                player.seekRelative(10_000)
                hapticSeekForward()
                showFeedback(tvFeedback, "⏩ +10s")
            } else {
                player.seekRelative(-10_000)
                hapticSeekBack()
                showFeedback(tvFeedback, "⏪ −10s")
            }
        }

        val detector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true

            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                val player = PlayerLink.player ?: return true
                player.togglePlayPause()
                hapticClick()
                showFeedback(tvFeedback, if (player.isPlaying()) "▶" else "⏸")
                updatePlayPauseButton()
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                val w = area.width
                if (e.x < w / 3f) seek(forward = false)
                else if (e.x > w * 2f / 3f) seek(forward = true)
                return true
            }

            override fun onFling(
                e1: MotionEvent?, e2: MotionEvent,
                velocityX: Float, velocityY: Float
            ): Boolean {
                val startX = e1?.x ?: return false
                val startY = e1.y
                if (abs(velocityX) < 600 || abs(e2.x - startX) < abs(e2.y - startY)) return false
                seek(forward = velocityX > 0)
                return true
            }
        })

        area.setOnTouchListener { v, ev ->
            if (ev.actionMasked == MotionEvent.ACTION_UP) v.performClick()
            detector.onTouchEvent(ev)
            true
        }
    }

    /**
     * Variable-speed scrubbing (the Apple scrubber, adapted): dragging along the bar maps 1:1
     * like a stock SeekBar, but sliding the finger UP away from the bar mid-drag shifts to 25%
     * and then 5% speed. A stock linear seekbar is ~20 s per dp on a 2-hour film — physically
     * incapable of precision; at 5% the same finger travel is ~1 s per dp. A readout above the
     * bar shows the target timecode (and current speed) the whole time, since the thumb itself
     * is under the finger.
     *
     * Touch is consumed entirely here; the OnSeekBarChangeListener path still handles D-pad/TV
     * key events (those never hit onTouch). The player follows the drag live (throttled) so the
     * user sees the picture move on the glasses while hunting for a scene.
     */
    private fun setupSeekbarScrubbing() {
        val density = resources.displayMetrics.density
        seekBar.setOnTouchListener { v, ev ->
            val sb = v as SeekBar
            val max = sb.max
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (max <= 0) return@setOnTouchListener true
                    isScrubbing = true
                    // No parent may take the vertical part of the slow-down gesture for itself.
                    sb.parent.requestDisallowInterceptTouchEvent(true)
                    val track = (sb.width - sb.paddingLeft - sb.paddingRight).coerceAtLeast(1)
                    val frac = ((ev.x - sb.paddingLeft) / track).coerceIn(0f, 1f)
                    scrubProgress = frac * max
                    scrubSpeed = 1f
                    lastScrubX = ev.x
                    sb.progress = scrubProgress.toInt()
                    hapticTick()
                    updateScrubInfo()
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!isScrubbing || max <= 0) return@setOnTouchListener true
                    val track = (sb.width - sb.paddingLeft - sb.paddingRight).coerceAtLeast(1)
                    // ev.y is relative to the seekbar; above it is negative. Distance above the
                    // bar picks the speed tier.
                    val dyDp = -ev.y / density
                    val newSpeed = when {
                        dyDp > 120 -> 0.05f
                        dyDp > 48 -> 0.25f
                        else -> 1f
                    }
                    if (newSpeed != scrubSpeed) {
                        scrubSpeed = newSpeed
                        hapticTick() // feel the gear change without looking
                    }
                    scrubProgress = (scrubProgress + (ev.x - lastScrubX) / track * max * scrubSpeed)
                        .coerceIn(0f, max.toFloat())
                    lastScrubX = ev.x
                    sb.progress = scrubProgress.toInt()
                    updateScrubInfo()
                    // Live-follow so the scene is visible on the glasses while hunting, but
                    // throttled — every MOVE event would flood ExoPlayer with seeks.
                    val now = android.os.SystemClock.uptimeMillis()
                    if (now - lastLiveSeekMs > 250) {
                        lastLiveSeekMs = now
                        PlayerLink.player?.seekTo(scrubProgress.toLong())
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (isScrubbing) {
                        isScrubbing = false
                        if (ev.actionMasked == MotionEvent.ACTION_UP) {
                            PlayerLink.player?.seekTo(scrubProgress.toLong())
                            hapticClick()
                        }
                        hideScrubInfo()
                        v.performClick()
                    }
                }
            }
            true
        }
    }

    private fun updateScrubInfo() {
        scrubInfoFade?.cancel()
        tvScrubInfo.alpha = 1f
        // Numeric-only readout — nothing to localize. Speed shown as a percent when slowed.
        tvScrubInfo.text = formatTime(scrubProgress.toLong()) +
            if (scrubSpeed < 1f) "  ·  ${(scrubSpeed * 100).toInt()}%" else ""
    }

    private fun hideScrubInfo() {
        scrubInfoFade?.cancel()
        scrubInfoFade = ValueAnimator.ofFloat(tvScrubInfo.alpha, 0f).apply {
            startDelay = 400
            duration = 300
            addUpdateListener { tvScrubInfo.alpha = it.animatedValue as Float }
            start()
        }
    }

    /**
     * The block above the seekbar shows one of two pages — button transport (default, page 0,
     * works with a D-pad on a TV box with no touch at all) or the touchpad (page 1, eyes-free,
     * phone-only). Only this block slides; nothing else on the remote moves. Switching is a plain
     * tap on the handle below the block (a fling/swipe gesture there used to ALSO trigger the
     * forced performClick() on ACTION_UP, double-toggling and flipping straight back — looked
     * like a glitch). Never a gesture over the pages themselves either way — the touchpad's own
     * swipes already mean seek/volume.
     */
    private fun setupPageHandle() {
        val handle = findViewById<View>(R.id.pageHandle)
        updatePageIcons()
        handle.setOnClickListener { switchPage() }
    }

    private fun switchPage() {
        val goingToTouchpad = remoteFlipper.displayedChild == 0
        remoteFlipper.inAnimation = AnimationUtils.loadAnimation(
            this, if (goingToTouchpad) R.anim.slide_in_from_right else R.anim.slide_in_from_left
        )
        remoteFlipper.outAnimation = AnimationUtils.loadAnimation(
            this, if (goingToTouchpad) R.anim.slide_out_to_left else R.anim.slide_out_to_right
        )
        remoteFlipper.displayedChild = if (goingToTouchpad) 1 else 0
        hapticTick()
        updatePageIcons()
    }

    private fun updatePageIcons() {
        val onTouchpad = remoteFlipper.displayedChild == 1
        val activeColor = themeColor(androidx.appcompat.R.attr.colorPrimary)
        // rc_outline is a near-black card-stroke colour — invisible here. rc_secondary is the
        // muted-but-legible grey used for secondary text, reads correctly as "inactive".
        val inactiveColor = getColor(R.color.rc_secondary)
        iconButtonsPage.imageTintList = ColorStateList.valueOf(if (onTouchpad) inactiveColor else activeColor)
        iconTouchpadPage.imageTintList = ColorStateList.valueOf(if (onTouchpad) activeColor else inactiveColor)
    }

    private fun adjustVolume(up: Boolean) {
        val am = audioManager ?: return
        am.adjustStreamVolume(
            AudioManager.STREAM_MUSIC,
            if (up) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER,
            0 // no system volume UI — our own feedback text + haptic tick instead
        )
        hapticTick()
        val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        showTouchFeedback((if (up) "🔊 " else "🔉 ") + (cur * 100 / max) + "%")
    }

    /** Big center text on the touchpad showing the last action, fading out on its own. */
    private fun showTouchFeedback(text: String) = showFeedback(tvTouchFeedback, text)

    /** Same feedback flash, generalized so the button page's own gesture layer can use it too. */
    private fun showFeedback(tv: TextView, text: String) {
        feedbackFade?.cancel()
        tv.text = text
        tv.alpha = 1f
        feedbackFade = ValueAnimator.ofFloat(1f, 0f).apply {
            startDelay = 500
            duration = 500
            addUpdateListener { tv.alpha = it.animatedValue as Float }
            start()
        }
    }

    // --- Haptic vocabulary (shared with the PC Link remote — see [RemoteHaptics]) --------------
    private fun hapticClick() = haptics.click()
    private fun hapticTick() = haptics.tick()
    private fun hapticHeavy() = haptics.heavy()
    private fun hapticSeekForward() = haptics.seekForward()
    private fun hapticSeekBack() = haptics.seekBack()

    override fun dispatchTouchEvent(ev: MotionEvent?): Boolean {
        if (ev == null) return super.dispatchTouchEvent(ev)
        // Locked: nothing reaches the remote; only the hold on the lock itself does anything.
        if (lockOverlay.isLocked) return lockOverlay.onTouch(ev)
        if (dim.isDimmed) {
            // Dark (or fading) screen: any touch just wakes it, and is consumed — nothing ever
            // reaches the controls underneath, so a blind grab of the phone can't mis-tap
            // anything. All actual control happens on the lit remote.
            if (ev.action == MotionEvent.ACTION_DOWN) {
                hapticTick() // confirm the wake landed even before the eyes find the screen
                dim.wake()
            }
            return true
        }
        if (ev.action == MotionEvent.ACTION_DOWN) {
            // Reset dim timer on any interaction while lit
            dim.schedule()
        }
        return super.dispatchTouchEvent(ev)
    }

    /** Volume and the buttons of a headset: found by feel, so nobody presses them to light the screen. */
    private fun worksBlind(keyCode: Int): Boolean = when (keyCode) {
        KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE,
        KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_HEADSETHOOK,
        KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE -> true
        else -> false
    }

    /** A game controller works the film as it does on the phone's own screen, and leaves a dark phone dark. */
    private val filmPad = FilmPad(object : FilmPad.Film {
        override fun playOrPause() {
            PlayerLink.player?.togglePlayPause()
            updatePlayPauseButton()
        }

        override fun wind(way: Int) {
            PlayerLink.player?.seekRelative(way * FilmPad.STEP_MS)
        }

        override fun leave() = onBackPressedDispatcher.onBackPressed()
    })

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) filmPad.rest()
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean =
        filmPad.on(event) || super.dispatchGenericMotionEvent(event)

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (filmPad.on(event)) return true
        // D-pad / remote-key equivalent of the touch handler above: keep the dim timer from
        // firing while the user is navigating, and wake on the first key when already dimmed.
        // Without this, on a TV/box (no touchscreen) the screen dims after 5 s and navigation
        // appears frozen.
        if (lockOverlay.isLocked) {
            // Volume still works from the pocket; everything else waits for the unlock.
            return if (worksBlind(event.keyCode)) super.dispatchKeyEvent(event) else true
        }
        // These need no lit screen, and the first press must not be lost on waking it.
        if (dim.isDimmed && worksBlind(event.keyCode)) return super.dispatchKeyEvent(event)
        if (event.action == KeyEvent.ACTION_DOWN) {
            if (dim.isDimmed) {
                dim.wake()
                return true
            }
            dim.schedule()
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onResume() {
        super.onResume()
        // Check if PlayerActivity is still running
        if (PlayerLink.player == null) {
            finish()
            return
        }
        updateTitle()
        updateBackdrop()
        updateButtons()
        updateProgress()
        handler.post(updateRunnable)
        failureDialog.resume(PlayerLink.player)
        PlayerLink.player?.onRemoteResumed()
        // Start dim timer — unless the lock screen is up, which is its own kind of dark and must
        // not be woken by the dim's any-touch rule.
        if (lockOverlay.isLocked) lockOverlay.reapply() else dim.schedule()
        isResumedNow = true
        updatePocketLock()
    }

    override fun onPause() {
        failureDialog.pause()
        super.onPause()
        filmPad.rest()
        isResumedNow = false
        updatePocketLock()
        handler.removeCallbacks(updateRunnable)
        // A hold in progress must not finish (and unlock) on a paused window.
        lockOverlay.onPause()
        // Hands the window back lit, with the system bars visible.
        dim.onPause()
    }

    override fun onDestroy() {
        super.onDestroy()
        pocketHint?.run { setOnDismissListener(null); dismiss() }
        sheet?.run { setOnDismissListener(null); dismiss() }
        PlayerLink.remoteGone(this)
    }

    /** Refresh the control labels/states from the player. Called by PlayerActivity when the
     *  render mode changes (e.g. stereo auto-detected after the remote already drew its buttons),
     *  so the SBS button doesn't keep showing a stale "2D". */
    override fun syncControls() {
        if (PlayerLink.player == null) return
        updateButtons()
        sheet?.refresh()
    }

    /** Another film: what a sheet lists belongs to the old one. */
    override fun closeSheet() {
        sheet?.dismiss()
    }

    /** Push-path from the player's onIsPlayingChanged: refresh the transport UI immediately
     *  instead of waiting out the 500 ms poll (which read as lag after every remote tap). */
    override fun onTransportChanged() {
        if (PlayerLink.player == null) return
        updateProgress()
    }

    companion object {
        /** A transport card this high has room for the named "Re-center" above its buttons. */
        private const val RECENTER_NEEDS_DP = 232
        private const val SHEET_IDLE_MS = 10_000L
        private const val BACKDROP_FADE_MS = 500L
        private const val POCKET_PREFS = "remote"
        private const val POCKET_KEY = "pocket_mode"
        private const val POCKET_EXPLAINED_KEY = "explained"
    }

    // Back press handled by default - just finishes this activity without affecting PlayerActivity

    private fun updateTitle() {
        val title = PlayerLink.player?.getCurrentTitle() ?: "No video"
        tvTitle.text = title
    }

    /** What the backdrop was last loaded for: the film and the state of the stored pictures. */
    private var backdropFor: Pair<String?, Int>? = null
    private var backdropLoad: Job? = null

    /**
     * Puts the film's picture behind the touchpad: its poster or a frame of it ([PosterStore]), and
     * until there is one the drawn scene. Looked at twice a second, loaded only on a change.
     */
    private fun updateBackdrop() {
        val wanted = PlayerLink.player?.pictureKey() to PosterStore.revision.value
        if (wanted == backdropFor) return
        val sameFilm = backdropFor?.first == wanted.first
        backdropFor = wanted
        backdropLoad?.cancel()
        val key = wanted.first ?: return showBackdrop(null)
        // Another film: the old picture goes at once, not when the new one has been read.
        if (!sameFilm) showBackdrop(SceneryDrawable(key))
        val app = applicationContext
        backdropLoad = lifecycleScope.launch {
            val bitmap = withContext(Dispatchers.IO) { PosterStore.find(app, key)?.let { PosterStore.load(it) } }
            if (bitmap != null) showBackdrop(bitmap.toDrawable(resources))
        }
    }

    private fun showBackdrop(picture: Drawable?) {
        val image = findViewById<ImageView>(R.id.ivBackdrop)
        val before = findViewById<ImageView>(R.id.ivBackdropBefore)
        val shown = image.drawable
        image.animate().cancel()
        image.alpha = 1f
        image.setImageDrawable(picture)
        if (picture != null && shown != null) {
            // The frame or the poster comes in softly over what was there.
            before.setImageDrawable(shown)
            before.visibility = View.VISIBLE
            image.alpha = 0f
            image.animate().alpha(1f).setDuration(BACKDROP_FADE_MS).withEndAction { clearBackdropBefore() }.start()
        } else {
            clearBackdropBefore()
        }
        image.visibility = if (picture != null) View.VISIBLE else View.GONE
        findViewById<View>(R.id.backdropScrim).visibility = image.visibility
        // Over a picture the gesture hints need more contrast than on the plain card.
        val hint = if (picture != null) 0.95f else 0.65f
        findViewById<View>(R.id.tvButtonPageHint).alpha = hint
        findViewById<View>(R.id.tvTouchHint).alpha = hint
    }

    private fun clearBackdropBefore() {
        findViewById<ImageView>(R.id.ivBackdropBefore).run {
            setImageDrawable(null)
            visibility = View.GONE
        }
    }

    private fun updateProgress() {
        val player = PlayerLink.player
        if (player == null) {
            finish()
            return
        }
        
        val position = player.getCurrentPosition()
        val duration = player.getDuration()

        tvPosition.text = formatTime(position)
        tvDuration.text = formatTime(duration)

        // While the user is scrubbing, the thumb belongs to their finger — the 500 ms poll (and
        // push updates) must not yank it back to the player's current position mid-drag.
        if (duration > 0 && !isScrubbing) {
            seekBar.max = duration.toInt()
            seekBar.progress = position.toInt()
        }

        updatePlayPauseButton()
    }

    /** Both stand while the film has neighbours; the one that leads nowhere is dimmed. */
    private fun updateQueueButtons() {
        val player = PlayerLink.player ?: return
        val previous = player.canPlayPrevious()
        val next = player.canPlayNext()
        // While the next film loads its folder is not read yet: the buttons keep their places.
        if (!previous && !next && player.getDuration() <= 0L) return
        val visibility = if (previous || next) View.VISIBLE else View.GONE
        for ((button, can) in listOf(btnPrevious to previous, btnNext to next)) {
            button.visibility = visibility
            button.isEnabled = can
            button.alpha = if (can) 1f else 0.38f
        }
    }

    private fun updatePlayPauseButton() {
        updateQueueButtons()
        val isPlaying = PlayerLink.player?.isPlaying() ?: false
        btnPlayPause.setImageResource(
            if (isPlaying) R.drawable.ic_pause_24
            else R.drawable.ic_play_24
        )
        // React only on a play<->pause transition (this runs every 500 ms poll tick too, and
        // scheduleDim() would just keep resetting its own timer otherwise). Pausing wakes the
        // screen immediately and disarms the timer; resuming re-arms it.
        if (lastKnownPlaying != isPlaying) {
            lastKnownPlaying = isPlaying
            // Under the lock screen the dim stays out of it: a dim that fired there would leave
            // its own black overlay up, over a lit backlight, after the unlock.
            if (lockOverlay.isLocked) {
                // nothing to arm; unlocking re-arms the dim
            } else if (isPlaying) {
                dim.schedule()
            } else {
                dim.cancel()
                dim.wake()
            }
        }
    }

    private fun updateButtons() {
        val player = PlayerLink.player ?: return

        var format = player.getStereoModeLabel()
        if (player.isLazy3dEnabled()) {
            format += ", " + getString(R.string.remote_depth, player.lazy3dStrength())
        }
        val glasses = player.glassesModeLabel()
        btnFormat.text = if (glasses != null) twoLines(format, getString(R.string.remote_glasses, glasses)) else format

        val boost = player.selectedVolumeBoost()
        btnAudio.text = if (boost > 0) {
            "${getString(R.string.remote_sound)} ${player.getVolumeBoostShortLabel()}"
        } else {
            getString(R.string.remote_sound)
        }
        // Stays in place and stays clickable without subtitles: the sheet says that there are none.
        val subtitles = player.getSubtitleTracks().size > 1
        btnSubtitle.alpha = if (subtitles) 1f else 0.45f

        // World-fixed screen. Re-centre only means something while it is on.
        val headLock = player.isHeadLockEnabled()
        btnHeadLock.text = headLockLabel(player)
        btnHeadLock.contentDescription = headLockDescription(player)
        btnHeadLock.isChecked = headLock
        RemoteStyling.applyQuietToggle(btnHeadLock, headLock)
        btnRecenter.visibility = if (headLock) View.VISIBLE else View.GONE
        val pocket = isPocketModeEnabled()
        btnPocket.isChecked = pocket
        RemoteStyling.applyQuietToggle(btnPocket, pocket)
        RemoteStyling.applyQuietToggle(findViewById(R.id.btnLockScreen), false)
    }

    /**
     * In a low window the named "Re-center" at the top of the card would lie on the transport
     * buttons: there it is only its icon, down beside the page handle.
     */
    private fun placeRecenter(low: Boolean) {
        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        btnRecenter.text = if (low) "" else getString(R.string.remote_recenter)
        btnRecenter.contentDescription = getString(R.string.remote_recenter)
        btnRecenter.iconPadding = if (low) 0 else dp(8)
        btnRecenter.minWidth = dp(48)
        btnRecenter.minimumWidth = dp(48)
        val params = btnRecenter.layoutParams as android.widget.FrameLayout.LayoutParams
        params.gravity = android.view.Gravity.END or
            if (low) android.view.Gravity.BOTTOM else android.view.Gravity.TOP
        params.setMargins(dp(10), dp(10), dp(10), dp(if (low) 2 else 10))
        btnRecenter.layoutParams = params
    }

    private fun headLockLabel(player: PlayerControls): String = getString(
        when (player.headLockMode()) {
            PlayerControls.HEAD_LOCK_PINNED -> R.string.remote_head_lock_pinned
            PlayerControls.HEAD_LOCK_FOLLOW -> R.string.remote_head_lock_follow
            else -> R.string.remote_3dof
        }
    )

    /** "3DoF", and how the screen is held while it is on. */
    private fun headLockDescription(player: PlayerControls): String {
        val name = getString(R.string.remote_3dof)
        return if (player.isHeadLockEnabled()) "$name: ${headLockLabel(player)}" else name
    }

    private fun cycleHeadLock() {
        PlayerLink.player?.cycleHeadLockMode()
        updateButtons()
    }

    private fun hasTouchscreen(): Boolean =
        com.teleteh.xplayer2.ui.util.TvFocus.hasTouchscreen(this)

    private fun lockScreen() {
        dim.cancel()
        lockOverlay.lock()
    }

    private fun togglePocketMode() {
        val on = !isPocketModeEnabled()
        getSharedPreferences(POCKET_PREFS, MODE_PRIVATE).edit().putBoolean(POCKET_KEY, on).apply()
        updatePocketLock()
        updateButtons()
        // A toast shows two lines, and this is four. Once is enough.
        val prefs = getSharedPreferences(POCKET_PREFS, MODE_PRIVATE)
        if (on && !prefs.getBoolean(POCKET_EXPLAINED_KEY, false)) {
            pocketHint = com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                .setTitle(R.string.remote_pocket_mode)
                .setIcon(R.drawable.ic_pocket_24)
                .setMessage(R.string.remote_pocket_hint)
                .setPositiveButton(android.R.string.ok) { _, _ ->
                    prefs.edit().putBoolean(POCKET_EXPLAINED_KEY, true).apply()
                }
                .setOnDismissListener { pocketHint = null; dim.schedule() }
                .show()
            dim.cancel() // not while it is being read
        }
    }

    // The look is shared with the PC Link remote — see [RemoteStyling].
    private fun themeColor(attr: Int): Int = RemoteStyling.themeColor(this, attr)

    private fun formatTime(ms: Long): String {
        val totalSec = TimeUnit.MILLISECONDS.toSeconds(ms)
        val h = totalSec / 3600
        val m = (totalSec % 3600) / 60
        val s = totalSec % 60
        return if (h > 0) String.format("%d:%02d:%02d", h, m, s)
        else String.format("%d:%02d", m, s)
    }
    
    /** The second line is the quieter one. */
    private fun twoLines(first: String, second: String) = android.text.SpannableString("$first\n$second").apply {
        val from = first.length + 1
        val flags = android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        setSpan(android.text.style.RelativeSizeSpan(0.87f), from, length, flags)
        setSpan(
            android.text.style.ForegroundColorSpan(
                androidx.core.content.ContextCompat.getColor(this@RemoteControlActivity, R.color.rc_secondary)
            ),
            from, length, flags
        )
    }

    /** One sheet at a time; its content follows the player until it leaves. */
    private fun showSheet(title: Int, content: ChoiceSheet.(PlayerControls) -> Unit) {
        if (PlayerLink.player == null || sheet != null) return
        val opened = ChoiceSheet(this, getString(title))
        opened.content {
            // Asked again on every rebuild: the film can be another one by now.
            PlayerLink.player?.let { content(it) }
        }
        opened.setOnDismissListener {
            sheet = null
            updateButtons()
            // The dim stood still while the sheet was up: touches there do not reach this window.
            // Not while the remote is in the background: it would come back black. Resuming arms it.
            if (isResumedNow && !lockOverlay.isLocked) dim.schedule()
        }
        // Touches on a sheet do not reach this window: it leaves by itself, then the screen dims.
        opened.leaveWhenIdle(SHEET_IDLE_MS) { PlayerLink.player?.isPlaying() == true }
        sheet = opened
        dim.cancel()
        opened.show()
    }

    /** What the film is, and what the glasses are asked to show. */
    private fun showFormatSheet() = showSheet(R.string.remote_format_title) { player ->
        // What belongs to one format only stands above the formats. The sheet stands on the
        // bottom edge: a row below them would push them up from under the finger.
        if (player.isOuSbsMode()) {
            addToggle(getString(R.string.remote_shift), player.isShiftEnabled()) {
                hapticClick()
                player.toggleShift()
            }
        }
        if (player.isLazy3dEnabled()) {
            val depth = player.lazy3dStrength()
            addStepper(
                getString(R.string.remote_depth, depth),
                getString(R.string.remote_depth_less), getString(R.string.remote_depth_more),
                depth > Lazy3dStrength.MIN, depth < Lazy3dStrength.MAX
            ) {
                hapticTick()
                player.stepLazy3dStrength(it)
                updateButtons()
            }
        }
        addOptions(player.stereoChoiceLabels(this@RemoteControlActivity), player.selectedStereoChoice()) {
            hapticClick()
            player.chooseStereo(this@RemoteControlActivity, it)
            updateButtons()
        }
        val glasses = player.glassesModeLabel() ?: return@showSheet
        addSection(getString(R.string.glasses_mode_title))
        addGlassesModes(player, this@RemoteControlActivity, glasses) { hapticClick() }
    }

    private fun showAudioSheet() {
        val shown = SoundSheetRows()
        showSheet(R.string.dialog_audio_track_title) { player -> addSound(player, shown) }
    }

    private fun ChoiceSheet.addSound(player: PlayerControls, shown: SoundSheetRows) {
        val (tracks, checked) = shown.tracks(player.getAudioTracks(), player.getSelectedAudioTrackIndex())
        tracks.forEachIndexed { i, (label, _) ->
            addChoice(label, i == checked) {
                hapticClick()
                // By its name: the list may be older than the player's.
                player.getAudioTracks().firstOrNull { it.first == label }
                    ?.let { player.selectAudioTrack(it.second) }
            }
        }
        // Lifts a quiet source.
        addSection(getString(R.string.remote_boost))
        addOptions(player.volumeBoostLabels(), player.selectedVolumeBoost()) {
            hapticClick()
            player.selectVolumeBoost(it)
            updateButtons()
        }
        // Only for a surround film that is made stereo here; the choice is kept meanwhile.
        val subwoofer = shown.subwoofer(player.canAddSubwoofer())
        if (subwoofer.shown) {
            addGroup()
            addToggle(
                getString(R.string.subwoofer), player.isSubwooferEnabled(), enabled = subwoofer.active
            ) {
                hapticClick()
                player.setSubwooferEnabled(!player.isSubwooferEnabled())
            }
        }
    }

    private fun showSubtitleSheet() = showSheet(R.string.select_subtitle) { player ->
        val tracks = player.getSubtitleTracks()
        // The list always has "Off"; alone it offers nothing to choose.
        if (tracks.size <= 1) {
            addNote(getString(R.string.subtitle_none))
        } else {
            val selected = player.getSelectedSubtitleTrackIndex()
            val checked = tracks.indexOfFirst { it.second == selected }.coerceAtLeast(0)
            tracks.forEachIndexed { i, (label, trackIndex) ->
                addChoice(label, i == checked) {
                    hapticClick()
                    player.selectSubtitleTrack(trackIndex)
                }
            }
        }
        if (player.canOpenSubtitles()) {
            addGroup()
            addAction(getString(R.string.subtitle_open_file), key = "file") {
                hapticClick()
                sheet?.dismiss()
                pickSubtitles()
                getString(R.string.subtitle_open_file)
            }
        }
    }

    private val subtitlePicker =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { file ->
            PlayerLink.player?.addSubtitleFile(file)
        }

    private fun pickSubtitles() {
        PlayerLink.player?.pickingSubtitles()
        try {
            // Android knows no type for most of these files: all are offered, and the content decides.
            subtitlePicker.launch(arrayOf("*/*"))
        } catch (_: android.content.ActivityNotFoundException) {
            PlayerLink.player?.addSubtitleFile(null)
            com.teleteh.xplayer2.ui.util.AppNotice.show(this, R.string.subtitle_open_failed, android.widget.Toast.LENGTH_LONG)
        }
    }

    /** How the picture is shown: proportions, stream quality, and the screen pinned in the room. */
    private fun showPictureSheet() = showSheet(R.string.remote_picture) { player ->
        addSection(getString(R.string.remote_aspect))
        addOptions(player.resizeModeLabels(), player.getResizeMode()) {
            hapticClick()
            player.setResizeMode(it)
        }
        if (player.isHeadLockEnabled()) {
            addSection(getString(R.string.remote_screen_3dof))
            addStepper(
                getString(R.string.remote_screen_size, Math.round(player.headLockScale() * 100f)),
                getString(R.string.remote_screen_smaller), getString(R.string.remote_screen_larger),
                canLess = true, canMore = true
            ) {
                hapticTick()
                player.stepHeadLockScale(it)
            }
            addToggle(getString(R.string.remote_curved), player.isCurvedScreenEnabled()) {
                hapticClick()
                player.toggleCurvedScreen()
            }
            addToggle(getString(R.string.remote_tilt_lock), player.isTiltLockEnabled()) {
                hapticClick()
                player.toggleTiltLock()
            }
        }
        // Only sources with several qualities.
        if (player.hasMultipleQualities()) {
            addSection(getString(R.string.quality))
            val current = player.getSelectedQualityIndex()
            player.getQualityVariants().forEachIndexed { i, label ->
                addChoice(label, i == current) {
                    hapticClick()
                    player.selectQuality(i)
                }
            }
        }
    }

    /** The three switches, when the screen has no room for them. */
    private fun showMoreSheet() = showSheet(R.string.remote_more) { player ->
        addToggle(headLockDescription(player), player.isHeadLockEnabled(), key = "3dof", icon = R.drawable.ic_head) {
            hapticClick()
            cycleHeadLock()
        }
        addToggle(getString(R.string.remote_pocket_mode), isPocketModeEnabled(), icon = R.drawable.ic_pocket_24) {
            hapticClick()
            togglePocketMode()
        }
        if (hasTouchscreen()) addAction(getString(R.string.remote_lock_screen), R.drawable.ic_lock_24) {
            hapticHeavy()
            sheet?.dismiss()
            lockScreen()
            getString(R.string.remote_lock_screen)
        }
    }
}
