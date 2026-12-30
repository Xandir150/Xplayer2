package com.teleteh.xplayer2.ui.network

import com.teleteh.xplayer2.player.PlayQueue
import com.teleteh.xplayer2.ui.SbsFieldEntry
import com.teleteh.xplayer2.ui.util.AppNotice
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Bundle
import android.text.InputType
import android.util.Log
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.annotation.StringRes
import androidx.core.net.toUri
import androidx.core.view.updatePadding
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.SimpleItemAnimator
import com.teleteh.xplayer2.R
import com.teleteh.xplayer2.data.mediaserver.FoundServer
import com.teleteh.xplayer2.data.mediaserver.MediaServerDiscovery
import com.teleteh.xplayer2.data.mediaserver.MediaServerStore
import com.teleteh.xplayer2.data.mediaserver.MediaServers
import com.teleteh.xplayer2.ui.mediaserver.MediaServerActivity
import com.teleteh.xplayer2.ui.mediaserver.SignInHandle
import com.teleteh.xplayer2.ui.mediaserver.showServerSignIn
import com.teleteh.xplayer2.data.network.DlnaBrowser
import com.teleteh.xplayer2.data.network.DlnaDiscovery
import com.teleteh.xplayer2.data.network.Lan
import com.teleteh.xplayer2.data.network.LocalNetworkAccess
import com.teleteh.xplayer2.data.network.NetworkItem
import com.teleteh.xplayer2.data.network.ServerReach
import com.teleteh.xplayer2.data.network.FtpAddress
import com.teleteh.xplayer2.data.network.FtpClient
import com.teleteh.xplayer2.data.network.SmbClient
import com.teleteh.xplayer2.data.network.SmbCredentials
import com.teleteh.xplayer2.data.network.SmbDiscovery
import com.teleteh.xplayer2.data.network.SmbStorage
import com.teleteh.xplayer2.data.network.WebSourceStore
import com.teleteh.xplayer2.data.network.WebSourceType
import com.teleteh.xplayer2.player.InternalLaunch
import com.teleteh.xplayer2.player.PlayerActivity
import com.teleteh.xplayer2.ui.VkClubActivity
import com.teleteh.xplayer2.ui.glasses.HeadMenu
import com.teleteh.xplayer2.ui.util.DisplayUtils
import com.teleteh.xplayer2.ui.util.SwipeToDelete
import com.teleteh.xplayer2.ui.util.TvFocus
import com.teleteh.xplayer2.ui.util.UndoBar
import com.teleteh.xplayer2.util.WebSourceClassifier
import java.io.IOException
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

class NetworkFragment : Fragment(R.layout.fragment_network) {

    private lateinit var rv: RecyclerView
    private lateinit var adapter: NetworkAdapter
    /** On a wide TV the first screen has a second column: what was found, and the links. */
    private lateinit var rvSide: RecyclerView
    private lateinit var sideAdapter: NetworkAdapter
    private var twoColumns = false
    /** The row being opened, by [folderKey], and the rows that did not open. */
    private var connectingKey: String? = null
    private var pendingShown: (() -> Unit)? = null
    private val failures = mutableMapOf<String, RowState>()
    private var navigationToken = 0
    private lateinit var smbStorage: SmbStorage
    private lateinit var webSourceStore: WebSourceStore
    private val items = mutableListOf<NetworkItem>()
    private val discovery = DlnaDiscovery()
    private val smbDiscovery = SmbDiscovery()
    private val dlnaBrowser = DlnaBrowser()
    private var multicastLock: WifiManager.MulticastLock? = null
    private var currentDlnaControlUrl: String? = null
    private var currentDlnaDeviceLocation: String? = null
    private var currentDlnaName: String? = null
    private var currentDlnaId: String? = null // the container on screen
    private val dlnaBackStack = ArrayDeque<String>() // container IDs
    /** The names of the open folder and of those above it, as long as [dlnaBackStack]. */
    private val dlnaFolders = ArrayDeque<String>()
    private val smbClient by lazy { SmbClient(requireContext()) }
    private val ftpClient by lazy { FtpClient(requireContext()) }
    private val navigation = FolderNavigation()
    private val discoveredDevices = mutableListOf<NetworkItem.DlnaDevice>()
    private val discoveredServers = mutableListOf<NetworkItem.SmbServer>()
    private val discoveredMediaServers = mutableListOf<FoundServer>()

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        smbStorage = SmbStorage(requireContext())
        webSourceStore = WebSourceStore(requireContext())

        val etUrl: EditText = view.findViewById(R.id.etUrl)
        val btnOpen: View = view.findViewById(R.id.btnOpenUrl)
        rv = view.findViewById(R.id.rvNetwork)
        rvSide = view.findViewById(R.id.rvNetworkSide)
        twoColumns = TvFocus.isTelevision(view.context) &&
            resources.configuration.screenWidthDp >= TWO_COLUMNS_FROM_DP
        TvFocus.prepareField(etUrl)

        fun list(list: RecyclerView): NetworkAdapter {
            val adapter = NetworkAdapter(::onItemClick, ::showSourceMenu, ::removeSource) {
                cancelNavigation()
                showAddShare(requireContext(), smbStorage) { added -> if (this.view != null) reloadShares(added) }
            }
            list.layoutManager = LinearLayoutManager(requireContext())
            list.adapter = adapter
            // Rows change their second line in place; a cross-fade would only blink.
            (list.itemAnimator as? SimpleItemAnimator)?.supportsChangeAnimations = false
            list.descendantFocusability = android.view.ViewGroup.FOCUS_AFTER_DESCENDANTS
            keepFocus(list)
            // Not a found server: it stays in the list, only its login goes. That is the menu's work.
            fun swipeable(position: Int) = adapter.itemAt(position)
                ?.takeIf { it is NetworkItem.SmbShare || it is NetworkItem.WebSource }
            SwipeToDelete.attach(
                list, requireActivity().findViewById(R.id.viewPager), canDelete = { swipeable(it) != null }
            ) { swipeable(it)?.let(::removeSource) }
            return adapter
        }
        adapter = list(rv)
        sideAdapter = list(rvSide)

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
            cancelNavigation()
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
            // before. (YaDisk folder-vs-file is settled inside CloudFolderActivity, which saves a folder only.)
            cancelNavigation()
            if (raw.startsWith("ftp://", ignoreCase = true)) {
                if (openFtp(raw)) etUrl.setText("")
                else AppNotice.show(requireContext(), R.string.network_url_invalid, Toast.LENGTH_SHORT)
                return
            }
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
            fun play() {
                val uri = normalizeToUri(raw)
                if (uri == null) {
                    AppNotice.show(requireContext(), R.string.network_url_invalid, Toast.LENGTH_SHORT)
                    return
                }
                val i = Intent(requireContext(), PlayerActivity::class.java)
                i.data = uri
                DisplayUtils.startOnBestDisplay(requireActivity(), i)
            }
            // The address of a server and nothing else may be a media server: it is asked first.
            if (MediaServerDiscovery.typedAddresses(raw).isEmpty()) play()
            else openTypedServer(raw, onNone = { play() }, onServer = { etUrl.setText("") })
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
                if (!com.teleteh.xplayer2.ui.util.Typing.needsOwnKeyboard(v.context)) {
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
            // Going through the sections with a controller is no wish to paste.
            val passing = (activity as? com.teleteh.xplayer2.MainActivity)?.isSteppingSection == true
            if (hasFocus && !passing && etUrl.text.isNullOrEmpty()) {
                clipboardUrl()?.let { etUrl.setText(it); etUrl.setSelection(it.length) }
            }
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
                cancelNavigation()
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

    /** [key]: the row that shows that it is being opened. */
    private fun navigate(up: Boolean = false, key: String? = null, action: suspend CoroutineScope.() -> Unit) {
        goingUpSince = if (up) android.os.SystemClock.elapsedRealtime() else 0L
        val token = ++navigationToken
        connectingKey = key
        key?.let(failures::remove)
        navigation.navigate(viewLifecycleOwner.lifecycleScope) {
            try {
                action()
            } finally {
                // A navigation that replaced this one has its own mark by now.
                if (token == navigationToken && connectingKey != null) {
                    connectingKey = null
                    render()
                }
            }
        }
        updateBack()
        render()
    }

    private fun cancelNavigation() {
        navigation.cancel()
        if (connectingKey == null) return
        connectingKey = null
        render()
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
        // CloudFolderActivity persists a folder only AFTER it confirms the listing, i.e. after we've
        // already returned from tryOpen(). Rebuild on return so the new row shows up. Skip while
        // browsing a DLNA device or an SMB share so we don't drop out of that view.
        // What did not answer before may be switched on by now.
        failures.clear()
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
        // Its answer would open a screen over whatever the user went to.
        if (typedAsks > 0) cancelNavigation()
        releaseMulticast()
        // Nothing is searched for behind a film or with the app away; the next resume starts anew.
        smbSearch?.takeIf { it.isActive }?.let {
            it.cancel()
            lastDiscoveryAt = 0L
        }
    }

    private fun onItemClick(item: NetworkItem) {
        // ListAdapter can still display the previous folder until its background diff is ready.
        if (item !in items) return
        when (item) {
            is NetworkItem.SmbShare -> browseSmb(SmbFolder(item.uri, name = item.name))

            is NetworkItem.SmbServer -> browseSmb(SmbFolder(item.uri, name = item.name))

            is NetworkItem.SmbUp -> smbUp()

            is NetworkItem.MediaServer -> {
                cancelNavigation()
                openMediaServer(item)
            }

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
                playMediaUrl(item.url, item.title, item.artUrl, queueAround(item))
            }

            is NetworkItem.WebSource -> openWebSource(item)
        }
    }

    /** A typed address is being asked whether it is a media server's. */
    private var typedAsks = 0
    private var signingIn: SignInHandle? = null

    private fun openTypedServer(typed: String, onNone: () -> Unit, onServer: () -> Unit) {
        AppNotice.show(requireContext(), R.string.network_connecting, Toast.LENGTH_SHORT)
        // A navigation: Back and whatever is opened next give it up.
        navigate {
            typedAsks++
            val server = try {
                MediaServerDiscovery.askTyped(typed)
            } finally {
                typedAsks--
            }
            if (view == null) return@navigate
            if (server == null) return@navigate onNone()
            onServer()
            val saved = MediaServerStore(requireContext()).find(server.id)
            openMediaServer(NetworkItem.MediaServer(server, signedIn = saved != null, userName = saved?.userName.orEmpty()))
        }
    }

    /** The library of a server, after its sign-in when there is none yet. */
    private fun openMediaServer(item: NetworkItem.MediaServer) {
        val context = requireContext()
        if (item.signedIn) {
            startActivity(MediaServerActivity.intentFor(context, item.server.id))
            return
        }
        if (signingIn?.active() == true) return
        signingIn = showServerSignIn(context, viewLifecycleOwner.lifecycleScope, item.server) { account ->
            if (view == null) return@showServerSignIn
            if (atSources()) rebuildInitialList()
            startActivity(MediaServerActivity.intentFor(requireContext(), account.id))
        }
    }

    /** Re-open a remembered container in the right browser, routed by its type. */
    private fun openWebSource(item: NetworkItem.WebSource) {
        cancelNavigation()
        when (item.type) {
            WebSourceType.YADISK_FOLDER, WebSourceType.MAILRU_FOLDER ->
                WebSourceClassifier.savedFolderIntent(requireContext(), item.type, item.url)?.let(::startActivity)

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

    /**
     * A tapped row keeps the focus. Scrolled out of sight it would pass it to the link field, which
     * pastes the clipboard as soon as it has it: the list takes the focus instead.
     */
    private fun keepFocus(list: RecyclerView) {
        list.isFocusableInTouchMode = true
        list.addOnChildAttachStateChangeListener(object : RecyclerView.OnChildAttachStateChangeListener {
            override fun onChildViewAttachedToWindow(row: View) = Unit

            override fun onChildViewDetachedFromWindow(row: View) {
                if (!row.hasFocus() || !row.isInTouchMode) return
                list.descendantFocusability = ViewGroup.FOCUS_BEFORE_DESCENDANTS
                list.requestFocus()
                list.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
            }
        })
    }

    /** [show]: the address of a folder just added, for the remote to start at. */
    private fun reloadShares(show: String? = null) {
        val left = show ?: currentDlnaDeviceLocation
            ?: generateSequence(navigation.smb) { it.parent }.lastOrNull()?.uri
        navigation.reset()
        connectingKey = null
        clearDlna()
        updateBack()
        fillInitialList()
        showFolder(left)
    }

    /**
     * Shows [items] as the folder just entered. Without this the focus stays on the row number it
     * had in the other folder. [left] is the key of the folder left on the way up.
     */
    private fun showFolder(left: String?) {
        val moveFocus = (rv.hasFocus() || rvSide.hasFocus()) && !rv.isInTouchMode
        val rows = items.toList()
        render {
            val index = rowToFocus(rows, left)
            if (!moveFocus || view == null || index < 0 || items != rows) return@render
            val row = rows[index]
            val (list, position) = adapter.positionOf(row).takeIf { it >= 0 }?.let { rv to it }
                ?: (rvSide to sideAdapter.positionOf(row))
            if (position < 0) return@render
            list.scrollToPosition(position)
            list.post { list.findViewHolderForAdapterPosition(position)?.itemView?.requestFocus() }
        }
    }

    /** Draws the lists from what is known now. [shown] runs once they have it. */
    private fun render(shown: (() -> Unit)? = null) {
        val view = view ?: return
        if (shown != null) pendingShown = shown
        val state = { item: NetworkItem ->
            val key = stateKey(item)
            when {
                key == null -> RowState.IDLE
                key == connectingKey -> RowState.CONNECTING
                else -> failures[key] ?: RowState.IDLE
            }
        }
        val main: List<NetworkRow>
        var side = emptyList<NetworkRow>()
        if (atSources()) {
            val sections = sourceSections(
                items,
                searching = readingDevices.get() > 0 || smbSearch?.isActive == true,
                allowed = LocalNetworkAccess.isAllowed(view.context),
                state = state,
            )
            if (twoColumns) {
                main = sections.mine
                side = sections.others
            } else {
                main = sections.mine + sections.others
            }
        } else {
            main = folderRows(items, state)
        }
        // The headings of the sources keep their own distance from the link field; a folder has none.
        val gap = if (atSources()) 0 else (FOLDER_GAP_DP * view.resources.displayMetrics.density).toInt()
        rv.updatePadding(top = gap)
        // A column that goes away must not take the focus with it: Android would move it to the
        // URL field, which pastes the clipboard as soon as it has it.
        if (side.isEmpty() && rvSide.hasFocus()) rv.requestFocus()
        rvSide.visibility = if (side.isEmpty()) View.GONE else View.VISIBLE
        // The focused row waits for both lists. A submit drops the callback of the one before it,
        // so what has to run once the rows are there is kept until some submit gets that far.
        sideAdapter.submitList(side) {
            adapter.submitList(main) {
                val ready = pendingShown ?: return@submitList
                pendingShown = null
                if (this.view != null) ready()
            }
        }
    }

    private fun clearDlna() {
        currentDlnaControlUrl = null
        currentDlnaDeviceLocation = null
        currentDlnaName = null
        currentDlnaId = null
        dlnaBackStack.clear()
        dlnaFolders.clear()
    }

    /** A vertical form of text fields that look as on the sheet for a new folder; the fields in order. */
    private fun smbForm(vararg specs: Pair<Int, Int>): Pair<View, List<EditText>> {
        val ctx = requireContext()
        val pad = (16 * resources.displayMetrics.density).toInt()
        val container = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
        }
        val fields = specs.map { (hint, type) ->
            formField(ctx, hint, type).also {
                val place = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                )
                place.topMargin = (10 * resources.displayMetrics.density).toInt()
                container.addView(it, place)
            }
        }
        // "Next" on the last field would lead back to the first.
        fields.last().run { imeOptions = imeOptions and EditorInfo.IME_MASK_ACTION.inv() or EditorInfo.IME_ACTION_DONE }
        return android.widget.ScrollView(ctx).apply { addView(container) } to fields
    }

    /** Dismissal abandons the proposed destination. A new navigation also closes this prompt. */
    private suspend fun promptSmbLogin(host: String): Boolean = suspendCancellableCoroutine { reply ->
        val text = InputType.TYPE_CLASS_TEXT
        val name = text or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        val (form, f) = smbForm(
            R.string.network_smb_user to name,
            R.string.network_smb_password to (text or InputType.TYPE_TEXT_VARIATION_PASSWORD),
            R.string.network_smb_domain to name,
        )
        // FTP knows no domain.
        if (host.startsWith("ftp://")) f[2].visibility = View.GONE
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

    /** A typed `ftp://` address: a film is played, a folder is opened. False when it is neither. */
    private fun openFtp(typed: String): Boolean {
        val at = FtpAddress.parse(typed) ?: return false
        // The login stays on the phone, not in the address that goes to the player and the history.
        at.user?.let { user ->
            // An address with a name and no password does not take away the password kept for it.
            if (at.password.isNotEmpty() || smbStorage.credentialsFor(at.key).user != user) {
                smbStorage.saveCredentials(at.key, SmbCredentials(user, at.password))
            }
        }
        val name = at.path.lastOrNull()
        val plain = at.copy(user = null, password = "")
        if (name != null && !typed.endsWith("/") && SmbClient.isMedia(name)) {
            playMediaUrl(plain.uri(), FtpAddress.display(name, java.util.Locale.getDefault().toLanguageTag()))
        } else {
            // A server is typed in once: its folder stays among the sources.
            val folder = plain.uri(folder = true)
            val saved = smbStorage.getAll()
            if (saved.none { it.uri.trimEnd('/') == folder.trimEnd('/') }) {
                smbStorage.addOrUpdate(shareName("", folder, saved), folder)
                reloadShares()
            }
            browseSmb(SmbFolder(folder))
        }
        return true
    }

    /** [up]: [target] is the parent. If it doesn't open, the folder is left anyway, for the sources. */
    private fun browseSmb(target: SmbFolder, up: Boolean = false) {
        val left = if (up) navigation.smb?.uri else null
        navigate(up, key = target.uri.takeUnless { up }) {
            val rows = try {
                reach(target.uri)
                val loaded = navigation.loadSmb(target, ::promptSmbLogin) { uri ->
                    withContext(Dispatchers.IO) {
                        val result = mutableListOf<NetworkItem>(NetworkItem.SmbUp(target.name ?: folderName(uri)))
                        val files = if (FtpAddress.parse(uri) != null) ftpClient.list(uri) else smbClient.list(uri)
                        files.filter { it.isDirectory || SmbClient.isMedia(it.name) }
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
                Log.w(TAG, "Cannot open an SMB folder", e)
                failed(target.uri, if (isUnreachable(e)) RowState.UNREACHABLE else RowState.FAILED, up)
                return@navigate
            }
            clearDlna()
            items.clear()
            items.addAll(rows)
            showFolder(left)
        }
    }

    /**
     * Returns when the server of [address] takes a connection. If it does not, throws within a few
     * seconds, where the reading itself would wait many times as long.
     */
    private suspend fun reach(address: String) =
        runInterruptible(Dispatchers.IO) { ServerReach.check(address.toUri()) }

    /**
     * The row says what went wrong and offers to try again. On the way up the folder has no row: a
     * message says it, the list goes back to the sources, and the server's row offers to try again.
     */
    private fun failed(key: String, state: RowState, goingUp: Boolean) {
        if (!goingUp) {
            failures[key] = state
            return
        }
        val text = if (state == RowState.UNREACHABLE) R.string.playback_server_unavailable
        else R.string.network_folder_failed
        HeadMenu.tell(requireContext(), text, Toast.LENGTH_LONG)
        val source = currentDlnaDeviceLocation
            ?: generateSequence(navigation.smb) { it.parent }.lastOrNull()?.uri
        source?.let { failures[it] = state }
        reloadShares()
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
        startMediaServerSearch(app)
        if (discovering) return
        discovering = true
        readingDevices.incrementAndGet()
        render()
        acquireMulticast()
        // The lock is only needed while replies can arrive; hold it for the search window and no
        // longer (it keeps the Wi-Fi radio out of its multicast-filtering power save).
        discovery.discover(viewLifecycleOwner.lifecycleScope, { Lan.all(app) }, onSearchEnded = {
            releaseMulticast()
            discovering = false
        }, onAllRead = {
            readingDevices.decrementAndGet()
            view?.post { render() }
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
            }.also { it.invokeOnCompletion { view?.post { render() } } }
            render()
        }
    }

    private var mediaSearch: kotlinx.coroutines.Job? = null

    /** Jellyfin, Emby and Plex servers answer for themselves, with their names. */
    private fun startMediaServerSearch(app: Context) {
        if (mediaSearch?.isActive == true) return
        mediaSearch = viewLifecycleOwner.lifecycleScope.launch {
            val lans = withContext(Dispatchers.IO) { Lan.all(app) }
            val here = lans.map { it.key }.toSet()
            if (discoveredMediaServers.removeAll { it.network !in here }) showDiscovered()
            MediaServerDiscovery.discover(lans) { server ->
                val at = discoveredMediaServers.indexOfFirst { it.id == server.id }
                if (at < 0) discoveredMediaServers.add(server) else discoveredMediaServers[at] = server
                showDiscovered()
            }
        }
    }

    /** The local network has just been allowed: whatever was searched before could not find much. */
    fun searchAgain() {
        val owner = viewLifecycleOwnerLiveData.value ?: return
        smbSearch?.cancel()
        mediaSearch?.cancel()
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

    /** The long press of a row that can be removed. The removal itself can be undone. */
    private fun showSourceMenu(item: NetworkItem) {
        val (name, action) = when (item) {
            is NetworkItem.SmbShare -> item.name to R.string.source_remove
            is NetworkItem.WebSource -> item.title to R.string.source_remove
            is NetworkItem.SmbServer -> item.name to R.string.smb_login_remove
            is NetworkItem.MediaServer -> {
                if (!item.signedIn) return
                item.server.name to R.string.media_server_sign_out
            }
            else -> return
        }
        com.teleteh.xplayer2.ui.Sbs3dDialog.builder(requireContext())
            .setTitle(name)
            .setItems(arrayOf(getString(action))) { _, _ -> if (view != null) removeSource(item) }
            .show()
    }

    private fun removeSource(item: NetworkItem) {
        val list = if (sideAdapter.positionOf(item) >= 0) rvSide else rv
        val position = (if (list === rv) adapter else sideAdapter).positionOf(item)
        // What waits until the removal can no longer be undone.
        var gone: () -> Unit = {}
        val restore: () -> Unit = when (item) {
            is NetworkItem.SmbShare -> smbStorage.remove(item.name)?.let { { smbStorage.restore(it) } }
            is NetworkItem.WebSource -> webSourceStore.remove(item.url)?.let { { webSourceStore.restore(it) } }
            is NetworkItem.SmbServer ->
                smbStorage.forgetCredentials(item.host)?.let { { smbStorage.restoreCredentials(item.host, it) } }
            is NetworkItem.MediaServer -> {
                val store = MediaServerStore(requireContext())
                val servers = MediaServers(requireContext())
                store.remove(item.server.id)?.let { account ->
                    gone = { servers.endSession(account) }
                    { store.save(account) }
                }
            }
            else -> null
        } ?: return
        val text = getString(
            when (item) {
                is NetworkItem.SmbServer -> R.string.smb_login_forgotten
                is NetworkItem.MediaServer -> R.string.media_server_signed_out_done
                else -> R.string.source_removed
            }
        )
        val activity = requireActivity()
        // It may be the very source that is being opened.
        navigation.reset()
        connectingKey = null
        clearDlna()
        updateBack()
        rebuildInitialList()
        UndoBar.show(
            activity, list, position, text,
            whenEmpty = { view?.findViewById(R.id.etUrl) },
            undo = { shown ->
                restore()
                if (view != null && atSources()) rebuildInitialList(shown)
            },
            gone = gone,
        )
    }

    private fun atSources() = currentDlnaControlUrl == null && navigation.smb == null

    private fun rebuildInitialList(shown: (() -> Unit)? = null) {
        fillInitialList()
        render(shown)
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
        val signedIn = MediaServerStore(requireContext()).all()
        signedIn.mapTo(items) {
            NetworkItem.MediaServer(FoundServer(it.kind, it.id, it.name, it.address), signedIn = true, userName = it.userName)
        }
        discoveredMediaServers.filter { found -> signedIn.none { it.id == found.id } }
            .mapTo(items) { NetworkItem.MediaServer(it, signedIn = false) }
        items.addAll(webSourceStore.getAll())
    }

    private fun browseDlnaDevice(device: NetworkItem.DlnaDevice) {
        // Resolve control URL then browse root ("0")
        navigate(key = device.location) {
            // A server that is gone would otherwise be tried at one address after another.
            try {
                reach(device.location)
            } catch (e: IOException) {
                ensureActive()
                Log.w(TAG, "A media server does not answer", e)
                failed(device.location, RowState.UNREACHABLE, goingUp = false)
                return@navigate
            }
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
                failed(device.location, RowState.UNREACHABLE, goingUp = false)
                return@navigate
            }
            browseAndShow(control, "0", onFailure = { failed(device.location, it, goingUp = false) }) {
                // Committed only once the root has loaded: a failed browse leaves the device list
                // as it was instead of an empty "inside the device" view.
                currentDlnaControlUrl = control
                currentDlnaDeviceLocation = device.location
                currentDlnaName = device.friendlyName
                dlnaBackStack.clear()
                dlnaFolders.clear()
            }
        }
    }

    private fun browseDlnaContainer(container: NetworkItem.DlnaContainer) {
        val control = currentDlnaControlUrl ?: container.controlUrl
        val here = container.parentId ?: "0"
        val key = stateKey(container)
        navigate(key = key) {
            // The current folder goes on the back stack only if the child opens; otherwise Up would
            // lead to a folder we never left.
            browseAndShow(control, container.id, onFailure = { failed(key.orEmpty(), it, goingUp = false) }) {
                dlnaBackStack.addLast(here)
                dlnaFolders.addLast(container.title)
            }
        }
    }

    /**
     * Goes to the folder on top of the back stack; the stack is popped only if it loads. If it doesn't,
     * the server is left altogether: staying would trap the user in a folder of an unreachable server.
     */
    private fun dlnaUp(control: String) {
        val parentId = dlnaBackStack.lastOrNull() ?: return
        navigate(up = true) {
            browseAndShow(
                control, parentId, left = currentDlnaId, onFailure = { failed(parentId, it, goingUp = true) }
            ) {
                dlnaBackStack.removeLast()
                dlnaFolders.removeLastOrNull()
            }
        }
    }

    /**
     * Browses [objectId] and shows it. [commit] updates the navigation state and runs only when this
     * is still the latest navigation and the browse succeeded, right before the list is built.
     * Errors are shown to the user ([onFailure]), never turned into an empty folder.
     */
    private suspend fun browseAndShow(
        controlUrl: String,
        objectId: String,
        left: String? = null,
        onFailure: (RowState) -> Unit,
        commit: () -> Unit
    ) {
        run {
            val res = try {
                reach(controlUrl)
                dlnaBrowser.browse(controlUrl, objectId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                Log.w(TAG, "Cannot open a media server folder", e)
                if (isAdded) onFailure(if (isUnreachable(e)) RowState.UNREACHABLE else RowState.FAILED)
                return
            }
            currentCoroutineContext().ensureActive()
            if (!isAdded) return
            commit()
            currentDlnaId = objectId
            if (res.truncated) {
                HeadMenu.tell(requireContext(), R.string.dlna_list_truncated)
            }
            // The way back with the name of this folder, then its folders and files, and nothing else.
            val newList = mutableListOf<NetworkItem>(
                NetworkItem.DlnaUp(dlnaFolders.lastOrNull() ?: currentDlnaName.orEmpty())
            )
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
                        artUrl = it.artUrl,
                        size = it.size,
                        durationMs = it.durationMs
                    )
                )
            }
            items.clear()
            items.addAll(newList)
            showFolder(left)
        }
    }

    /** The films, or for a sound file the sounds, of the DLNA folder on the screen. */
    private fun queueAround(picked: NetworkItem.DlnaMedia): PlayQueue? {
        fun audio(item: NetworkItem.DlnaMedia) = item.mime.orEmpty().startsWith("audio")
        val alike = items.filterIsInstance<NetworkItem.DlnaMedia>().filter { audio(it) == audio(picked) }
        return PlayQueue.around(alike, picked, { it.title }) { context, item ->
            mediaIntent(context, item.url, item.title, item.artUrl)
        }
    }

    private fun playMediaUrl(
        url: String, title: String? = null, posterUrl: String? = null, queue: PlayQueue? = null,
    ) {
        cancelNavigation()
        try {
            val i = mediaIntent(requireContext(), url, title, posterUrl)
            queue?.let { PlayQueue.attach(i, it) }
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

private const val TAG = "NetworkFragment"

/** Between the link field and the card of a folder. */
private const val FOLDER_GAP_DP = 12

/** A TV this wide shows the first screen in two columns. */
private const val TWO_COLUMNS_FROM_DP = 720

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
 * What "connecting" and "failed" are remembered by. A media server's folder ids are its own: "1" of
 * one server is not "1" of another.
 */
private fun stateKey(row: NetworkItem): String? =
    if (row is NetworkItem.DlnaContainer) "${row.controlUrl} ${row.id}" else folderKey(row)

/**
 * The row a remote should start at: on the way up the folder just left, otherwise the first thing in
 * the folder, which the "up" row is not. On the sources screen a saved share is taken only when
 * there is nothing else.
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

/** A one-line field with the look of the app's forms. */
internal fun formField(context: Context, @StringRes hint: Int, type: Int): EditText =
    EditText(context, null, 0, R.style.Widget_XPlayer_FormField).apply {
        setHint(hint)
        // The style makes it one line. setSingleLine() after the type would show a password as it is typed.
        val font = typeface
        inputType = type
        typeface = font // a password brings a font of its own, for the hint too
    }

/** Not of the screen: the player's queue keeps it after the screen is gone. */
private fun mediaIntent(context: Context, url: String, title: String?, posterUrl: String?): Intent =
    Intent(context, PlayerActivity::class.java).apply {
        data = Uri.parse(url)
        if (!title.isNullOrBlank()) putExtra(PlayerActivity.EXTRA_TITLE, title)
        if (posterUrl != null) {
            InternalLaunch.mark(this)   // the player fetches a poster only when we ask
            putExtra(PlayerActivity.EXTRA_POSTER_URL, posterUrl)
        }
    }
