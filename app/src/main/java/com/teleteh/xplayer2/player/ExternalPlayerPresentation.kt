package com.teleteh.xplayer2.player

import android.app.Presentation
import android.content.Context
import android.content.res.Configuration
import android.graphics.Point
import android.os.Bundle
import android.util.DisplayMetrics
import android.view.ContextThemeWrapper
import android.view.Display
import android.view.LayoutInflater
import android.view.Surface
import android.os.Build
import android.view.InputEvent
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import androidx.media3.ui.SubtitleView
import com.teleteh.xplayer2.R

@UnstableApi
class ExternalPlayerPresentation(
    context: Context,
    display: Display,
    /**
     * PC Link world-fixed mode: host a [VirtualDesktopGlView] (head-tracked virtual monitor)
     * instead of the [OuToSbsGlView] the file player uses. Fixed for the lifetime of the
     * presentation — PlayerActivity recreates the presentation when the mode changes.
     */
    val isWorldFixedDesktop: Boolean = false,
    /**
     * Whether an ExoPlayer will be attached to the [PlayerView] in this presentation.
     *
     * False for PC Link, which decodes into a surface itself and has no player at all. It has to
     * be asked separately from [isWorldFixedDesktop]: a PlayerView with no player shutters opaque
     * black over the GL view beneath it, and when PC Link stopped using the world-fixed renderer
     * it landed in the branch that leaves the PlayerView up — a black panel and a stream going
     * nowhere visible.
     */
    private val hostsExoPlayer: Boolean = true,
    private val surfaceListener: (Surface?) -> Unit
) : Presentation(context, display) {

    private var glView: OuToSbsGlView? = null
    private var playerView: VideoPlayerView? = null
    private var desktopGlView: VirtualDesktopGlView? = null

    /**
     * The GL view that actually renders video on the external display. PlayerActivity routes
     * all render-state (SBS / source-layout / resize / parallax / depth) to this view when a
     * presentation is active, because the decoded frames go to *its* surface, not the
     * activity's local glView. Null in world-fixed desktop mode ([desktopView] renders instead).
     */
    val renderView: OuToSbsGlView? get() = if (isWorldFixedDesktop) null else glView

    /** The world-fixed desktop view, when this presentation was created in that mode. */
    val desktopView: VirtualDesktopGlView? get() = desktopGlView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(LayoutInflater.from(readable(context)).inflate(R.layout.presentation_player, null))
        // Make window fullscreen and allow drawing edge-to-edge
        window?.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
        // Keep only the external screen on while the device may lock the primary display
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window?.attributes = window?.attributes?.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            }
        }
        glView = findViewById(R.id.presentationGlView)
        playerView = findViewById(R.id.presentationPlayerView)
        // Keep the on-glasses transport flash short: it's feedback for a remote action the user
        // just made, not a control surface they interact with (there's no touch on the glasses).
        playerView?.controllerShowTimeoutMs = 2000
        // The time stands where the subtitles do: they step up for as long as it is shown.
        playerView?.setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { visibility ->
            val film = playerView?.player
            if (visibility == View.VISIBLE && film != null && film.playbackState != Player.STATE_READY &&
                film.duration == C.TIME_UNSET
            ) {
                // Still opening: there is no time to show yet, only "00:00" and a button.
                playerView?.post { playerView?.hideController() }
                return@ControllerVisibilityListener
            }
            playerView?.subtitleView?.setBottomPaddingFraction(
                if (visibility == View.VISIBLE) SUBTITLES_ABOVE_TIME else SubtitleView.DEFAULT_BOTTOM_PADDING_FRACTION
            )
        })
        if (isWorldFixedDesktop) {
            // PC Link world-fixed: swap the flat OuToSbsGlView out for the head-tracked virtual
            // desktop. Same slot in the tree (index 0, under the mirror overlay), same surface
            // contract — PcStreamDecoder renders into whichever surface arrives via the listener.
            // The hidden OuToSbsGlView never creates its GL surface (GONE = no SurfaceHolder), so
            // exactly one GL pipeline runs.
            glView?.visibility = View.GONE
            // No ExoPlayer in PC Link mode; a PlayerView with no player can shutter opaque black
            // over the GL view, so stand it down entirely.
            playerView?.visibility = View.GONE
            val desktop = VirtualDesktopGlView(context)
            desktopGlView = desktop
            (findViewById<View>(R.id.presentationGlView).parent as? android.view.ViewGroup)
                ?.addView(
                    desktop, 0,
                    android.view.ViewGroup.LayoutParams(
                        android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                        android.view.ViewGroup.LayoutParams.MATCH_PARENT
                    )
                )
            desktop.setOnSurfaceReadyListener { surface ->
                surfaceListener(surface)
            }
        } else {
            // Same reason as the branch above, and it applies whichever renderer is in use: with
            // no player to attach, the PlayerView paints black over everything under it.
            if (!hostsExoPlayer) playerView?.visibility = View.GONE
            glView?.setOnSurfaceReadyListener { surface ->
                surfaceListener(surface)
            }
            // Mirror SBS state defaults: OFF swap, actual SBS set from Activity after show
            glView?.setSwapEyes(false)
            // The controls and subtitles are ordinary views laid over the picture. When the
            // picture is pinned in the world they have to go with it, or they float in front of
            // the viewer while the film stays on the wall. The PlayerView is moved, not its
            // parent: the parent is what the per-eye mirror redraws and what clips to one eye.
            glView?.onScreenPose = { pose -> applyScreenPose(pose) }
        }
        glView?.isFocusableInTouchMode = true
        glView?.requestFocus()
        hideSystemBars()
        // Re-apply immersive if system bars reappear (pre-R)
        @Suppress("DEPRECATION")
        window?.decorView?.setOnSystemUiVisibilityChangeListener {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                hideSystemBars()
            }
        }
        // Re-apply immersive on insets (R+)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window?.decorView?.setOnApplyWindowInsetsListener { v, insets ->
                hideSystemBars()
                insets
            }
        }
    }

    /**
     * [base] with sizes that suit the panel. Glasses report a density of their own invention (0.625
     * on an Air 2 Pro), which made the time under a paused film 15 pixels high. This is the rule of
     * a TV: any panel is 540 dp high, for each eye.
     */
    private fun readable(base: Context): Context {
        val size = Point()
        @Suppress("DEPRECATION")
        display.getRealSize(size)
        val dpi = size.y * DisplayMetrics.DENSITY_DEFAULT / PANEL_HEIGHT_DP
        if (dpi <= 0) return base
        return ContextThemeWrapper(base, 0).apply {
            applyOverrideConfiguration(Configuration().apply { densityDpi = dpi; fontScale = 1f })
            theme.setTo(base.theme)
        }
    }

    private fun applyScreenPose(pose: FloatArray?) {
        val v = playerView ?: return
        val parent = v.parent as? View ?: return
        if (pose == null) {
            v.translationX = 0f; v.translationY = 0f; v.rotation = 0f; v.scaleX = 1f; v.scaleY = 1f
            return
        }
        // Moving an empty layer redraws the whole window, once per refresh. What appears later is
        // in its place from the first frame: this runs before the frame is laid out.
        if (!v.showsAnything()) return
        // NDC is −1..1 across one eye viewport with y up; views measure in pixels with y down.
        // pose[4] and pose[5] are that viewport's size in panel pixels. The parent is not always
        // one eye wide (the mirror layout halves it only on an ultrawide panel), so the offset is
        // taken from the viewport, not from the parent. The GL view and the overlay are both
        // full-panel views on the same display, so the pixels are the same.
        // The world turns counter-clockwise on the panel when the head rolls right, and views
        // rotate clockwise.
        val eyeW = if (pose.size >= 6) pose[4] else parent.width.toFloat()
        val eyeH = if (pose.size >= 6) pose[5] else parent.height.toFloat()
        v.translationX = pose[0] * eyeW / 2f
        v.translationY = -pose[1] * eyeH / 2f
        v.rotation = -pose[2]
        v.scaleX = pose[3]
        v.scaleY = pose[3]
    }

    fun setSbsEnabled(enabled: Boolean) {
        glView?.setSbsEnabled(enabled)
    }

    fun setSwapEyes(enabled: Boolean) {
        glView?.setSwapEyes(enabled)
    }

    /** A short message over the picture, for both eyes; null takes it away. */
    fun showNote(text: CharSequence?) {
        val view = findViewById<TextView>(R.id.presentationNote) ?: return
        val visibility = if (text.isNullOrBlank()) View.GONE else View.VISIBLE
        if (view.visibility == visibility && (text.isNullOrBlank() || view.text.toString() == text.toString())) return
        view.text = text
        view.visibility = visibility
    }

    fun showLowSignal(low: Boolean) {
        findViewById<LowSignalView>(R.id.presentationLowSignal)?.show(low)
    }

    fun showPadMode(isMouse: Boolean) {
        findViewById<PadModeView>(R.id.presentationPadMode)?.show(isMouse)
    }

    fun showPlaybackError(message: CharSequence?) {
        playerView?.setCustomErrorMessage(message)
    }

    fun setPlayer(player: Player?) {
        playerView?.player = player
    }

    /**
     * Briefly show the transport OSD (play state, seekbar, position) on the glasses. Called by
     * PlayerActivity when the user acts on the phone remote mid-playback — media3 only auto-shows
     * the controller on pause, so seeks while playing were otherwise invisible in the goggles.
     */
    fun flashOsd() {
        playerView?.showController()
    }

    /**
     * The film goes on. The controls of a paused film stay up, and when it goes on while they are
     * still fading in, PlayerView forgets to take them down: they covered the film to its end.
     */
    fun settleOsd() {
        val view = playerView ?: return
        view.postDelayed({
            if (view.isControllerFullyVisible && view.player?.isPlaying == true) view.showController()
        }, 500L)
    }

    override fun onStop() {
        super.onStop()
        glView?.onPause()
        desktopGlView?.onPause()
        surfaceListener(null)
    }

    override fun onStart() {
        super.onStart()
        glView?.onResume()
        desktopGlView?.onResume()
        hideSystemBars()
    }

    private companion object {
        const val PANEL_HEIGHT_DP = 540
        /** Of the panel's height, from below. */
        const val SUBTITLES_ABOVE_TIME = 0.15f
    }

    private fun hideSystemBars() {
        val w = window ?: return
        val decor = w.decorView
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            WindowCompat.setDecorFitsSystemWindows(w, false)
            val controller = WindowInsetsControllerCompat(w, decor)
            controller.hide(WindowInsetsCompat.Type.navigationBars() or WindowInsetsCompat.Type.statusBars())
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        } else {
            @Suppress("DEPRECATION")
            decor.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                    View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                )
        }
    }

    /** Takes a game controller's event, should this window ever have the keys instead of the phone's screens. */
    var onGamePad: (InputEvent) -> Boolean = { false }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        onGamePad(event) || super.dispatchKeyEvent(event)

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean =
        onGamePad(event) || super.dispatchGenericMotionEvent(event)

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }
}
