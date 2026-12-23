package com.teleteh.xplayer2

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.hardware.display.DisplayManager
import android.os.Build
import androidx.core.content.ContextCompat
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.marginBottom
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.tabs.TabLayoutMediator
import com.teleteh.xplayer2.data.network.LocalNetworkAccess
import com.teleteh.xplayer2.player.GlassesStage
import com.teleteh.xplayer2.data.depth.DepthModelManager
import com.teleteh.xplayer2.data.glasses.GlassesController
import com.teleteh.xplayer2.ui.MainPages
import com.teleteh.xplayer2.ui.util.TvFocus
import com.teleteh.xplayer2.data.glasses.GlassesProtocol
import com.teleteh.xplayer2.data.glasses.XrealOneController
import com.teleteh.xplayer2.databinding.ActivityMainBinding
import com.teleteh.xplayer2.player.PlayerActivity
import com.teleteh.xplayer2.player.StereoEyeSwap
import com.teleteh.xplayer2.player.StereoEyeSwapIcon
import com.teleteh.xplayer2.data.RecentEntry
import com.teleteh.xplayer2.data.RecentStore
import com.teleteh.xplayer2.data.SourceType
import com.teleteh.xplayer2.player.HeadLean
import com.teleteh.xplayer2.player.MenuMirrorPresentation
import com.teleteh.xplayer2.ui.MainPagerAdapter
import com.teleteh.xplayer2.ui.nav.BarClearance
import com.teleteh.xplayer2.ui.util.DisplayUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.view.KeyEvent
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AlertDialog

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val glasses: GlassesController by lazy {
        // One per process: a second instance of this activity (a theme or language change recreates
        // it) with a controller of its own would claim the USB interfaces away from the player.
        glassesControllerForPlayback
            ?: GlassesController(applicationContext).also { glassesControllerForPlayback = it }
    }
    // Per instance: while the activity is recreated, the old one stops after the new one has started.
    private val imuOwner = "menu@${System.identityHashCode(this)}"
    private var glassesMenuItem: MenuItem? = null
    // The swap-eyes switch just left of it — see updateSwapEyesMenu.
    private var swapEyesMenuItem: MenuItem? = null

    // Glasses menu on the external (glasses) display: while we're in the main section the goggles
    // would otherwise just mirror the phone UI (wrong per-eye on the ultra-wide 3D panel), so on an
    // ultra-wide external display we put up our own menu that reflects the phone's focused item.
    // Shown while MainActivity is foreground; PlayerActivity takes the display over when a film starts.
    private val displayManager: DisplayManager? by lazy { getSystemService(DisplayManager::class.java) }
    private var menuPresentation: MenuMirrorPresentation? = null
    private var glassesRows: List<MenuMirrorPresentation.Row> = emptyList()
    private var glassesTab = -1
    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) { reconcileGlassesMenu(); glasses.refreshDisplayMode() }
        override fun onDisplayRemoved(displayId: Int) = reconcileGlassesMenu()
        override fun onDisplayChanged(displayId: Int) {
            reconcileGlassesMenu()
            // Our listener may run before the presentation's own, which cancels it when the panel
            // changed shape. Look again once that has happened.
            scheduleMenuRecheck()
            // The panel just renegotiated its mode (this fires on the exact "external display
            // connected/changed" event, e.g. right after a manual switch causes it to re-EDID) —
            // the toolbar chip was otherwise only catching up on the NEXT onResume/onStart, so a
            // switch could sit stale until the user backgrounded and returned. Small delay: the
            // MCU needs a moment after a mode change before it answers a read query correctly.
            android.os.Handler(mainLooper).postDelayed({ glasses.refreshDisplayMode() }, 300)
        }
    }
    private val glassesFocusListener =
        android.view.ViewTreeObserver.OnGlobalFocusChangeListener { _, _ -> pushGlassesMenu() }
    private val glassesPageCallback = object : ViewPager2.OnPageChangeCallback() {
        override fun onPageSelected(position: Int) {
            // Every page pages by swipe. The two that host swipe-to-delete rows take the
            // gesture only for the row under the finger — see PagerSwipeGate — rather than the
            // whole page giving paging up, which is what left the empty space below the last row
            // doing nothing at all.
            binding.viewPager.isUserInputEnabled = true
            refreshGlassesMenu()
        }
    }
    // Head-as-D-pad: a nod past the threshold fires one DPAD_UP/DOWN into the phone's focus engine,
    // which moves the focused row (and the glasses highlight follows). Ratchets: re-arms near neutral.
    // Head-as-D-pad from RAW gyro rates (deg/s) — drift-free, high thresholds ignore small moves.
    // A real nod is "tilt + return" (you can't hold the head tilted), so the RETURN spike (opposite
    // direction, right after a step) is suppressed for gestureReturnNs — only the intended direction
    // steps. Same-direction repeats are allowed after gestureMinGapNs. Pitch (gx): down(+)->FOCUS_DOWN,
    // up(-)->FOCUS_UP. Yaw (gz): left(+)->previous tab, right(-)->next tab.
    private val nodRateDps = 50f
    private val turnRateDps = 80f
    private val gestureMinGapNs = 250_000_000L   // debounce: ignore the rest of one spike
    private val gestureReturnNs = 850_000_000L   // ignore the opposite "return to neutral" motion
    private val gestureHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var pitchDir = 0
    private var pitchFireNs = 0L
    private var yawDir = 0
    private var yawFireNs = 0L
    // The lean to a shoulder starts the row or goes back, once it is held: see HeadLean.
    private val headLean = HeadLean()
    private var lastImuNs = 0L
    private var contentIn = CONTENT_TICKS
    // The row the head has selected where the phone gives rows no focus (after a touch it does not).
    private var headRow: java.lang.ref.WeakReference<View>? = null
    private var imuAskIn = IMU_ASK_TICKS
    private var imuAskEvery = IMU_ASK_TICKS
    private val gestureTick = object : Runnable {
        override fun run() {
            if (menuPresentation == null) return
            // "Still wanted", every 2 s: the stream can die on its own (a mode switch re-enumerates
            // the glasses), and only a new request starts it again. Free while it runs. Glasses that
            // never send anything are asked less and less often: each try is a sweep of USB commands.
            if (--imuAskIn <= 0) {
                imuAskEvery = if (glasses.latestImuDebug() != null) IMU_ASK_TICKS
                    else (imuAskEvery * 2).coerceAtMost(IMU_ASK_MAX_TICKS)
                imuAskIn = imuAskEvery
                glasses.setImuStreaming(true, imuOwner)
            }
            // A page fills in after it is shown (a scan, a folder, the first layout), and no focus
            // moves when it does. Costs a walk over the page; the menu is drawn only on a change.
            if (--contentIn <= 0) {
                contentIn = CONTENT_TICKS
                pushGlassesMenu()
            }
            val imu = glasses.latestImuDebug()
            val now = System.nanoTime()
            val pres = menuPresentation
            if (imu != null) {
                lastImuNs = now
                pres?.setHeadControl(true)
                readHead(imu, now)
            } else {
                // A pause in the readings: nothing half done may go on from the other side of it.
                headLean.reset()
                pres?.showHold(null, 0f)
                if (now - lastImuNs > HEAD_LOST_NS) pres?.setHeadControl(false)
            }
            gestureHandler.postDelayed(this, 50)
        }
    }

    /** One look at the head, 20 times a second: rates in deg/s, see the thresholds above. */
    private fun readHead(imu: FloatArray, now: Long) {
        val lean = glasses.leanDegrees()
        val held = if (lean != null) headLean.update(lean[0], lean[1], now / 1_000_000L) else { headLean.reset(); null }
        menuPresentation?.showHold(headLean.side, headLean.progress)
        when (held) {
            HeadLean.Side.RIGHT -> {
                menuPresentation?.showGesture(MenuMirrorPresentation.Hint.START, "✔")
                selectFocused()
                return
            }
            HeadLean.Side.LEFT -> {
                menuPresentation?.showGesture(MenuMirrorPresentation.Hint.BACK, "↩")
                goBack()
                return
            }
            null -> Unit
        }
        // On the way to a shoulder the head also nods and turns a little.
        if (headLean.busy) return
        val gx = imu[0] // pitch rate
        val gy = imu[1] // roll rate
        val gz = imu[2] // yaw rate
        val pdir = if (gx > nodRateDps) 1 else if (gx < -nodRateDps) -1 else 0
        if (pdir != 0 && now - pitchFireNs > gestureMinGapNs &&
            !(pdir == -pitchDir && now - pitchFireNs < gestureReturnNs)
        ) {
            stepFocus(if (pdir > 0) View.FOCUS_DOWN else View.FOCUS_UP)
            menuPresentation?.showGesture(MenuMirrorPresentation.Hint.SCROLL, if (pdir > 0) "▼" else "▲")
            pitchDir = pdir; pitchFireNs = now
        }
        // Yaw (turn) -> paging, only when yaw dominates roll (a head tilt often adds yaw).
        val ydir = if (gz > turnRateDps && kotlin.math.abs(gz) > kotlin.math.abs(gy)) 1
            else if (gz < -turnRateDps && kotlin.math.abs(gz) > kotlin.math.abs(gy)) -1 else 0
        if (ydir != 0 && now - yawFireNs > gestureMinGapNs &&
            !(ydir == -yawDir && now - yawFireNs < gestureReturnNs)
        ) {
            switchTab(if (ydir > 0) -1 else 1) // turn left -> previous tab, right -> next
            menuPresentation?.showGesture(MenuMirrorPresentation.Hint.TABS, if (ydir > 0) "◀" else "▶")
            yawDir = ydir; yawFireNs = now
        }
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // A film opened from another app is in that app's task, and then we are the root of our own.
        val overPlayer = !isTaskRoot || (com.teleteh.xplayer2.player.PlayerActivity.currentInstance != null &&
            (intent?.flags ?: 0) and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0)
        if (savedInstanceState == null && overPlayer &&
            intent?.action == android.hardware.usb.UsbManager.ACTION_USB_DEVICE_ATTACHED
        ) {
            // Plugging in the glasses starts a new instance on top of whatever the app is showing,
            // which stopped the film. The screen below hears about the glasses itself, except a
            // player opened from another app: nothing has made a controller for it yet.
            glasses
            val film = com.teleteh.xplayer2.player.PlayerActivity.currentInstance
            film?.acquireGlasses()
            // Its task was covered by ours, and the library in ours would end the film.
            if (film != null && film.taskId != taskId && (film.holdsPanel ||
                    film.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED))
            ) moveTaskToBack(true)
            finish()
            return
        }

        // Enable edge-to-edge before setting content view
        WindowCompat.setDecorFitsSystemWindows(window, false)

        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.foldBrowser.observe(this)
        setupEdgeToEdge()
        hideSystemBars()

        // Use MaterialToolbar as ActionBar to fix menu overlap under title on older Android
        val toolbar: MaterialToolbar = findViewById(R.id.toolbar)
        setSupportActionBar(toolbar)
        toolbar.title = getString(R.string.app_name)
        supportActionBar?.apply {
            setDisplayShowTitleEnabled(true)
            setDisplayShowHomeEnabled(true)
        }
        // Decode and scale toolbar logo on background to avoid blocking onCreate
        // (large PNG decode + scale can stall main thread for hundreds of ms on slow devices,
        //  contributing to ANR via MessageQueue.nativePollOnce).
        loadToolbarLogoAsync(toolbar)
        // One system dialog at a time: a second request made while the first is on screen is
        // dropped by the platform. The local-network request follows the notification answer.
        if (!requestNotificationPermissionOnce()) requestLocalNetworkPermissionIfEnforced()

        val viewPager: ViewPager2 = binding.viewPager
        val pagerAdapter = MainPagerAdapter(this)
        viewPager.adapter = pagerAdapter
        // Start on Recent (page 0), where swipe-to-delete lives — so paging-by-swipe is off there.
        viewPager.isUserInputEnabled = true

        // Phones reach the pages from a bottom navigation bar; TVs and boxes (D-pad, no touch) keep
        // the tab strip, which their focus handling is built around.
        useBottomNav = !TvFocus.isTelevision(this)
        if (useBottomNav) {
            binding.tabLayout.visibility = View.GONE
            binding.bottomBar.visibility = View.VISIBLE
            setupBottomBar(viewPager)
        } else {
            binding.tabLayout.isFocusable = true
            binding.tabLayout.isFocusableInTouchMode = true
            binding.tabLayout.setOnFocusChangeListener { strip, hasFocus ->
                if (hasFocus) strip.post { if (strip.isFocused) activeTab()?.requestFocus() }
            }
            TabLayoutMediator(binding.tabLayout, viewPager) { tab, position ->
                tab.text = tabTitle(position)
                tab.contentDescription = null
                // The mediator recreates the strip when the Glasses page appears or disappears.
                setupTvTab(tab.view) { tab.select() }
            }.attach()
            keepTvFocusOnPage(viewPager)
        }

        // The Glasses tab exists only while the glasses answer on their control channel.
        val xrealOne = XrealOneController.get(this)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                xrealOne.state.map { it.available }.distinctUntilChanged().collect { available ->
                    val restoreTabFocus = binding.tabLayout.hasFocus() && pagerAdapter.hasGlassesPage != available
                    pagerAdapter.hasGlassesPage = available
                    if (restoreTabFocus) activeTab()?.requestFocus()
                    binding.bottomNav.menu.findItem(R.id.nav_glasses).isVisible = available
                    // The page is gone: the pager falls back to the last one, so the bar must too.
                    syncBottomNav(binding.viewPager.currentItem)
                }
            }
        }

        prefetchDepthModelIfNeeded()
        registerDoubleBackToExit()
        selectTabFromIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // The PC Link remote comes back here with CLEAR_TOP when its session ends, so this is the
        // instance that survives rather than a fresh one — the tab request arrives here.
        setIntent(intent)
        selectTabFromIntent(intent)
    }

    override fun onRestoreInstanceState(savedInstanceState: Bundle) {
        super.onRestoreInstanceState(savedInstanceState)
        // The navigation view restores its choice without telling the listener.
        if (useBottomNav) binding.bottomBar.moveTo(binding.bottomNav.selectedItemId, animate = false)
    }

    private var useBottomNav = false
    /** The room the pages leave under their last row for the floating bar. */
    private var barClearance = 0

    private fun setupBottomBar(pager: ViewPager2) {
        val bar = binding.bottomBar
        bar.backdrop = binding.backdrop
        bar.moveTo(binding.bottomNav.selectedItemId, animate = false)
        binding.bottomNav.setOnItemSelectedListener { item ->
            val page = navPages[item.itemId] ?: return@setOnItemSelectedListener false
            bar.moveTo(item.itemId)
            if (pager.currentItem != page) pager.setCurrentItem(page, false)
            true
        }
        pager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            private var swiping = false

            override fun onPageSelected(position: Int) = syncBottomNav(position)

            override fun onPageScrollStateChanged(state: Int) {
                if (state == ViewPager2.SCROLL_STATE_DRAGGING) swiping = true
                if (state == ViewPager2.SCROLL_STATE_IDLE) {
                    swiping = false
                    bar.release()
                }
            }

            override fun onPageScrolled(position: Int, positionOffset: Float, positionOffsetPixels: Int) {
                if (swiping) bar.follow(navItem(position), navItem(position + 1), positionOffset)
            }
        })
        bar.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> bar.post(::updateBarClearance) }
        // Pages come and go with the pager; each gets the room as soon as it has a view.
        supportFragmentManager.registerFragmentLifecycleCallbacks(
            object : FragmentManager.FragmentLifecycleCallbacks() {
                override fun onFragmentViewCreated(
                    fm: FragmentManager, f: Fragment, v: View, savedInstanceState: Bundle?,
                ) = BarClearance.apply(v, barClearance)
            },
            false,
        )
    }

    private fun updateBarClearance() {
        val bar = binding.bottomBar
        val room = if (bar.visibility == View.VISIBLE && bar.height > 0) {
            bar.height + bar.marginBottom
        } else {
            0
        }
        if (room == barClearance) return
        barClearance = room
        for (fragment in supportFragmentManager.fragments) {
            fragment.view?.let { BarClearance.apply(it, room) }
        }
    }

    private fun navItem(page: Int): Int =
        navPages.entries.firstOrNull { it.value == page }?.key ?: View.NO_ID

    private val navPages = mapOf(
        R.id.nav_recent to MainPages.RECENT,
        R.id.nav_files to MainPages.FILES,
        R.id.nav_network to MainPages.NETWORK,
        R.id.nav_pc_mirror to MainPages.PC_MIRROR,
        R.id.nav_glasses to MainPages.GLASSES,
    )

    /** Highlights the bottom-bar item of page [position] (no-op when the bar is not in use). */
    private fun syncBottomNav(position: Int) {
        if (!useBottomNav) return
        val id = navPages.entries.firstOrNull { it.value == position }?.key ?: return
        if (binding.bottomNav.selectedItemId != id) binding.bottomNav.selectedItemId = id
        binding.bottomBar.moveTo(id)
    }

    /**
     * Honours [EXTRA_TAB]: whoever sent the user here can say which page they should land on.
     *
     * Used by the PC Link remote, which ends its session on the way out and must leave the user
     * looking at the screen that owns that story — the PC-Mirror tab, with its list of known PCs —
     * rather than wherever the pager happened to be when the cast started.
     */
    private fun selectTabFromIntent(intent: Intent?) {
        if (intent == null) return
        val tab = intent.getIntExtra(EXTRA_TAB, -1)
        val count = binding.viewPager.adapter?.itemCount ?: 0
        if (tab < 0 || tab >= count) return
        // Consumed: a later recreation (a rotation, a return from the player) must not drag the
        // user back to this tab all over again.
        intent.removeExtra(EXTRA_TAB)
        binding.viewPager.setCurrentItem(tab, false)
    }

    /** Keep the first 2D session free of automatic downloads on a metered or unknown network. */
    private fun prefetchDepthModelIfNeeded() {
        lifecycleScope.launch(Dispatchers.IO) {
            val mgr = DepthModelManager(applicationContext)
            if (!mgr.isAvailable() && mgr.canDownloadAutomatically()) mgr.ensureAvailable()
        }
    }

    // --- Android TV / D-pad keyboard navigation ---
    private fun keepTvFocusOnPage(pager: ViewPager2) {
        pager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) = TvFocus.keepOnPage(pager, position)
        })
        (pager.getChildAt(0) as? RecyclerView)?.addOnChildAttachStateChangeListener(
            object : RecyclerView.OnChildAttachStateChangeListener {
                override fun onChildViewAttachedToWindow(view: View) = TvFocus.keepOnPage(pager)
                override fun onChildViewDetachedFromWindow(view: View) = Unit
            },
        )
        supportFragmentManager.registerFragmentLifecycleCallbacks(
            object : FragmentManager.FragmentLifecycleCallbacks() {
                override fun onFragmentViewCreated(fm: FragmentManager, f: Fragment, v: View, state: Bundle?) {
                    TvFocus.applyToButtons(v)
                    // The first arrow key after a touch lands on the films too, not on the toolbar.
                    v.findViewById<View>(R.id.rvRecent)?.isFocusedByDefault = true
                }
            },
            false,
        )
    }

    private fun setupTvTab(tabView: View, select: () -> Unit) {
        tabView.isFocusable = true
        tabView.isFocusableInTouchMode = true
        tabView.isLongClickable = false
        tabView.tooltipText = null
        tabView.foreground = ContextCompat.getDrawable(this, R.drawable.tab_focus_ring)
        tabView.setOnTouchListener { v, ev ->
            if (ev.actionMasked == MotionEvent.ACTION_DOWN) v.requestFocus()
            false
        }
        tabView.setOnClickListener { v ->
            v.requestFocus()
            select()
        }
        tabView.setOnKeyListener { _, keyCode, ev ->
            ev.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_DOWN &&
                currentFragmentView()?.let { focusFirstVisibleControl(it) } == true
        }
    }

    /** On a TV the app opens on the last film, not on the first button of the toolbar. */
    private var tvFocusPlaced = false

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // The room for the keyboard depends on whose keyboard it is.
        ViewCompat.requestApplyInsets(binding.foldBrowser)
        if (!hasFocus || useBottomNav || tvFocusPlaced) return
        tvFocusPlaced = true
        // The system has given the focus to the toolbar by now. The page is laid out a frame later.
        binding.viewPager.post {
            val page = currentFragmentView()
            if (page != null && !page.isInTouchMode && !page.hasFocus()) focusFirstVisibleControl(page)
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (!useBottomNav && event.action == KeyEvent.ACTION_DOWN && event.keyCode == KeyEvent.KEYCODE_DPAD_UP) {
            val page = currentFragmentView()
            val focused = currentFocus
            val tab = activeTab()
            if (page != null && focused != null && tab != null) {
                val target = TvFocus.upTarget(page, focused, tab)
                if (target != null && target !== focused && target.requestFocus(View.FOCUS_UP)) return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun currentFragmentView(): View? =
        supportFragmentManager.findFragmentByTag("f${binding.viewPager.currentItem}")?.view

    private fun activeTab(): View? {
        // The mediator can rebuild before the pager reports that its last page disappeared.
        val index = minOf(binding.viewPager.currentItem, binding.tabLayout.tabCount - 1)
        return binding.tabLayout.getTabAt(index)?.view
    }

    private fun isActuallyFocusable(view: View): Boolean =
        view.isFocusable && view.isEnabled && view.visibility == View.VISIBLE && view.isShown &&
            view.width > 0 && view.height > 0 && view.alpha > 0f

    private fun findFirstFocusable(view: View): View? {
        if (view is RecyclerView && view.childCount == 0) return null
        if (isActuallyFocusable(view)) return view
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                val c = findFirstFocusable(view.getChildAt(i))
                if (c != null) return c
            }
        }
        return null
    }

    private fun focusFirstVisibleControl(fragmentView: View): Boolean {
        listOf(R.id.etUrl, R.id.btnOpenUrl, R.id.btnOpenFile, R.id.btnHughey, R.id.btnOpenRemote).forEach { id ->
            val control = fragmentView.findViewById<View>(id)
            if (control != null && isActuallyFocusable(control) && control.requestFocus()) return true
        }
        val recycler = fragmentView.findViewById<RecyclerView>(R.id.rvRecent)
            ?: fragmentView.findViewById<RecyclerView>(R.id.rvNetwork)
            ?: fragmentView.findViewById<RecyclerView>(R.id.rvPairedPcs)
        if (recycler != null && recycler.isShown) {
            for (i in 0 until recycler.childCount) {
                val child = recycler.getChildAt(i)
                if (isActuallyFocusable(child) && child.requestFocus()) return true
            }
            val add = fragmentView.findViewById<View>(R.id.btnFindPc)
            if (add != null && isActuallyFocusable(add)) return add.requestFocus()
        }
        return findFirstFocusable(fragmentView)?.requestFocus() == true
    }

    private fun loadToolbarLogoAsync(toolbar: MaterialToolbar) {
        val density = resources.displayMetrics.density
        val targetHeightPx = (24f * density).toInt().coerceAtLeast(1)
        lifecycleScope.launch {
            val drawable: Drawable? = withContext(Dispatchers.IO) {
                runCatching {
                    val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
                    val bmp = BitmapFactory.decodeResource(resources, R.drawable.hero_image_for_block_g, opts)
                        ?: return@runCatching null
                    val aspect = if (bmp.height != 0) bmp.width.toFloat() / bmp.height.toFloat() else 1f
                    val targetWidthPx = (targetHeightPx * aspect).toInt().coerceAtLeast(1)
                    val scaled = Bitmap.createScaledBitmap(bmp, targetWidthPx, targetHeightPx, true)
                    if (scaled !== bmp) bmp.recycle()
                    BitmapDrawable(resources, scaled)
                }.getOrNull()
            }
            if (drawable != null) {
                supportActionBar?.apply {
                    setDisplayUseLogoEnabled(true)
                    setLogo(drawable)
                }
                toolbar.logo = drawable
            }
        }
    }

    private fun setupEdgeToEdge() {
        // Keep the keyboard out of both panes, and give the page the room of the bottom bar while
        // the user types: on a phone the keyboard leaves little of it.
        ViewCompat.setOnApplyWindowInsetsListener(binding.foldBrowser) { view, insets ->
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            // The keyboard of a dialog leaves the page behind it alone: a shrunk list drops the row the
            // remote was on, and the selection was in the toolbar when the dialog closed.
            val typing = view.hasWindowFocus() && currentFocus?.onCheckIsTextEditor() == true
            val keyboard = if (typing) (ime - bars.bottom).coerceAtLeast(0) else 0
            view.updatePadding(left = bars.left, right = bars.right, bottom = keyboard)
            if (useBottomNav) {
                binding.bottomBar.visibility = if (keyboard > 0) View.GONE else View.VISIBLE
                binding.bottomBar.post(::updateBarClearance)
            }
            insets
        }
        // The bar floats above the system's own bar. The navigation view inside must not pad for
        // that too, and Material's listener would also count the keyboard.
        ViewCompat.setOnApplyWindowInsetsListener(binding.bottomBar) { view, insets ->
            val system = insets.getInsets(WindowInsetsCompat.Type.systemBars()).bottom
            val gap = (BAR_GAP_DP * resources.displayMetrics.density).toInt()
            view.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                bottomMargin = if (system > 0) system + gap / 2 else gap
            }
            insets
        }
        ViewCompat.setOnApplyWindowInsetsListener(binding.bottomNav) { _, insets -> insets }
        // AppBarLayout handles status bar insets automatically when fitsSystemWindows=true
        // For navigation bar, we apply padding to the ViewPager
        ViewCompat.setOnApplyWindowInsetsListener(binding.viewPager) { view, windowInsets ->
            val insets = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars())
            // With the floating bar the pages run to the edge of the screen, behind both bars.
            view.updatePadding(bottom = if (binding.bottomBar.visibility == View.VISIBLE) 0 else insets.bottom)
            // Return insets so other views can also consume them
            windowInsets
        }
    }

    private fun hideSystemBars() {
        // Hide status bar but keep navigation bar visible for edge-to-edge
        val controller = WindowInsetsControllerCompat(window, binding.root)
        controller.hide(WindowInsetsCompat.Type.statusBars())
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE

        // For legacy devices (API < 30), also apply classic flags
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = (
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                            View.SYSTEM_UI_FLAG_FULLSCREEN
                    )
        }
    }

    private val localNetworkPermissionLauncher =
        registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) supportFragmentManager.fragments
                .filterIsInstance<com.teleteh.xplayer2.ui.network.NetworkFragment>().forEach { it.searchAgain() }
        }

    /**
     * Android 17 (SDK 37) blocks this app from the local network until ACCESS_LOCAL_NETWORK is
     * granted. The platform docs say this applies only to apps targeting SDK 37, but a Galaxy S23
     * Ultra on Android 17 enforces it for this build with targetSdk 36: a connection to a LAN
     * address times out, and it works as soon as the permission is granted (verified 2026-12-14).
     * So the request depends on the device, not on the target. PC Link, DLNA/SSDP, SMB and plain
     * LAN links all need it. Asked on every launch while it is missing, because without it most
     * of the Network tab does nothing; the system stops showing the dialog after two refusals.
     */
    private fun requestLocalNetworkPermissionIfEnforced() {
        if (LocalNetworkAccess.isAllowed(this)) return
        localNetworkPermissionLauncher.launch(LocalNetworkAccess.PERMISSION)
    }

    private val notificationPermissionLauncher =
        registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) {
            requestLocalNetworkPermissionIfEnforced()
        }

    /**
     * Android 13+ hides notifications until POST_NOTIFICATIONS is granted, and the playback
     * notification carries the only Stop control outside the app. Asked once: a refusal is final
     * (the system stops showing the dialog after two denials anyway) and must not nag.
     */
    /** Returns true when the system dialog was launched. */
    private fun requestNotificationPermissionOnce(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
        val granted = ContextCompat.checkSelfPermission(
            this, android.Manifest.permission.POST_NOTIFICATIONS
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (granted) return false
        val prefs = getSharedPreferences("app_prefs", MODE_PRIVATE)
        if (prefs.getBoolean("notif_permission_asked", false)) return false
        prefs.edit().putBoolean("notif_permission_asked", true).apply()
        notificationPermissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        return true
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.main_menu, menu)
        glassesMenuItem = menu.findItem(R.id.menu_glasses)
        // The item uses a custom actionView (icon + mode chip), so taps arrive through the view,
        // not onOptionsItemSelected.
        glassesMenuItem?.actionView?.setOnClickListener { showGlassesModePicker() }
        // The swap-eyes switch to its left is built the same way: its own action view, tapped
        // directly.
        swapEyesMenuItem = menu.findItem(R.id.menu_swap_eyes)
        swapEyesMenuItem?.actionView?.setOnClickListener { toggleSwapEyes() }
        updateGlassesMenu()
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean = when (item.itemId) {
        R.id.menu_glasses -> {
            showGlassesModePicker()
            true
        }
        R.id.menu_swap_eyes -> {
            toggleSwapEyes()
            true
        }
        else -> super.onOptionsItemSelected(item)
    }

    private val glassesListener = GlassesController.Listener { _, _ ->
        updateGlassesMenu()
        // xbx a01 / a01+: say how to turn on 3D with the glasses' own button, once per plug-in.
        com.teleteh.xplayer2.ui.XbxGuide.maybeShowOnConnect(this, glasses)
    }
    private val menuRecheck = Runnable { reconcileGlassesMenu() }
    private var menuRetries = 0
    private val panelReleased: () -> Unit = { scheduleMenuRecheck() }

    /** Late enough for a player that only swaps its presentation to have the new one up. */
    private fun scheduleMenuRecheck() {
        gestureHandler.removeCallbacks(menuRecheck)
        gestureHandler.postDelayed(menuRecheck, MENU_RECHECK_MS)
    }

    override fun onStart() {
        super.onStart()
        menuRetries = 0
        glasses.setListener(glassesListener)
        GlassesStage.onPanelReleased = panelReleased
        glasses.register()
        // Ask the panel what mode it's ACTUALLY in (not what we last remember sending) — covers
        // app restart and this screen being (re)entered while already connected.
        glasses.refreshDisplayMode()
        // Show our menu on the glasses while we're the foreground (browsing) screen, and react to
        // the goggles being plugged/unplugged, tab switches, and focus moves (to keep it in sync).
        displayManager?.registerDisplayListener(displayListener, null)
        binding.root.viewTreeObserver.addOnGlobalFocusChangeListener(glassesFocusListener)
        binding.viewPager.registerOnPageChangeCallback(glassesPageCallback)
        reconcileGlassesMenu()
    }

    override fun onStop() {
        super.onStop()
        // A newer instance may have started already, and then both are its own.
        glasses.clearListener(glassesListener)
        if (GlassesStage.onPanelReleased === panelReleased) GlassesStage.onPanelReleased = null
        gestureHandler.removeCallbacks(menuRecheck)
        glasses.unregister()
        // Give the external display back (PlayerActivity will put video on it, or it returns to
        // mirroring once nothing owns it).
        displayManager?.unregisterDisplayListener(displayListener)
        binding.root.viewTreeObserver.removeOnGlobalFocusChangeListener(glassesFocusListener)
        binding.viewPager.unregisterOnPageChangeCallback(glassesPageCallback)
        dismissGlassesMenu()
    }

    override fun onResume() {
        super.onResume()
        // Whichever way the user got here, going to the library ends the film on the glasses.
        GlassesStage.endFilm()
        // PlayerActivity might have come and gone in the background; re-evaluate enabled state.
        updateGlassesMenu()
        refreshGlassesMenu()
        // Re-query the panel's actual mode every time this screen becomes visible again — e.g. the
        // user switched via the head-gesture menu or PlayerActivity while we were backgrounded, or
        // the glasses were unplugged/replugged (which resets the panel to 2D).
        glasses.refreshDisplayMode()
        // And finish any half-done bring-up we already have permission for (e.g. the VITURE SDK
        // grant landed while we were paused behind the system dialog). Never prompts.
        glasses.reprobeIfPermitted()
    }

    /**
     * Put our menu up on the external (glasses) display if an ultra-wide one is present, or take it
     * down if the display went away. Idempotent — safe to call on every display event.
     */
    private fun reconcileGlassesMenu() {
        val ext = DisplayUtils.findUltraWideExternalDisplay(this)
        // A film that is just ending or a desktop still has the panel; onPanelReleased follows.
        if (ext == null || GlassesStage.panelInUse) { dismissGlassesMenu(); return }
        // `isShowing`: the system cancels a presentation whose display went away or changed shape, and
        // the display can come back under the same id.
        if (menuPresentation?.isShowing == true && menuPresentation?.display?.displayId == ext.displayId) {
            refreshGlassesMenu()
            return
        }
        dismissGlassesMenu()
        var menu: MenuMirrorPresentation? = null
        try {
            menu = MenuMirrorPresentation(this, ext) { glasses.latestImuDebug() }
            menu.show()
            menuPresentation = menu
            menuRetries = 0
            refreshGlassesMenu()
            startGestureLoop()
        } catch (t: Throwable) {
            android.util.Log.w("MainActivity", "Menu presentation failed: ${t.message}")
            menu?.release()
            dismissGlassesMenu()
            // Android 17 allows one presentation per display, and the player's may still be going.
            if (menuRetries++ < MENU_MAX_RETRIES) scheduleMenuRecheck()
        }
    }

    private fun dismissGlassesMenu() {
        stopGestureLoop()
        try { menuPresentation?.dismiss() } catch (_: Throwable) {}
        menuPresentation = null
    }

    /** Force a rebuild of the current tab's rows on the next push, then push + ensure a focused row. */
    private fun refreshGlassesMenu() {
        glassesTab = -1
        pushGlassesMenu()
        ensureGlassesRowFocused()
    }

    /**
     * The name of a page, for the tab strip and for the glasses menu's heading. One list, so a
     * fourth page can't quietly acquire the third one's title.
     */
    private fun tabTitle(position: Int): String = when (position) {
        0 -> getString(R.string.tab_recent)
        MainPages.FILES -> getString(R.string.tab_files)
        MainPages.NETWORK -> getString(R.string.tab_network)
        MainPages.GLASSES -> getString(R.string.tab_glasses)
        else -> getString(R.string.tab_pc_mirror)
    }

    /** Reflect the phone's current tab + focused row onto the glasses menu (no-op if not shown). */
    private fun pushGlassesMenu() {
        val pres = menuPresentation ?: return
        val tab = binding.viewPager.currentItem
        val title = tabTitle(tab)
        val emptyRecent = currentFragmentView()?.findViewById<View>(R.id.emptyRecent)?.isShown == true
        if (tab == MainPages.RECENT && !emptyRecent) {
            // Recent: rich data rows (icon + title + position + stereo chip), cached per tab.
            if (tab != glassesTab) {
                glassesTab = tab
                glassesRows = RecentStore(this).getAll().map { e ->
                    val st = e.sourceType ?: RecentEntry.detectSourceType(android.net.Uri.parse(e.uri))
                    val icon = when (st) {
                        SourceType.VK -> R.drawable.ic_source_vk
                        SourceType.OK -> R.drawable.ic_source_ok
                        SourceType.LOCAL -> R.drawable.ic_source_local
                        SourceType.NETWORK -> R.drawable.ic_source_network
                        SourceType.YANDEX -> R.drawable.ic_source_yadisk
                        SourceType.MAILRU -> R.drawable.ic_source_mailru
                        else -> R.drawable.ic_source_unknown
                    }
                    val chip = when {
                        e.stereoMode == 2 || e.framePacking == 3 -> getString(R.string.menu_stereo_short)
                        e.stereoMode == 1 || e.framePacking == 4 -> getString(R.string.remote_ou_to_sbs)
                        else -> null
                    }
                    val status = if (e.completed) getString(R.string.recent_completed)
                        else getString(R.string.recent_position_prefix) + fmtMs(e.lastPositionMs)
                    val sub = status +
                        if (e.durationMs > 0) " / " + fmtMs(e.durationMs) else ""
                    MenuMirrorPresentation.Row(e.title, sub, icon, chip)
                }
            }
            val rv = currentFragmentView()?.findViewById<RecyclerView?>(R.id.rvRecent)
            val row = rv?.focusedChild ?: rv?.let { selectedControl(collectFocusableItems(it)) }
            var idx = if (row != null && row.parent === rv) rv.getChildAdapterPosition(row) else -1
            if (idx < 0 && glassesRows.isNotEmpty()) idx = 0
            pres.render(title, glassesRows, idx)
        } else {
            // Files, Network, PC-Mirror and Glasses: reflect the tab's focusable items (Open File / URL / Hughey +
            // DLNA/SMB list; connect / details / sound / disconnect) by walking the live view tree,
            // so it covers buttons + dynamically-discovered rows without knowing either layout.
            // When undo restores a row, rebuild the movie list instead of reusing the buttons.
            glassesTab = if (emptyRecent) -1 else tab
            val items = currentFragmentView()?.let { collectFocusableItems(it) } ?: emptyList()
            glassesRows = items.map { MenuMirrorPresentation.Row(labelOf(it)) }
            var idx = items.indexOfFirst { it.isFocused }
            if (idx < 0) idx = items.indexOf(headRow?.get())
            if (idx < 0 && glassesRows.isNotEmpty()) idx = 0
            pres.render(title, glassesRows, idx)
        }
    }

    /** Leaf focusable controls (buttons, list rows, text fields) under [root], in view-tree order. */
    private fun collectFocusableItems(root: android.view.View): List<android.view.View> {
        val out = ArrayList<android.view.View>()
        fun walk(v: android.view.View) {
            if (!v.isShown) return
            if (v.isFocusable && (v.isClickable || v is android.widget.EditText)) { out.add(v); return }
            if (v is android.view.ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(root)
        return out
    }

    /** A human label for a focusable control: its own text, else a child's text, else its description. */
    private fun labelOf(v: android.view.View): String {
        if (v is android.widget.TextView) v.text?.toString()?.takeIf { it.isNotBlank() }?.let { return it }
        if (v is android.widget.TextView) v.hint?.toString()?.takeIf { it.isNotBlank() }?.let { return it }
        if (v is android.view.ViewGroup) firstTextIn(v)?.let { return it }
        return v.contentDescription?.toString() ?: ""
    }

    private fun firstTextIn(group: android.view.ViewGroup): String? {
        for (i in 0 until group.childCount) {
            val c = group.getChildAt(i)
            if (c is android.widget.TextView) c.text?.toString()?.takeIf { it.isNotBlank() }?.let { return it }
            if (c is android.view.ViewGroup) firstTextIn(c)?.let { return it }
        }
        return null
    }

    /**
     * Whether the user is already on a control of the current page. Display events come at any
     * moment (a phone changes its refresh rate when the keyboard opens), and moving the focus then
     * took it out of the link field: the typed text went nowhere.
     */
    private fun pageHasFocusedControl(): Boolean {
        val page = currentFragmentView() ?: return false
        // The list itself can hold the focus; that is not a row to start from.
        val focused = page.findFocus() ?: return false
        return focused !is RecyclerView && focused.isShown
    }

    /** Focus the first row on the phone when entering a section so head-D-pad has a starting point. */
    private fun ensureGlassesRowFocused() {
        if (menuPresentation == null) return
        if (pageHasFocusedControl()) return
        val rv = currentFragmentView()?.let {
            val open = it.findViewById<View>(R.id.btnRecentOpen)
            if (open?.isShown == true) {
                open.requestFocus()
                return
            }
            it.findViewById<RecyclerView?>(R.id.rvRecent) ?: it.findViewById<RecyclerView?>(R.id.rvNetwork)
        } ?: return
        rv.post {
            if (!pageHasFocusedControl()) {
                (rv.findViewHolderForAdapterPosition(0)?.itemView ?: rv.getChildAt(0))?.let { markable(it).requestFocus() }
            }
        }
    }

    /**
     * One row up or down in the order the glasses menu shows them. Not a focus search: after a touch
     * it passes over everything that takes no focus then, and the menu shows those rows too.
     */
    private fun stepFocus(direction: Int) {
        val page = currentFragmentView() as? android.view.ViewGroup ?: return
        val step = if (direction == View.FOCUS_DOWN) 1 else -1
        var items = collectFocusableItems(page)
        val from = selectedControl(items) ?: return
        var next = items.getOrNull(items.indexOf(from) + step)
        val list = from.parent as? RecyclerView
        if (list != null && next?.parent !== list && list.canScrollVertically(step)) {
            // The rows beyond the edge of a list do not exist until it is scrolled.
            list.scrollBy(0, step * from.height)
            items = collectFocusableItems(page)
            val at = items.indexOf(from)
            next = if (at < 0) null else items.getOrNull(at + step)
        }
        if (next == null) return
        headRow = java.lang.ref.WeakReference(next)
        next.requestRectangleOnScreen(android.graphics.Rect(0, 0, next.width, next.height), true)
        // A row that takes no focus must not leave it on the one we came from.
        if (!markable(next).requestFocus(direction) && pageHasFocusedControl()) currentFocus?.clearFocus()
        pushGlassesMenu()
    }

    /**
     * A history card takes focus in touch mode only while the glasses are used: otherwise a tap
     * would mark it instead of opening it. The head needs the focus to show its choice on the phone.
     */
    private fun markable(row: View): View = row.also {
        if ((it.parent as? RecyclerView)?.id == R.id.rvRecent) it.isFocusableInTouchMode = true
    }

    /** What the glasses menu shows as selected: the focused control, else the head's own choice. */
    private fun selectedControl(items: List<View>): View? =
        items.firstOrNull { it.isFocused } ?: headRow?.get()?.takeIf { it in items } ?: items.firstOrNull()

    /** Flip the ViewPager tab (head-turn "листание"). */
    private fun switchTab(delta: Int) {
        val vp = binding.viewPager
        val n = vp.currentItem + delta
        if (n in 0 until (vp.adapter?.itemCount ?: 0)) vp.currentItem = n
    }

    /** "OK" — activate the focused item, like a D-pad center click. */
    private fun selectFocused() {
        val items = currentFragmentView()?.let { collectFocusableItems(it) } ?: return
        selectedControl(items)?.performClick()
    }

    /** "Back / cancel" via the standard back dispatcher (routed through [registerDoubleBackToExit]). */
    private fun goBack() {
        onBackPressedDispatcher.onBackPressed()
    }

    private var lastBackAt = 0L

    /** On the main screen a single Back — hardware button or head-tilt-left — doesn't exit: it warns,
     *  and only a second Back within 2 s actually leaves the app.
     *  Registered without a lifecycle owner: with one it is added again at every start, on top of the
     *  pages' own callbacks, and Back would exit instead of going up a folder. */
    private fun registerDoubleBackToExit() {
        onBackPressedDispatcher.addCallback(object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val now = android.os.SystemClock.elapsedRealtime()
                if (now - lastBackAt in 1..2000) {
                    finish()
                } else {
                    lastBackAt = now
                    menuPresentation?.showGesture(MenuMirrorPresentation.Hint.BACK, "↩ ×2")
                    android.widget.Toast.makeText(
                        this@MainActivity, R.string.press_back_again_to_exit, android.widget.Toast.LENGTH_SHORT
                    ).show()
                }
            }
        })
    }

    private fun startGestureLoop() {
        gestureHandler.removeCallbacks(gestureTick)
        pitchDir = 0; yawDir = 0; pitchFireNs = 0L; yawFireNs = 0L
        headLean.reset()
        lastImuNs = 0L
        imuAskEvery = IMU_ASK_TICKS
        imuAskIn = IMU_ASK_TICKS
        glasses.setImuStreaming(true, imuOwner)   // start the IMU only while the head-gesture menu is shown
        gestureHandler.post(gestureTick)
    }

    private fun stopGestureLoop() {
        gestureHandler.removeCallbacks(gestureTick)
        glasses.setImuStreaming(false, imuOwner)  // stop the IMU when the menu goes away — no idle drain
    }

    private fun fmtMs(ms: Long): String {
        val s = (ms / 1000).coerceAtLeast(0)
        return "%d:%02d".format(s / 60, s % 60)
    }

    private fun updateGlassesMenu() {
        val item = glassesMenuItem ?: return
        // Always visible, always enabled. The previous "disable during playback" rule was
        // over-cautious — switching the panel between 2D and 3D SBS mid-clip works fine on
        // XREAL once the player re-negotiates the output, and it's specifically useful while
        // playback is running.
        item.isVisible = true
        item.isEnabled = true
        // Show the current mode as a chip ("3D 90Hz" / "2D 60Hz") next to the icon, but only for
        // connected XREAL glasses (the brand we actually switch); otherwise just the icon.
        val connected = glasses.currentState() == GlassesController.ConnectionState.Connected &&
            glasses.supportsRemoteSwitch()
        // The swap-eyes switch to the left of this item follows the chip: on screen only while the
        // chip would read "3D …" (see StereoEyeSwap.toggleShown).
        updateSwapEyesMenu(
            shown = StereoEyeSwap.toggleShown(
                glassesSwitchable = connected,
                in3d = connected && GlassesProtocol.is3DMode(glasses.lastMode())
            )
        )
        val tv = item.actionView?.findViewById<android.widget.TextView>(R.id.tvGlassesMode) ?: return
        if (connected) {
            // VITURE, RayNeo and Rokid are plain 2D/3D toggles here (no Hz variants exposed), so
            // drop the frequency.
            val brand = glasses.currentBrand()
            tv.text = if (brand == GlassesController.Brand.VITURE || brand == GlassesController.Brand.RAYNEO ||
                brand == GlassesController.Brand.ROKID)
                (if (GlassesProtocol.is3DMode(glasses.lastMode())) "3D" else "2D")
            // As in the picker, but the chip has no room for more than "3D 90 Hz".
            else glasses.modeLabel(this, glasses.lastMode()).replace(" SBS", "")
            tv.visibility = View.VISIBLE
        } else if (DisplayUtils.isPrimaryUltraWide(this)) {
            // No control channel, but the screen itself is 32:9: the glasses are in 3D mode.
            tv.text = "3D"
            tv.visibility = View.VISIBLE
        } else {
            tv.visibility = View.GONE
        }
    }

    /**
     * The swap-eyes switch (see [StereoEyeSwap]): shown only while the glasses-mode chip beside it
     * reads "3D …", lit while on. The icon says which image each eye is being given — left red,
     * right blue, or the other way round — and both states are named for a screen reader.
     */
    private fun updateSwapEyesMenu(shown: Boolean) {
        val item = swapEyesMenuItem ?: return
        item.isVisible = shown
        val on = StereoEyeSwap.isEnabled(this)
        val description = getString(if (on) R.string.swap_eyes_on else R.string.swap_eyes_off)
        item.title = description
        val view = item.actionView ?: return
        view.isActivated = on
        view.contentDescription = description
        // White, like the glasses icon beside it (the bar's own tint would paint the lenses too).
        view.findViewById<android.widget.ImageView>(R.id.ivSwapEyes)?.setImageDrawable(
            StereoEyeSwapIcon.build(this, swapped = on, frameColor = android.graphics.Color.WHITE)
        )
    }

    private fun toggleSwapEyes() {
        StereoEyeSwap.setEnabled(this, !StereoEyeSwap.isEnabled(this))
        // A film already on the glasses behind this screen: its next frame is the other way round.
        PlayerActivity.currentInstance?.applySwapEyesPreference()
        updateSwapEyesMenu(shown = swapEyesMenuItem?.isVisible == true)
    }

    private fun showGlassesModePicker() {
        when (glasses.currentState()) {
            GlassesController.ConnectionState.NeedsPermission -> {
                // Don't leave the user at a dead toast: re-fire the system permission prompt
                // (or, if the grant actually exists already, finish the SDK bring-up).
                glasses.requestPermissionAgain()
                Toast.makeText(this, R.string.glasses_needs_permission, Toast.LENGTH_SHORT).show()
                return
            }
            GlassesController.ConnectionState.Disconnected -> {
                // A companion device (Pocket TV and similar) has the glasses as its own screen and
                // may expose no USB control channel for them, so "not found" would be misleading.
                val companion = TvFocus.isTelevision(this) || DisplayUtils.isPrimaryUltraWide(this)
                com.teleteh.xplayer2.ui.Sbs3dDialog.builder(this)
                    .setTitle(R.string.glasses_mode_title)
                    .setMessage(
                        if (companion) getString(R.string.glasses_not_connected_companion)
                        else getString(R.string.glasses_not_connected, GlassesController.supportedBrands())
                    )
                    .setPositiveButton(android.R.string.ok, null)
                    .show()
                return
            }
            GlassesController.ConnectionState.Connected -> Unit
        }

        // Detected glasses we don't drive: RayNeo self-manages 2D/3D via the temple buttons (tell the
        // user how); other brands would need a closed-source SDK we don't bundle.
        if (glasses.isSelfManaged()) {
            com.teleteh.xplayer2.ui.XbxGuide.show(this, glasses.modelLabel(), offerHide = false)
            return
        }
        if (!glasses.supportsRemoteSwitch()) {
            val brand = glasses.currentBrand()?.name ?: getString(R.string.glasses_fallback_name)
            val model = glasses.currentModel().orEmpty()
            val message = if (glasses.currentBrand() == GlassesController.Brand.RAYNEO)
                getString(R.string.glasses_rayneo_manual)
            else getString(R.string.glasses_brand_unsupported, brand)
            com.teleteh.xplayer2.ui.Sbs3dDialog.builder(this)
                .setTitle("$brand $model".trim())
                .setMessage(message)
                .setPositiveButton(android.R.string.ok, null)
                .show()
            return
        }

        val items = glasses.offeredModes().map { it to glasses.modeLabel(this, it) }
        val labels = items.map { it.second }.toTypedArray()
        // Highlight the mode the user last chose. The controller persists it and re-asserts it
        // on the glasses on every (re)connect, so the picker and the hardware stay in sync
        // instead of snapping back to the 2D power-on default after unplug/replug.
        // Title shows the CURRENT mode; the list items just send commands — no per-item selection
        // dots (some glasses lack certain modes, and we don't keep a remembered selection any more).
        val currentLabel = items.firstOrNull { it.first == glasses.lastMode() }?.second
        com.teleteh.xplayer2.ui.Sbs3dDialog.builder(this)
            .setTitle(currentLabel?.let { getString(R.string.glasses_mode_current, it) }
                ?: getString(R.string.glasses_mode_title))
            .setItems(labels) { dialog, which ->
                val (mode, label) = items[which]
                // setDisplayMode is async (does blocking USB I/O off the main thread — see its
                // doc) — dismiss the picker right away and let the Toast land whenever the result
                // callback fires, instead of blocking this click handler on the USB round-trip.
                glasses.setDisplayMode(mode) { ok ->
                    if (isFinishing || isDestroyed) return@setDisplayMode
                    if (ok) {
                        Toast.makeText(this, label, Toast.LENGTH_SHORT).show()
                        // The write can silently fail to take on the panel — re-query the ACTUAL mode
                        // shortly after so the toolbar chip reflects reality, not just what we sent.
                        android.os.Handler(mainLooper).postDelayed({ glasses.refreshDisplayMode() }, 400)
                    } else if (glasses.currentBrand() == GlassesController.Brand.RAYNEO &&
                        glasses.requestRayneoControl(mode)) {
                        // RayNeo opens lazily: this is the first switch, so we ask for USB access now and
                        // the chosen mode is applied once it's granted. (Plugging the glasses in stays
                        // silent — no auto-prompt — by design.)
                        Toast.makeText(this, label, Toast.LENGTH_SHORT).show()
                    } else if (glasses.currentBrand() == GlassesController.Brand.RAYNEO) {
                        // USB toggle unavailable (e.g. Android won't surface the HID interface while DP
                        // video is active) — fall back to the physical temple-button way, which always works.
                        com.teleteh.xplayer2.ui.Sbs3dDialog.builder(this)
                            .setMessage(R.string.glasses_rayneo_manual)
                            .setPositiveButton(android.R.string.ok, null)
                            .show()
                    } else {
                        Toast.makeText(this, R.string.glasses_send_failed, Toast.LENGTH_SHORT).show()
                    }
                }
                dialog.dismiss()
            }
            .setNegativeButton(R.string.common_cancel, null)
            .show()
    }

    companion object {
        /** Between the floating bar and the lower edge of the screen. */
        private const val BAR_GAP_DP = 12

        /** Which page to land on — see [selectTabFromIntent]. */
        const val EXTRA_TAB = "com.teleteh.xplayer2.extra.TAB"

        /** PC Link's own page, third in [com.teleteh.xplayer2.ui.MainPagerAdapter]. */
        const val TAB_PC_MIRROR = MainPages.PC_MIRROR

        /** How often the menu asks for the IMU again, in 50 ms gesture ticks: 2 s, up to 30 s. */
        private const val IMU_ASK_TICKS = 40
        private const val IMU_ASK_MAX_TICKS = 600
        private const val CONTENT_TICKS = 10
        /** Without readings for this long, the glasses menu stops offering the head as a control. */
        private const val HEAD_LOST_NS = 2_000_000_000L
        private const val MENU_RECHECK_MS = 500L
        private const val MENU_MAX_RETRIES = 6

        /**
         * Exposed for [com.teleteh.xplayer2.player.PlayerActivity] / RemoteControlActivity so
         * the Lazy-3D feature can reuse the live USB connection MainActivity already owns
         * (it's where glasses permission and interface claims happen).
         */
        @Volatile var glassesControllerForPlayback: GlassesController? = null
            internal set
    }
}