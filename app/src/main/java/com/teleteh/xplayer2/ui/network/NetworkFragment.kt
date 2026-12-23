package com.teleteh.xplayer2.ui.network

import com.teleteh.xplayer2.ui.SbsFieldEntry
import com.teleteh.xplayer2.ui.util.AppNotice
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Bundle
import android.text.InputType
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.core.net.toUri
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.floatingactionbutton.FloatingActionButton
import com.teleteh.xplayer2.R
import com.teleteh.xplayer2.data.network.DlnaBrowser
import com.teleteh.xplayer2.data.network.DlnaDiscovery
import com.teleteh.xplayer2.data.network.Lan
import com.teleteh.xplayer2.data.network.LocalNetworkAccess
import com.teleteh.xplayer2.data.network.NetworkItem
import com.teleteh.xplayer2.data.network.SmbClient
import com.teleteh.xplayer2.data.network.SmbCredentials
import com.teleteh.xplayer2.data.network.SmbDiscovery
import com.teleteh.xplayer2.data.network.SmbStorage
import com.teleteh.xplayer2.data.network.WebSourceStore
import com.teleteh.xplayer2.data.network.WebSourceType
import com.teleteh.xplayer2.player.InternalLaunch
import com.teleteh.xplayer2.player.PlayerActivity
import com.teleteh.xplayer2.ui.MailCloudActivity
import com.teleteh.xplayer2.ui.VkClubActivity
import com.teleteh.xplayer2.ui.YaDiskActivity
import com.teleteh.xplayer2.ui.glasses.HeadMenu
import com.teleteh.xplayer2.ui.util.DisplayUtils
import com.teleteh.xplayer2.ui.util.SwipeToDelete
import com.teleteh.xplayer2.ui.util.TvFocus
import com.teleteh.xplayer2.ui.util.UndoBar
import com.teleteh.xplayer2.util.WebSourceClassifier
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

class NetworkFragment : Fragment(R.layout.fragment_network) {

    private lateinit var rv: RecyclerView
    private lateinit var adapter: NetworkAdapter
    private lateinit var smbStorage: SmbStorage
    private lateinit var webSourceStore: WebSourceStore
    private val items = mutableListOf<NetworkItem>()
    private val discovery = DlnaDiscovery()
    private val smbDiscovery = SmbDiscovery()
    private val dlnaBrowser = DlnaBrowser()
    private var multicastLock: WifiManager.MulticastLock? = null
    private var currentDlnaControlUrl: String? = null
    private var currentDlnaDeviceLocation: String? = null
    private var currentDlnaId: String? = null // the container on screen
    private val dlnaBackStack = ArrayDeque<String>() // container IDs
    private val smbClient by lazy { SmbClient(requireContext()) }
    private val navigation = FolderNavigation()
    private val discoveredDevices = mutableListOf<NetworkItem.DlnaDevice>()
    private val discoveredServers = mutableListOf<NetworkItem.SmbServer>()

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        smbStorage = SmbStorage(requireContext())
        webSourceStore = WebSourceStore(requireContext())

        val etUrl: EditText = view.findViewById(R.id.etUrl)
        val btnOpen: Button = view.findViewById(R.id.btnOpenUrl)
        rv = view.findViewById(R.id.rvNetwork)
        val fab: FloatingActionButton = view.findViewById(R.id.fabAddShare)
        TvFocus.prepareField(etUrl)

        adapter = NetworkAdapter(
            onClick = { item -> onItemClick(item) },
            onDelete = ::removeSource,
            onLongClick = ::confirmRemove,
        )
        rv.layoutManager = LinearLayoutManager(requireContext())
        rv.adapter = adapter
        rv.descendantFocusability = android.view.ViewGroup.FOCUS_AFTER_DESCENDANTS
        // Not a found server: it stays in the list, only its login goes. That is the button's work.
        fun swipeable(position: Int) = adapter.currentList.getOrNull(position)
            ?.takeIf { it is NetworkItem.SmbShare || it is NetworkItem.WebSource }
        SwipeToDelete.attach(
            rv, requireActivity().findViewById(R.id.viewPager), canDelete = { swipeable(it) != null }
        ) { swipeable(it)?.let(::removeSource) }

        // "Hughey" — a VK group's 3D films. Shown by default to those who have Russian among the
        // languages of the phone, first or not. To others it stays hidden until they "add" it by
        // typing `hughey` into the URL field below; the choice is persisted, like an added source.
        val btnHughey = view.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnHughey)
        val languages = resources.configuration.locales
        val readsRussian = (0 until languages.size()).any { languages[it].language == "ru" }
        val hugheyPrefs = requireContext().getSharedPreferences("hughey", Context.MODE_PRIVATE)
        fun refreshHughey() {
            btnHughey.visibility =
                if (readsRussian || hugheyPrefs.getBoolean("unlocked", false)) View.VISIBLE else View.GONE
        }
        refreshHughey()
        btnHughey.setOnClickListener {
            navigation.cancel()
            startActivity(Intent(requireContext(), VkClubActivity::class.java).apply {
                putExtra(VkClubActivity.EXTRA_OWNER_ID, "-225720479")
                putExtra(VkClubActivity.EXTRA_TITLE_FILTER, "3D")
                putExtra(VkClubActivity.EXTRA_TITLE, "Hughey")
                putExtra(
                    VkClubActivity.EXTRA_BOOSTY_URL,
                    "https://boosty.to/hugheyvr/bundle/f36c08bd-634e-49e9-bb7a-e2948c30d668?isFromShowcasePreview=true"
                )
            })
        }

        fun tryOpen(text: String?) {
            val raw = text?.trim()
            if (raw.isNullOrBlank()) {
                AppNotice.show(requireContext(), R.string.network_enter_url_error, Toast.LENGTH_SHORT)
                return
            }
            if (raw.equals("hughey", ignoreCase = true)) {
                // Magic word: reveal + remember the Hughey shortcut instead of treating it as a URL.
                hugheyPrefs.edit().putBoolean("unlocked", true).apply()
                refreshHughey()
                etUrl.setText("")
                AppNotice.show(requireContext(), R.string.network_hughey_added, Toast.LENGTH_SHORT)
                return
            }
            // Classify the link. Container types (VK playlist/group, Yandex Disk folder) are opened
            // in their browser AND remembered as a Sources row; single videos / direct links play as
            // before. (YaDisk folder-vs-file is settled inside YaDiskActivity — see EXTRA_REMEMBER_URL.)
            navigation.cancel()
            val kind = WebSourceClassifier.classify(raw)
            val intent = WebSourceClassifier.openIntent(requireContext(), raw, kind)
            if (intent != null) {
                startActivity(intent)
                etUrl.setText("")
                // A web source may have just been saved → refresh the list so its row shows now.
                if (WebSourceClassifier.isRememberedContainer(kind)) reloadShares()
                return
            }
            // Not a recognized container → play as today (single VK/OK video, direct file, HLS, …).
            val uri = normalizeToUri(raw)
            if (uri == null) {
                AppNotice.show(requireContext(), R.string.network_url_invalid, Toast.LENGTH_SHORT)
                return
            }
            val i = Intent(requireContext(), PlayerActivity::class.java)
            i.data = uri
            DisplayUtils.startOnBestDisplay(requireActivity(), i)
        }

        btnOpen.setOnClickListener { tryOpen(etUrl.text?.toString()) }
        btnOpen.isFocusable = true
        btnOpen.isFocusableInTouchMode = true
        btnOpen.isLongClickable = false
        btnOpen.setOnTouchListener { v, event ->
            if (event.action == MotionEvent.ACTION_UP) {
                v.requestFocus(); v.performClick(); true
            } else false
        }

        SbsFieldEntry.attach(etUrl)
        etUrl.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                tryOpen(etUrl.text?.toString())
                true
            } else false
        }
        fun clipboardUrl(): String? {
            val cm = requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager ?: return null
            val t = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)
                ?.coerceToText(requireContext())?.toString()?.trim()
            return t?.takeIf {
                it.startsWith("http://", true) || it.startsWith("https://", true) || it.startsWith("magnet:", true)
            }
        }
        etUrl.isFocusable = true
        etUrl.isFocusableInTouchMode = true
        etUrl.isLongClickable = true   // restore the paste context menu (was off → paste was blocked)
        etUrl.setOnTouchListener { v, event ->
            if (event.action == MotionEvent.ACTION_UP) {
                v.requestFocus()
                // Consuming the touch ourselves stops the IME auto-showing on some devices — pop it.
                if (!com.teleteh.xplayer2.ui.Sbs3dDialog.isUltraWide(v.context)) {
                    (v.context.getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager)
                        ?.showSoftInput(v, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
                }
                v.performClick(); true
            } else false
        }
        // Auto-paste a clipboard URL into the empty field on focus — covers the "can't paste / no
        // keyboard" case some devices hit; the user can still edit or clear it.
        etUrl.setOnFocusChangeListener { v, hasFocus ->
            // A tap on a row takes the focus and would leave the keyboard over the list.
            if (!hasFocus) {
                (v.context.getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager)
                    ?.hideSoftInputFromWindow(v.windowToken, 0)
            }
            if (hasFocus && etUrl.text.isNullOrEmpty()) {
                clipboardUrl()?.let { etUrl.setText(it); etUrl.setSelection(it.length) }
            }
        }

        fab.setOnClickListener { showAddSmbDialog() }
        fab.isFocusable = true
        fab.isFocusableInTouchMode = true
        fab.isLongClickable = false
        fab.setOnTouchListener { v, event ->
            if (event.action == MotionEvent.ACTION_UP) {
                v.requestFocus(); v.performClick(); true
            } else false
        }

        // Initial content: saved SMB shares
        reloadShares()

        // Start discovery with multicast lock
        startDiscovery()

        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, backCallback)
    }

    /**
     * Back navigation within SMB and DLNA. Enabled only while there is something to go back from and
     * this page is the one on screen: ViewPager2 keeps the other pages started.
     */
    private val backCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            // A load may have ended since the last update; then this press belongs to the activity.
            updateBack()
            if (!isEnabled) {
                requireActivity().onBackPressedDispatcher.onBackPressed()
                return
            }
            val control = currentDlnaControlUrl
            if (goingUpSince != 0L && navigation.loading) {
                // Restarting the load at every press would never let it fail. A quick second press is
                // ignored; after a while it means that the user has stopped waiting for the server.
                if (android.os.SystemClock.elapsedRealtime() - goingUpSince > UP_PATIENCE_MS) reloadShares()
            } else if (navigation.smb != null) {
                smbUp()
            } else if (control != null) {
                if (dlnaBackStack.isNotEmpty()) dlnaUp(control) else reloadShares()
            } else {
                // Still on the sources screen: Back cancels opening the root.
                navigation.cancel()
                updateBack()
            }
        }
    }
    private var onScreen = false

    /** When the current load began, if it goes up a folder; otherwise 0. */
    private var goingUpSince = 0L

    private fun updateBack() {
        backCallback.isEnabled = onScreen &&
            (navigation.smb != null || currentDlnaControlUrl != null || navigation.loading)
    }

    private fun navigate(up: Boolean = false, action: suspend CoroutineScope.() -> Unit) {
        goingUpSince = if (up) android.os.SystemClock.elapsedRealtime() else 0L
        navigation.navigate(viewLifecycleOwner.lifecycleScope, action)
        updateBack()
    }

    override fun onResume() {
        super.onResume()
        onScreen = true
        updateBack()
        // The search runs once per view otherwise, so a lost datagram or a device switched on later
        // would stay invisible until the screen is rebuilt. Look again when the tab comes back,
        // unless the last search was moments ago (onViewCreated starts one just before this runs).
        if (android.os.SystemClock.elapsedRealtime() - lastDiscoveryAt > REDISCOVERY_MIN_INTERVAL_MS) {
            startDiscovery()
        }
        // A web source (YaDisk folder, VK playlist/group) can be saved while we're away — notably
        // YaDiskActivity persists a folder only AFTER it confirms the listing, i.e. after we've
        // already returned from tryOpen(). Rebuild on return so the new row shows up. Skip while
        // browsing a DLNA device or an SMB share so we don't drop out of that view.
        if (atSources()) {
            rebuildInitialList()
        }
    }

    override fun onPause() {
        super.onPause()
        onScreen = false
        updateBack()
    }

    override fun onStop() {
        super.onStop()
        releaseMulticast()
    }

    private fun onItemClick(item: NetworkItem) {
        // ListAdapter can still display the previous folder until its background diff is ready.
        if (item !in items) return
        when (item) {
            is NetworkItem.SmbShare -> browseSmb(SmbFolder(item.uri))

            is NetworkItem.SmbServer -> browseSmb(SmbFolder(item.uri))

            is NetworkItem.SmbUp -> smbUp()

            is NetworkItem.SmbEntryItem -> {
                if (item.isDirectory) {
                    val parent = navigation.smb ?: return
                    browseSmb(SmbFolder(item.uri, parent))
                } else {
                    playMediaUrl(item.uri, item.title)
                }
            }

            is NetworkItem.DlnaUp -> {
                val control = currentDlnaControlUrl
                if (control != null && dlnaBackStack.isNotEmpty()) {
                    dlnaUp(control)
                } else {
                    reloadShares()
                }
            }

            is NetworkItem.DlnaDevice -> {
                // Resolve control URL and browse root
                browseDlnaDevice(item)
            }

            is NetworkItem.DlnaContainer -> {
                browseDlnaContainer(item)
            }

            is NetworkItem.DlnaMedia -> {
                // Play media url with better title from DIDL metadata
                playMediaUrl(item.url, item.title, item.artUrl)
            }

            is NetworkItem.WebSource -> openWebSource(item)
        }
    }

    /** Re-open a remembered container in the right browser, routed by its type. */
    private fun openWebSource(item: NetworkItem.WebSource) {
        navigation.cancel()
        when (item.type) {
            WebSourceType.YADISK_FOLDER ->
                startActivity(Intent(requireContext(), YaDiskActivity::class.java).apply {
                    putExtra(YaDiskActivity.EXTRA_PUBLIC_KEY, item.url)
                })

            WebSourceType.MAILRU_FOLDER ->
                startActivity(Intent(requireContext(), MailCloudActivity::class.java).apply {
                    // MailCloudActivity normalises a full share URL to its weblink.
                    putExtra(MailCloudActivity.EXTRA_PUBLIC_KEY, item.url)
                })

            WebSourceType.VK_PLAYLIST, WebSourceType.VK_GROUP -> {
                // Re-derive owner (+ playlist) from the saved URL so we don't store parsed ids.
                when (val kind = WebSourceClassifier.classify(item.url)) {
                    is WebSourceClassifier.Kind.VkPlaylist ->
                        startActivity(Intent(requireContext(), VkClubActivity::class.java).apply {
                            putExtra(VkClubActivity.EXTRA_OWNER_ID, kind.ownerId)
                            putExtra(VkClubActivity.EXTRA_PLAYLIST_ID, kind.playlistId)
                        })

                    is WebSourceClassifier.Kind.VkGroup ->
                        startActivity(Intent(requireContext(), VkClubActivity::class.java).apply {
                            putExtra(VkClubActivity.EXTRA_OWNER_ID, kind.ownerId)
                        })

                    else -> AppNotice.show(requireContext(), R.string.network_url_invalid, Toast.LENGTH_SHORT)
                }
            }
        }
    }

    private fun reloadShares() {
        val left = currentDlnaDeviceLocation
            ?: generateSequence(navigation.smb) { it.parent }.lastOrNull()?.uri
        navigation.reset()
        clearDlna()
        updateBack()
        fillInitialList()
        showFolder(left)
        showSearchState()
    }

    /**
     * Shows [items] as the folder just entered. Without this the focus stays on the row number it
     * had in the other folder. [left] is the key of the folder left on the way up.
     */
    private fun showFolder(left: String?) {
        val moveFocus = rv.hasFocus() && !rv.isInTouchMode
        val rows = items.toList()
        adapter.submitList(rows) {
            val index = rowToFocus(rows, left)
            if (!moveFocus || view == null || index < 0 || adapter.currentList != rows) return@submitList
            rv.scrollToPosition(index)
            rv.post { rv.findViewHolderForAdapterPosition(index)?.itemView?.requestFocus() }
        }
    }

    private fun clearDlna() {
        currentDlnaControlUrl = null
        currentDlnaDeviceLocation = null
        currentDlnaId = null
        dlnaBackStack.clear()
    }

    /** A vertical form of labelled text fields; returns the container and the fields in order. */
    private fun smbForm(vararg specs: Pair<Int, Int>): Pair<View, List<EditText>> {
        val ctx = requireContext()
        val pad = (16 * resources.displayMetrics.density).toInt()
        val container = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
        }
        val fields = specs.map { (hint, type) ->
            EditText(ctx).apply {
                setHint(hint)
                inputType = type
                setSingleLine()
                container.addView(this)
            }
        }
        return android.widget.ScrollView(ctx).apply { addView(container) } to fields
    }

    private fun showAddSmbDialog() {
        navigation.cancel()
        val ctx = requireContext()
        val text = InputType.TYPE_CLASS_TEXT
        val (form, f) = smbForm(
            R.string.network_smb_name to text,
            R.string.network_smb_uri to InputType.TYPE_TEXT_VARIATION_URI,
            R.string.network_smb_user to text,
            R.string.network_smb_password to (text or InputType.TYPE_TEXT_VARIATION_PASSWORD),
            R.string.network_smb_domain to text,
        )
        com.teleteh.xplayer2.ui.Sbs3dDialog.builder(ctx)
            .setTitle(R.string.network_add_share)
            .setView(form)
            .setNegativeButton(R.string.common_cancel, null)
            .setPositiveButton(R.string.common_add) { _, _ ->
                val name = f[0].text?.toString()?.trim().orEmpty()
                val uri = f[1].text?.toString()?.trim().orEmpty()
                if (name.isBlank() || !uri.startsWith("smb://", true)) {
                    AppNotice.show(ctx, R.string.error_invalid_input, Toast.LENGTH_SHORT)
                    return@setPositiveButton
                }
                smbStorage.addOrUpdate(name, uri)
                val host = SmbStorage.hostOf(uri)
                val user = f[2].text?.toString()?.trim().orEmpty()
                if (host != null && user.isNotEmpty()) {
                    smbStorage.saveCredentials(
                        host,
                        SmbCredentials(user, f[3].text?.toString().orEmpty(), f[4].text?.toString()?.trim().orEmpty())
                    )
                }
                reloadShares()
            }
            .show()
    }

    /** Dismissal abandons the proposed destination. A new navigation also closes this prompt. */
    private suspend fun promptSmbLogin(host: String): Boolean = suspendCancellableCoroutine { reply ->
        val text = InputType.TYPE_CLASS_TEXT
        val (form, f) = smbForm(
            R.string.network_smb_user to text,
            R.string.network_smb_password to (text or InputType.TYPE_TEXT_VARIATION_PASSWORD),
            R.string.network_smb_domain to text,
        )
        val saved = smbStorage.credentialsFor(host)
        f[0].setText(saved.user)
        f[2].setText(saved.domain)
        val dialog = com.teleteh.xplayer2.ui.Sbs3dDialog.builder(requireContext())
            .setTitle(getString(R.string.smb_login_title, host))
            .setView(form)
            .setNegativeButton(R.string.common_cancel, null)
            .setOnDismissListener { if (reply.isActive) reply.resume(false) }
            .setPositiveButton(android.R.string.ok) { _, _ ->
                if (!reply.isActive) return@setPositiveButton
                smbStorage.saveCredentials(
                    host,
                    SmbCredentials(
                        f[0].text?.toString()?.trim().orEmpty(),
                        f[1].text?.toString().orEmpty(),
                        f[2].text?.toString()?.trim().orEmpty()
                    )
                )
                reply.resume(true)
            }
            .show()
        reply.invokeOnCancellation { dialog.dismiss() }
    }

    /** [up]: [target] is the parent. If it doesn't open, the folder is left anyway, for the sources. */
    private fun browseSmb(target: SmbFolder, up: Boolean = false) {
        val left = if (up) navigation.smb?.uri else null
        navigate(up) {
            val rows = try {
                val loaded = navigation.loadSmb(target, ::promptSmbLogin) { uri ->
                    withContext(Dispatchers.IO) {
                        val result = mutableListOf<NetworkItem>(NetworkItem.SmbUp)
                        smbClient.list(uri).filter { it.isDirectory || SmbClient.isMedia(it.name) }
                            .mapTo(result) { NetworkItem.SmbEntryItem(it.name, it.uri, it.isDirectory, it.size) }
                        result
                    }
                }
                if (loaded == null) {
                    if (up) reloadShares()
                    return@navigate
                }
                loaded
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // Throwable, not Exception: the SMB library can fail with an Error (a missing class
                // on some ROMs), and that should be a message, not a crash.
                ensureActive()
                val message = getString(R.string.smb_open_failed, e.message ?: e.javaClass.simpleName)
                HeadMenu.tell(requireContext(), message, Toast.LENGTH_LONG)
                if (up) reloadShares()
                return@navigate
            }
            clearDlna()
            items.clear()
            items.addAll(rows)
            showFolder(left)
        }
    }

    private fun smbUp() {
        val parent = navigation.smb?.parent
        if (parent == null) reloadShares() else browseSmb(parent, up = true)
    }

    @Volatile private var discovering = false
    /** Searches whose found devices are still being asked for their names. */
    private val readingDevices = java.util.concurrent.atomic.AtomicInteger()
    private var lastDiscoveryAt = 0L
    private var smbSearch: kotlinx.coroutines.Job? = null
    private var searchedNetworks = emptySet<String>()

    private fun startDiscovery() {
        lastDiscoveryAt = android.os.SystemClock.elapsedRealtime()
        val app = requireContext().applicationContext
        startSmbSearch(app)
        if (discovering) return
        discovering = true
        readingDevices.incrementAndGet()
        showSearchState()
        acquireMulticast()
        // The lock is only needed while replies can arrive; hold it for the search window and no
        // longer (it keeps the Wi-Fi radio out of its multicast-filtering power save).
        discovery.discover(viewLifecycleOwner.lifecycleScope, { Lan.all(app) }, onSearchEnded = {
            releaseMulticast()
            discovering = false
        }, onAllRead = {
            readingDevices.decrementAndGet()
            view?.post { showSearchState() }
        }) { device ->
            if (mergeDevice(discoveredDevices, device)) showDiscovered()
        }
    }

    /** Unlike the DLNA search it needs no multicast lock: all answers come to us alone. */
    private fun startSmbSearch(app: Context) {
        val scope = viewLifecycleOwner.lifecycleScope
        scope.launch {
            val lans = withContext(Dispatchers.IO) { Lan.all(app) }
            val here = lans.map { it.key }.toSet()
            if (smbSearch?.isActive == true && here == searchedNetworks) return@launch
            smbSearch?.cancel()
            searchedNetworks = here
            // A saved login is not for whatever has the same address on another network.
            if (discoveredServers.removeAll { it.network !in here }) showDiscovered()
            smbSearch = scope.launch {
                smbDiscovery.discover(lans) { server ->
                    withContext(Dispatchers.Main) {
                        if (server.network in searchedNetworks && mergeServer(discoveredServers, server)) showDiscovered()
                    }
                }
            }.also { it.invokeOnCompletion { view?.post { showSearchState() } } }
            showSearchState()
        }
    }

    /** The local network has just been allowed: whatever was searched before could not find much. */
    fun searchAgain() {
        val owner = viewLifecycleOwnerLiveData.value ?: return
        smbSearch?.cancel()
        smbDiscovery.forgetSweeps()
        owner.lifecycleScope.launch {
            while (discovering) delay(200)
            startDiscovery()
        }
    }

    /**
     * Only while the sources are on screen, not a folder. The list is rebuilt (rather than appended to)
     * so the order stays SMB, then DLNA, then web sources at the end.
     */
    private fun showDiscovered() {
        if (currentDlnaControlUrl == null && navigation.smb == null) rebuildInitialList()
    }

    /** An empty list says whether the search is still going on or has found nothing. */
    private fun showSearchState() {
        val state = view?.findViewById<TextView>(R.id.networkState) ?: return
        val empty = currentDlnaControlUrl == null && navigation.smb == null && items.isEmpty()
        state.visibility = if (empty) View.VISIBLE else View.GONE
        TvFocus.skipWhenEmpty(rv, empty)
        if (!empty) return
        val allowed = LocalNetworkAccess.isAllowed(state.context)
        state.setText(when {
            !allowed -> R.string.network_not_allowed
            readingDevices.get() > 0 || smbSearch?.isActive == true -> R.string.network_searching
            else -> R.string.network_nothing_found
        })
    }

    private fun confirmRemove(item: NetworkItem) {
        val title = when (item) {
            is NetworkItem.SmbShare -> getString(R.string.source_delete_confirm, item.name)
            is NetworkItem.WebSource -> getString(R.string.source_delete_confirm, item.title)
            is NetworkItem.SmbServer -> getString(R.string.smb_login_delete_confirm, item.name)
            else -> return
        }
        com.teleteh.xplayer2.ui.Sbs3dDialog.builder(requireContext())
            .setTitle(title)
            .setPositiveButton(R.string.delete) { _, _ -> removeSource(item) }
            .setNegativeButton(R.string.common_cancel, null)
            .show()
    }

    private fun removeSource(item: NetworkItem) {
        val position = adapter.currentList.indexOf(item)
        val restore: () -> Unit = when (item) {
            is NetworkItem.SmbShare -> smbStorage.remove(item.name)?.let { { smbStorage.restore(it) } }
            is NetworkItem.WebSource -> webSourceStore.remove(item.url)?.let { { webSourceStore.restore(it) } }
            is NetworkItem.SmbServer ->
                smbStorage.forgetCredentials(item.host)?.let { { smbStorage.restoreCredentials(item.host, it) } }
            else -> null
        } ?: return
        val text = getString(if (item is NetworkItem.SmbServer) R.string.smb_login_forgotten else R.string.recent_deleted)
        val activity = requireActivity()
        // It may be the very source that is being opened. And the shares also stand above the folders
        // of a media server: from there the list goes back to the sources.
        navigation.reset()
        clearDlna()
        updateBack()
        rebuildInitialList()
        UndoBar.show(
            activity, rv, position, text,
            whenEmpty = { view?.findViewById(R.id.fabAddShare) },
            undo = { shown ->
                restore()
                if (view != null && atSources()) rebuildInitialList(shown)
            },
        )
    }

    private fun atSources() = currentDlnaControlUrl == null && navigation.smb == null

    private fun rebuildInitialList(shown: () -> Unit = {}) {
        fillInitialList()
        adapter.submitList(items.toList()) { if (view != null) shown() }
        showSearchState()
    }

    private fun fillInitialList() {
        // Discovery may refresh this list while a share is opening. Do not cancel its request.
        // Order: SMB shares, SMB servers and DLNA devices found on the network, remembered web sources appended at the end.
        // PC Link used to be pinned to the top here as a static row; it has its own tab now
        // (PC-Mirror), which is both the way in and the remote for a running session — so this
        // list is media sources again, and there is one entrance to PC Link rather than two.
        items.clear()
        items.addAll(smbStorage.getAll())
        val sharedHosts = smbStorage.getAll().mapNotNull { SmbStorage.hostOf(it.uri) }
        discoveredServers.mapTo(items) {
            it.copy(hasLogin = it.host !in sharedHosts && !smbStorage.credentialsFor(it.host).isGuest)
        }
        items.addAll(discoveredDevices)
        items.addAll(webSourceStore.getAll())
    }

    private fun browseDlnaDevice(device: NetworkItem.DlnaDevice) {
        // Resolve control URL then browse root ("0")
        navigate {
            var control = dlnaBrowser.resolveContentDirectoryControlUrl(device.location)
            if (control == null) {
                // Fallbacks for common servers (e.g., MiniDLNA) when parsing fails
                try {
                    val base =
                        device.location.toUri().buildUpon().path("").build().toString().trimEnd('/')
                    val candidates = listOf("/ctl/ContentDir", "/upnp/control/content_directory")
                    for (c in candidates) {
                        val url = base + c
                        // Try a lightweight GET; many servers return 405 for GET on control, still proves endpoint exists
                        val ok = com.teleteh.xplayer2.util.Net.pingHttp(url)
                        if (ok) {
                            control = url; break
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                }
            }
            ensureActive()
            if (control == null) {
                HeadMenu.tell(requireContext(), R.string.dlna_not_found)
                return@navigate
            }
            browseAndShow(control, "0") {
                // Committed only once the root has loaded: a failed browse leaves the device list
                // as it was instead of an empty "inside the device" view.
                currentDlnaControlUrl = control
                currentDlnaDeviceLocation = device.location
                dlnaBackStack.clear()
            }
        }
    }

    private fun browseDlnaContainer(container: NetworkItem.DlnaContainer) {
        val control = currentDlnaControlUrl ?: container.controlUrl
        val here = container.parentId ?: "0"
        navigate {
            // The current folder goes on the back stack only if the child opens; otherwise Up would
            // lead to a folder we never left.
            browseAndShow(control, container.id) { dlnaBackStack.addLast(here) }
        }
    }

    /**
     * Goes to the folder on top of the back stack; the stack is popped only if it loads. If it doesn't,
     * the server is left altogether: staying would trap the user in a folder of an unreachable server.
     */
    private fun dlnaUp(control: String) {
        val parentId = dlnaBackStack.lastOrNull() ?: return
        navigate(up = true) {
            if (!browseAndShow(control, parentId, left = currentDlnaId) { dlnaBackStack.removeLast() }) reloadShares()
        }
    }

    /**
     * Browses [objectId] and shows it. [commit] updates the navigation state and runs only when this
     * is still the latest navigation and the browse succeeded, right before the list is built.
     * Errors are shown to the user, never turned into an empty folder. False if the browse failed.
     */
    private suspend fun browseAndShow(
        controlUrl: String,
        objectId: String,
        left: String? = null,
        commit: () -> Unit
    ): Boolean {
        run {
            val res = try {
                dlnaBrowser.browse(controlUrl, objectId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                if (isAdded) {
                    HeadMenu.tell(
                        requireContext(), getString(R.string.dlna_browse_failed, e.message ?: e.javaClass.simpleName)
                    )
                }
                return false
            }
            currentCoroutineContext().ensureActive()
            if (!isAdded) return true
            commit()
            currentDlnaId = objectId
            if (res.truncated) {
                HeadMenu.tell(requireContext(), R.string.dlna_list_truncated)
            }
            // Replace current DLNA list: show containers then items
            // Keep SMB shares at top
            val shares = smbStorage.getAll()
            val newList = mutableListOf<NetworkItem>()
            // If we are inside DLNA (and have a parent), add Up row first
            if (currentDlnaControlUrl != null && dlnaBackStack.isNotEmpty()) {
                newList.add(NetworkItem.DlnaUp)
            }
            newList.addAll(shares)
            val devLoc = currentDlnaDeviceLocation ?: ""
            res.containers.forEach {
                newList.add(
                    NetworkItem.DlnaContainer(
                        title = it.title,
                        id = it.id,
                        parentId = it.parentId,
                        deviceLocation = devLoc,
                        controlUrl = controlUrl
                    )
                )
            }
            res.items.forEach {
                newList.add(
                    NetworkItem.DlnaMedia(
                        title = it.title,
                        url = it.resUrl,
                        mime = it.mime,
                        deviceLocation = devLoc,
                        controlUrl = controlUrl,
                        artUrl = it.artUrl
                    )
                )
            }
            items.clear()
            items.addAll(newList)
            showFolder(left)
        }
        return true
    }

    private fun playMediaUrl(url: String, title: String? = null, posterUrl: String? = null) {
        navigation.cancel()
        try {
            val uri = Uri.parse(url)
            val i = Intent(requireContext(), PlayerActivity::class.java)
            i.data = uri
            if (!title.isNullOrBlank()) {
                i.putExtra(PlayerActivity.EXTRA_TITLE, title)
            }
            if (posterUrl != null) {
                InternalLaunch.mark(i)   // the player fetches a poster only when we ask
                i.putExtra(PlayerActivity.EXTRA_POSTER_URL, posterUrl)
            }
            DisplayUtils.startOnBestDisplay(requireActivity(), i)
        } catch (e: Exception) {
            HeadMenu.tell(requireContext(), getString(R.string.network_open_failed, e.message))
        }
    }

    @Synchronized
    private fun acquireMulticast() {
        if (multicastLock == null) {
            val wifi =
                requireContext().applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            multicastLock = wifi.createMulticastLock("xplayer2-ssdp").apply {
                setReferenceCounted(false)
                acquire()
            }
        }
    }

    @Synchronized
    private fun releaseMulticast() {
        multicastLock?.let {
            if (it.isHeld) it.release()
        }
        multicastLock = null
    }

    private fun normalizeToUri(raw: String): Uri? {
        // Accept http/https, content:// and file paths, and try to add scheme when missing
        val s = raw.trim()
        return try {
            when {
                s.startsWith("http://", true) || s.startsWith("https://", true) -> s.toUri()
                s.startsWith("content://", true) -> s.toUri()
                s.startsWith("file://", true) -> s.toUri()
                s.startsWith("/") -> Uri.fromFile(java.io.File(s))
                else -> {
                    // Try https by default
                    ("https://" + s).toUri()
                }
            }
        } catch (_: Throwable) {
            null
        }
    }
}

/** The folder that a row opens, as [rowToFocus] looks for it. */
private fun folderKey(row: NetworkItem): String? = when (row) {
    is NetworkItem.SmbShare -> row.uri
    is NetworkItem.SmbServer -> row.uri
    is NetworkItem.SmbEntryItem -> row.uri
    is NetworkItem.DlnaDevice -> row.location
    is NetworkItem.DlnaContainer -> row.id
    else -> null
}

/**
 * The row a remote should start at: on the way up the folder just left, otherwise the first thing in
 * the folder. The "up" row and the shares pinned above a media server's folders are not in it.
 * -1 when there are no rows.
 */
internal fun rowToFocus(rows: List<NetworkItem>, left: String?): Int {
    if (rows.isEmpty()) return -1
    if (left != null) rows.indexOfFirst { folderKey(it) == left }.takeIf { it >= 0 }?.let { return it }
    val inside = rows.indexOfFirst {
        it !is NetworkItem.SmbUp && it !is NetworkItem.DlnaUp && it !is NetworkItem.SmbShare
    }
    return maxOf(inside, 0)
}

/** A search this recent makes another one on resume pointless (the first is still listening). */
private const val REDISCOVERY_MIN_INTERVAL_MS = 8_000L

/** After this long, Back during a load that goes up a folder leaves for the sources at once. */
private const val UP_PATIENCE_MS = 2_000L

/**
 * Adds [found] to [known], or completes the entry of the same location: a device whose description
 * could not be read in one search may give its name in the next, and the other way round. False when
 * nothing changed.
 */
internal fun mergeDevice(
    known: MutableList<NetworkItem.DlnaDevice>,
    found: NetworkItem.DlnaDevice
): Boolean {
    val i = known.indexOfFirst { it.location == found.location }
    if (i < 0) return known.add(found)
    val old = known[i]
    val merged = old.copy(
        friendlyName = found.friendlyName.ifBlank { old.friendlyName },
        iconUrl = found.iconUrl ?: old.iconUrl
    )
    if (merged == old) return false
    known[i] = merged
    return true
}

/** The same for SMB servers, which are told apart by address. A name found once is not lost again. */
internal fun mergeServer(
    known: MutableList<NetworkItem.SmbServer>,
    found: NetworkItem.SmbServer
): Boolean {
    val i = known.indexOfFirst { it.host == found.host && it.network == found.network }
    if (i < 0) return known.add(found)
    val merged = if (found.name == found.host) found.copy(name = known[i].name) else found
    if (merged == known[i]) return false
    known[i] = merged
    return true
}
