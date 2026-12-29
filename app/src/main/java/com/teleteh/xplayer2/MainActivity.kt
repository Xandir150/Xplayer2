package com.teleteh.xplayer2

import com.teleteh.xplayer2.ui.util.AppNotice
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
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
import com.teleteh.xplayer2.player.GlassesScreen
import com.teleteh.xplayer2.player.GlassesStage
import com.teleteh.xplayer2.data.depth.DepthModelManager
import com.teleteh.xplayer2.data.glasses.GlassesController
import com.teleteh.xplayer2.ui.MainPages
import com.teleteh.xplayer2.ui.util.TvFocus
import com.teleteh.xplayer2.data.glasses.GlassesProtocol
import com.teleteh.xplayer2.data.glasses.XrealOneController
import com.teleteh.xplayer2.databinding.ActivityMainBinding
import com.teleteh.xplayer2.player.PlayerActivity
import com.teleteh.xplayer2.player.PlayerLink
import com.teleteh.xplayer2.player.StereoEyeSwap
import com.teleteh.xplayer2.player.StereoEyeSwapDialog
import com.teleteh.xplayer2.player.StereoEyeSwapIcon
import com.teleteh.xplayer2.data.RecentEntry
import com.teleteh.xplayer2.player.MenuMirrorPresentation
import com.teleteh.xplayer2.ui.MainPagerAdapter
import com.teleteh.xplayer2.ui.glasses.HeadMenu
import com.teleteh.xplayer2.ui.recent.RecentAdapter
import com.teleteh.xplayer2.ui.recent.SourceIcon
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
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import com.teleteh.xplayer2.ui.util.GamePad

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val glasses: GlassesController by lazy { sharedGlasses(this) }
    private var glassesMenuItem: MenuItem? = null
    // The swap-eyes switch just left of it — see updateSwapEyesMenu.
    private var swapEyesMenuItem: MenuItem? = null
    private var swapEyesDialog: android.app.Dialog? = null

    /** Our page on the glasses in 3D mode, see [HeadMenu]. */
    private lateinit var headMenu: HeadMenu
    private val displayManager: DisplayManager? by lazy { getSystemService(DisplayManager::class.java) }
    // The history as the glasses show it, and the phone's list it was made from.
    private var historyRows: List<MenuMirrorPresentation.Row> = emptyList()
    private var historyFilms: List<RecentEntry> = emptyList()
    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = glasses.refreshDisplayMode()
        override fun onDisplayRemoved(displayId: Int) = Unit
        override fun onDisplayChanged(displayId: Int) {
            // The panel just renegotiated its mode (this fires on the exact "external display
            // connected/changed" event, e.g. right after a manual switch causes it to re-EDID) —
            // the toolbar chip was otherwise only catching up on the NEXT onResume/onStart, so a
            // switch could sit stale until the user backgrounded and returned. Small delay: the
            // MCU needs a moment after a mode change before it answers a read query correctly.
            android.os.Handler(mainLooper).postDelayed({ glasses.refreshDisplayMode() }, 300)
        }
    }
    private val glassesPageCallback = object : ViewPager2.OnPageChangeCallback() {
        override fun onPageSelected(position: Int) {
            // Every page pages by swipe. The two that host swipe-to-delete rows take the
            // gesture only for the row under the finger — see PagerSwipeGate — rather than the
            // whole page giving paging up, which is what left the empty space below the last row
            // doing nothing at all.
            binding.viewPager.isUserInputEnabled = true
            headMenu.refresh()
        }
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // A film opened from another app is in that app's task, and then we are the root of our own.
        val overPlayer = !isTaskRoot || (PlayerLink.player != null &&
            (intent?.flags ?: 0) and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0)
        if (savedInstanceState == null && overPlayer &&
            intent?.action == android.hardware.usb.UsbManager.ACTION_USB_DEVICE_ATTACHED
        ) {
            // Plugging in the glasses starts a new instance on top of whatever the app is showing,
            // which stopped the film. The screen below hears about the glasses itself, except a
            // player opened from another app: nothing has made a controller for it yet.
            glasses
            val film = PlayerLink.player
            film?.acquireGlasses()
            // Its task was covered by ours, and the library in ours would end the film.
            if (film?.isShownOutside(taskId) == true) moveTaskToBack(true)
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
        // The pager's own list could hold the focus: nothing showed where it was, or the system
        // washed every page grey, and no arrow led from there to a film.
        viewPager.getChildAt(0).isFocusable = false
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
        }
        prepareForKeys()
        if (useBottomNav) {
            binding.root.viewTreeObserver.addOnTouchModeChangeListener { touch -> if (!touch) startOnPage() }
        }
        // Touch screen or not: a phone may have a keyboard or a remote as well.
        keepFocusOnPage(viewPager)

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

        // The first copy, or a newly published one. Never over a metered or unknown network.
        DepthModelManager.keepCurrent(this)
        registerDoubleBackToExit()
        headMenu = HeadMenu.attach(this, headMenuPage)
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

    // --- Android TV / D-pad keyboard navigation ---
    private fun keepFocusOnPage(pager: ViewPager2) {
        pager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) = TvFocus.keepOnPage(pager, position)
        })
        (pager.getChildAt(0) as? RecyclerView)?.addOnChildAttachStateChangeListener(
            object : RecyclerView.OnChildAttachStateChangeListener {
                override fun onChildViewAttachedToWindow(view: View) = TvFocus.keepOnPage(pager)
                override fun onChildViewDetachedFromWindow(view: View) = Unit
            },
        )
    }

    /** For the remote of a TV, and on a phone for a keyboard or a game controller. */
    private fun prepareForKeys() {
        supportFragmentManager.registerFragmentLifecycleCallbacks(
            object : FragmentManager.FragmentLifecycleCallbacks() {
                override fun onFragmentViewCreated(fm: FragmentManager, f: Fragment, v: View, state: Bundle?) {
                    TvFocus.applyToButtons(v)
                    // The first arrow key after a touch lands on the films too, not on the toolbar.
                    v.findViewById<View>(R.id.rvRecent)?.isFocusedByDefault = true
                    v.findViewById<View>(R.id.rvFiles)?.isFocusedByDefault = true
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

    /** The app opens on the last film, not on the toolbar of a TV or on the bar of a phone. */
    private var focusPlaced = false

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // The room for the keyboard depends on whose keyboard it is.
        ViewCompat.requestApplyInsets(binding.foldBrowser)
        if (!hasFocus || focusPlaced) return
        focusPlaced = true
        // On a phone [startOnPage] may take it back: a system question can cover the window at once.
        if (useBottomNav) return startOnPage()
        // The system has given the focus to the toolbar by now. The page is laid out a frame later.
        binding.viewPager.post {
            val page = currentFragmentView()
            if (page != null && !page.isInTouchMode && !page.hasFocus()) focusFirstVisibleControl(page)
        }
    }

    /** With keys or a controller on a phone: the first arrow would find the bar of an empty page. */
    private fun startOnPage() {
        binding.viewPager.post {
            val page = currentFragmentView() ?: return@post
            val placed = page.isInTouchMode || page.hasFocus() || currentFocus is android.widget.EditText
            if (placed) return@post
            if (hasWindowFocus()) markFirst(binding.viewPager.currentItem) else focusPlaced = false
        }
    }

    /** L1 and R1 go from section to section, and B goes up, closes, but never leaves the app. */
    private fun onGamePad(event: KeyEvent): Boolean {
        if (!GamePad.sent(event)) return false
        val first = event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0
        when (event.keyCode) {
            KeyEvent.KEYCODE_BUTTON_L1 -> if (first) stepSection(-1)
            KeyEvent.KEYCODE_BUTTON_R1 -> if (first) stepSection(1)
            KeyEvent.KEYCODE_BUTTON_B -> {
                // Unanswered, it becomes the Back that closes the keyboard.
                val insets = ViewCompat.getRootWindowInsets(binding.root)
                if (insets?.isVisible(WindowInsetsCompat.Type.ime()) == true) return false
                if (first) {
                    backStaysInApp = true
                    onBackPressedDispatcher.onBackPressed()
                    backStaysInApp = false
                }
            }
            else -> return false
        }
        return true
    }

    private var backStaysInApp = false

    private fun stepSection(way: Int) {
        val pager = binding.viewPager
        val page = pager.currentItem + way
        if (page !in 0 until (pager.adapter?.itemCount ?: 0)) return
        pager.setCurrentItem(page, false)
        pager.post { markFirst(page) }
    }

    /** True while the marking goes to another section, and not because of a wish to type there. */
    var isSteppingSection = false
        private set

    /** The page is laid out a frame later, and some lists fill themselves later still. */
    private fun markFirst(page: Int, tries: Int = MARK_TRIES) {
        val pager = binding.viewPager
        if (isDestroyed || pager.currentItem != page) return
        val view = currentFragmentView()
        // Meanwhile a finger or a key has gone its own way.
        if (tries < MARK_TRIES && view != null && (view.isInTouchMode || view.hasFocus())) return
        isSteppingSection = true
        // After a touch nothing would be marked.
        if (view != null && view.isInTouchMode) view.requestFocusFromTouch()
        val marked = view != null && focusFirstVisibleControl(view, typing = false)
        isSteppingSection = false
        if (!marked && tries > 0) pager.postDelayed({ markFirst(page, tries - 1) }, 50)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (onGamePad(event)) return true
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

    /** With [typing] a page that begins with a text field starts on it, else on what comes after. */
    private fun focusFirstVisibleControl(fragmentView: View, typing: Boolean = true): Boolean {
        // Files starts on its first film; its button stands under the list.
        val films = fragmentView.findViewById<RecyclerView>(R.id.rvFiles)
        if (films != null && films.isShown) {
            for (i in 0 until films.childCount) {
                val child = films.getChildAt(i)
                if (isActuallyFocusable(child) && child.requestFocus()) return true
            }
        }
        val fields = if (typing) listOf(R.id.etUrl, R.id.btnOpenUrl) else emptyList()
        (fields + listOf(R.id.btnOpenFile, R.id.btnHughey, R.id.btnOpenRemote)).forEach { id ->
            val control = fragmentView.findViewById<View>(id)
            if (control != null && isActuallyFocusable(control) && control.requestFocus()) return true
        }
        val recycler = fragmentView.findViewById<RecyclerView>(R.id.rvRecent)
            ?: fragmentView.findViewById<RecyclerView>(R.id.rvNetwork)
            ?: fragmentView.findViewById<RecyclerView>(R.id.rvPairedPcs)
        if (recycler != null && recycler.isShown) {
            for (i in 0 until recycler.childCount) {
                // The first card of PC-Mirror is not a stop itself; its button is.
                val child = recycler.getChildAt(i)
                val start = child.findViewById<View>(R.id.btnHeroConnect) ?: child
                if (isActuallyFocusable(start) && start.requestFocus()) return true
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
        // The system draws this question once, across both eyes. It waits for an ordinary screen.
        if (com.teleteh.xplayer2.ui.Sbs3dDialog.isUltraWide(this)) return false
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
        swapEyesMenuItem?.actionView?.setOnClickListener { showSwapEyes() }
        updateGlassesMenu()
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean = when (item.itemId) {
        R.id.menu_glasses -> {
            showGlassesModePicker()
            true
        }
        R.id.menu_swap_eyes -> {
            showSwapEyes()
            true
        }
        else -> super.onOptionsItemSelected(item)
    }

    private val glassesListener = GlassesController.Listener { _, _ ->
        updateGlassesMenu()
        // xbx a01 / a01+: say how to turn on 3D with the glasses' own button, once per plug-in.
        com.teleteh.xplayer2.ui.XbxGuide.maybeShowOnConnect(this, glasses)
    }
    override fun onStart() {
        super.onStart()
        glasses.setListener(glassesListener)
        glasses.register()
        // Ask the panel what mode it's ACTUALLY in (not what we last remember sending) — covers
        // app restart and this screen being (re)entered while already connected.
        glasses.refreshDisplayMode()
        displayManager?.registerDisplayListener(displayListener, null)
        binding.viewPager.registerOnPageChangeCallback(glassesPageCallback)
    }

    override fun onStop() {
        super.onStop()
        // A newer instance may have started already, and then both are its own.
        glasses.clearListener(glassesListener)
        glasses.unregister()
        displayManager?.unregisterDisplayListener(displayListener)
        binding.viewPager.unregisterOnPageChangeCallback(glassesPageCallback)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // Where the glasses are the only screen, their 2D/3D button changes our width in place.
        updateGlassesMenu()
    }

    override fun onResume() {
        super.onResume()
        // Whichever way the user got here, going to the library ends the film on the glasses.
        GlassesStage.endFilm()
        // PlayerActivity might have come and gone in the background; re-evaluate enabled state.
        updateGlassesMenu()
        headMenu.refresh()
        // Re-query the panel's actual mode every time this screen becomes visible again — e.g. the
        // user switched via the head-gesture menu or PlayerActivity while we were backgrounded, or
        // the glasses were unplugged/replugged (which resets the panel to 2D).
        glasses.refreshDisplayMode()
        // And finish any half-done bring-up we already have permission for (e.g. the VITURE SDK
        // grant landed while we were paused behind the system dialog). Never prompts.
        glasses.reprobeIfPermitted()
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

    /** What the glasses show of us: the current tab and its rows. */
    private val headMenuPage = object : HeadMenu.Page {
        override val title: CharSequence get() = tabTitle(binding.viewPager.currentItem)
        override val turns get() = true

        override fun content(): View? = currentFragmentView()

        /**
         * An address is typed on the phone, and a file is chosen there: the system's picker takes the
         * head's menu away. "Open" is a choice once there is an address.
         */
        override fun offers(control: View): Boolean = when {
            control is EditText || control.id == R.id.btnOpenFile || control.id == R.id.btnRecentOpen -> false
            // Removing a computer or a source, and a web page, are done on the phone.
            control.id == R.id.btnHeroForget || control.id == R.id.btnRemove || control.id == R.id.btnGetLink -> false
            control.id == R.id.btnOpenUrl ->
                !currentFragmentView()?.findViewById<EditText>(R.id.etUrl)?.text.isNullOrBlank()
            else -> true
        }

        /**
         * The head starts on what opens something: the button of the computer last used, else the
         * first row that is not one for adding.
         */
        override fun start(controls: List<View>): View? =
            controls.firstOrNull { it.id == R.id.btnHeroConnect }
                ?: controls.firstOrNull {
                    it.parent is RecyclerView &&
                        !(it.id == R.id.cardRow && it.findViewById<View>(R.id.tvSubtitle)?.visibility == View.GONE)
                }
                ?: controls.firstOrNull()

        /** The history with all its films and what is known of them, not only what fits on the phone. */
        override fun rows(): Pair<List<MenuMirrorPresentation.Row>, Int>? {
            val page = currentFragmentView()
            val empty = page?.findViewById<View>(R.id.emptyRecent)?.isShown == true
            if (binding.viewPager.currentItem != MainPages.RECENT || empty) return null
            val list = page?.findViewById<RecyclerView?>(R.id.rvRecent)
            // The films of the phone's list as it is now: one may be deleted there, or brought back.
            val films = (list?.adapter as? RecentAdapter)?.currentList.orEmpty()
            if (films !== historyFilms) {
                historyRows = films.map(::historyRow)
                historyFilms = films
            }
            val row = list?.focusedChild ?: list?.let(headMenu::selectedIn)
            val at = if (row != null && row.parent === list) list.getChildAdapterPosition(row) else -1
            return historyRows to at.coerceAtLeast(0)
        }

        /** The modes of the glasses differ in their second line, and one of them is on. */
        override fun row(control: View): MenuMirrorPresentation.Row {
            // A film of Files: its name, not the mark on its picture.
            control.findViewById<TextView>(R.id.tvFileTitle)?.let { name ->
                return MenuMirrorPresentation.Row(
                    name.text.toString(), control.findViewById<TextView>(R.id.tvFileSubtitle)?.text?.toString(),
                )
            }
            // A source or a computer: what its second line says (connecting, not reachable).
            if (control.id == R.id.cardRow) {
                val second = control.findViewById<TextView>(R.id.tvSubtitle)?.takeIf { it.isShown }
                return MenuMirrorPresentation.Row(HeadMenu.labelOf(control), second?.text?.toString())
            }
            // The button of the first card of PC-Mirror: which computer it connects to.
            if (control.id == R.id.btnHeroConnect) {
                val name = (control.parent as? View)?.findViewById<TextView>(R.id.tvHeroName)?.text
                return MenuMirrorPresentation.Row(HeadMenu.labelOf(control), name?.toString())
            }
            val detail = control.findViewById<TextView>(R.id.tileDetail) ?: return super.row(control)
            val on = (control as? android.widget.Checkable)?.isChecked == true
            return MenuMirrorPresentation.Row(
                HeadMenu.labelOf(control), detail.text.toString(), chip = if (on) "✓" else null
            )
        }

        override fun note(): CharSequence? {
            val page = currentFragmentView() ?: return null
            fun text(id: Int) = page.findViewById<TextView>(id)?.takeIf { it.isShown }?.text?.ifBlank { null }
            return when (binding.viewPager.currentItem) {
                MainPages.RECENT ->
                    if (page.findViewById<View>(R.id.emptyRecent)?.isShown == true) getString(R.string.recent_empty) else null
                // Another file than those listed is chosen on the phone.
                MainPages.FILES -> if (page.findViewById<View>(R.id.rvFiles)?.isShown == true) null
                    else getString(R.string.head_menu_phone)
                // What the search is doing or has found, or the session of PC Link.
                else -> text(R.id.networkState) ?: text(R.id.tvSearching) ?: listOfNotNull(text(R.id.tvServerName), text(R.id.tvLinkState)).joinToString("\n").ifEmpty { null }
            }
        }

        /**
         * A history card takes focus in touch mode only while the glasses are used: otherwise a tap
         * would mark it instead of opening it. The head needs the focus to show its choice on the phone.
         */
        override fun beforeFocus(control: View) {
            val list = (control.parent as? RecyclerView)?.id
            if (list == R.id.rvRecent || list == R.id.rvFiles) control.isFocusableInTouchMode = true
        }

        override fun turn(delta: Int) {
            val vp = binding.viewPager
            val n = vp.currentItem + delta
            if (n in 0 until (vp.adapter?.itemCount ?: 0)) vp.currentItem = n
        }
    }

    private fun historyRow(e: RecentEntry): MenuMirrorPresentation.Row {
        val icon = SourceIcon.of(e.source).picture
        val chip = when {
            e.stereoMode == 2 || e.framePacking == 3 -> getString(R.string.menu_stereo_short)
            e.stereoMode == 1 || e.framePacking == 4 -> getString(R.string.remote_ou_to_sbs)
            else -> null
        }
        val status = when {
            e.completed -> getString(R.string.recent_completed)
            e.lastPositionMs > 0 -> getString(R.string.recent_position_prefix) + fmtMs(e.lastPositionMs)
            else -> null
        }
        val sub = listOfNotNull(status, e.durationMs.takeIf { it > 0 }?.let(::fmtMs)).joinToString(" / ")
        return MenuMirrorPresentation.Row(e.title, sub, icon, chip)
    }

    private var lastBackAt = 0L

    /** On the main screen a single Back — hardware button or head-tilt-left — doesn't exit: it warns,
     *  and only a second Back within 2 s actually leaves the app.
     *  Registered without a lifecycle owner: with one it is added again at every start, on top of the
     *  pages' own callbacks, and Back would exit instead of going up a folder. */
    private fun registerDoubleBackToExit() {
        onBackPressedDispatcher.addCallback(object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (backStaysInApp) return
                val now = android.os.SystemClock.elapsedRealtime()
                if (now - lastBackAt in 1..2000) {
                    finish()
                } else {
                    lastBackAt = now
                    headMenu.flash(MenuMirrorPresentation.Hint.BACK, "↩ ×2")
                    HeadMenu.tell(this@MainActivity, R.string.press_back_again_to_exit)
                }
            }
        })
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

    override fun onDestroy() {
        swapEyesDialog?.dismiss()
        super.onDestroy()
    }

    private fun showSwapEyes() {
        if (swapEyesDialog?.isShowing == true) return
        swapEyesDialog = StereoEyeSwapDialog.show(this) {
            // A film already on the glasses behind this screen: its next frame is the other way round.
            PlayerLink.player?.applySwapEyesPreference()
            updateSwapEyesMenu(shown = swapEyesMenuItem?.isVisible == true)
        }
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private fun showGlassesModePicker() {
        when (glasses.currentState()) {
            GlassesController.ConnectionState.NeedsPermission -> {
                // Don't leave the user at a dead toast: re-fire the system permission prompt
                // (or, if the grant actually exists already, finish the SDK bring-up).
                glasses.requestPermissionAgain()
                AppNotice.show(this, R.string.glasses_needs_permission, Toast.LENGTH_SHORT)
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
        // user how); the others have their own button or menu.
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
                GlassesScreen.keepRate()
                // setDisplayMode is async (does blocking USB I/O off the main thread — see its
                // doc) — dismiss the picker right away and let the Toast land whenever the result
                // callback fires, instead of blocking this click handler on the USB round-trip.
                glasses.setDisplayMode(mode) { ok ->
                    if (isFinishing || isDestroyed) return@setDisplayMode
                    if (ok) {
                        AppNotice.show(this, label, Toast.LENGTH_SHORT)
                        // The write can silently fail to take on the panel — re-query the ACTUAL mode
                        // shortly after so the toolbar chip reflects reality, not just what we sent.
                        android.os.Handler(mainLooper).postDelayed({ glasses.refreshDisplayMode() }, 400)
                    } else if (glasses.currentBrand() == GlassesController.Brand.RAYNEO &&
                        glasses.requestRayneoControl(mode)) {
                        // RayNeo opens lazily: this is the first switch, so we ask for USB access now and
                        // the chosen mode is applied once it's granted. (Plugging the glasses in stays
                        // silent — no auto-prompt — by design.)
                        AppNotice.show(this, label, Toast.LENGTH_SHORT)
                    } else if (glasses.currentBrand() == GlassesController.Brand.RAYNEO) {
                        // USB toggle unavailable (e.g. Android won't surface the HID interface while DP
                        // video is active) — fall back to the physical temple-button way, which always works.
                        com.teleteh.xplayer2.ui.Sbs3dDialog.builder(this)
                            .setMessage(R.string.glasses_rayneo_manual)
                            .setPositiveButton(android.R.string.ok, null)
                            .show()
                    } else {
                        AppNotice.show(this, R.string.glasses_send_failed, Toast.LENGTH_SHORT)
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

        /** How often to look for something to mark on a new page, 50 ms apart. */
        private const val MARK_TRIES = 20

        /** Which page to land on — see [selectTabFromIntent]. */
        const val EXTRA_TAB = "com.teleteh.xplayer2.extra.TAB"

        /** PC Link's own page, third in [com.teleteh.xplayer2.ui.MainPagerAdapter]. */
        const val TAB_PC_MIRROR = MainPages.PC_MIRROR

        /**
         * Exposed for [com.teleteh.xplayer2.player.PlayerActivity] / RemoteControlActivity so
         * the Lazy-3D feature can reuse the live USB connection MainActivity already owns
         * (it's where glasses permission and interface claims happen).
         */
        @Volatile var glassesControllerForPlayback: GlassesController? = null
            internal set

        /**
         * One per process: a second one (another screen, or a new instance of this activity after a
         * theme or language change) would claim the USB interfaces away from the player.
         */
        fun sharedGlasses(context: Context): GlassesController = glassesControllerForPlayback
            ?: GlassesController(context.applicationContext).also { glassesControllerForPlayback = it }
    }
}