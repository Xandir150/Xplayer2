package com.teleteh.xplayer2.ui.files

import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import com.teleteh.xplayer2.R
import com.teleteh.xplayer2.data.PosterStore
import com.teleteh.xplayer2.data.RecentEntry
import com.teleteh.xplayer2.data.RecentStore
import com.teleteh.xplayer2.data.SourceType
import com.teleteh.xplayer2.player.PlayerActivity
import com.teleteh.xplayer2.ui.MainPages
import com.teleteh.xplayer2.ui.Sbs3dDialog
import com.teleteh.xplayer2.ui.recent.confirmRemoveFilm
import com.teleteh.xplayer2.ui.recent.openRecent
import com.teleteh.xplayer2.ui.recent.removeFilm
import com.teleteh.xplayer2.ui.recent.resolveRecentTitles
import com.teleteh.xplayer2.ui.util.DisplayUtils
import com.teleteh.xplayer2.ui.util.TvFocus
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** The videos of this device: those watched before, and the system's picker for any other. */
class FilesFragment : Fragment(R.layout.fragment_files) {
    private val openVideo = registerVideoPicker()
    private var list: RecyclerView? = null
    private var adapter: RecentFilesAdapter? = null
    private var titleJob: Job? = null

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        view.findViewById<View>(R.id.btnOpenFile).setOnClickListener { openVideo(it) }
        view.findViewById<TextView>(R.id.tvFilesHeader).setText(
            if (TvFocus.isTelevision(view.context)) R.string.files_on_this_device else R.string.files_on_this_phone
        )
        val adapter = RecentFilesAdapter(
            onClick = ::openRecent,
            onLongClick = { entry -> confirmRemoveFilm(entry) { remove(entry) } },
        )
        val list = view.findViewById<RecyclerView>(R.id.rvFiles)
        this.adapter = adapter
        this.list = list
        val grid = object : GridLayoutManager(view.context, columns(resources.configuration.screenWidthDp)) {
            // A row takes the focus as a finger lands on it: the list must not jump then.
            override fun onRequestChildFocus(
                parent: RecyclerView, state: RecyclerView.State, child: View, focused: View?
            ): Boolean = parent.isInTouchMode || super.onRequestChildFocus(parent, state, child, focused)
        }
        list.layoutManager = grid
        // A fold, a rotation or a split screen changes the width under a live fragment.
        list.addOnLayoutChangeListener { v, left, _, right, _, oldLeft, _, oldRight, _ ->
            if (right - left != oldRight - oldLeft && right > left) {
                v.post { grid.spanCount = columns(((right - left) / v.resources.displayMetrics.density).toInt()) }
            }
        }
        list.adapter = adapter
        list.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        load()
        // A film's picture can arrive while the list is away, or a moment after it is back.
        var shown = PosterStore.revision.value
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                PosterStore.revision.collect {
                    if (it != shown) adapter.notifyItemRangeChanged(0, adapter.itemCount)
                    shown = it
                }
            }
        }
    }

    override fun onDestroyView() {
        list = null
        adapter = null
        super.onDestroyView()
    }

    override fun onResume() {
        super.onResume()
        load()
    }

    /** The history is one: a film removed here leaves Recent too. */
    private fun remove(entry: RecentEntry) {
        val list = list ?: return
        val position = adapter?.currentList?.indexOfFirst { it.uri == entry.uri } ?: return
        removeFilm(
            entry, list, position,
            whenEmpty = { view?.findViewById(R.id.btnOpenFile) },
            reload = { shown -> load(shown) },
            // The page has its own button under the list: the bar stays above it.
            above = view?.findViewById(R.id.openFileBar),
        )
    }

    private fun load(shown: () -> Unit = {}) {
        val view = view ?: return
        val adapter = adapter ?: return
        val list = list ?: return
        titleJob?.cancel()
        val context = view.context
        val items = localFilms(RecentStore(context).getAll())
        val firstBefore = adapter.currentList.firstOrNull()?.uri
        adapter.submitList(items) {
            // The film just watched comes first: show it.
            if (firstBefore != null && items.firstOrNull()?.uri != firstBefore) list.scrollToPosition(0)
            shown()
        }
        val empty = items.isEmpty()
        list.visibility = if (empty) View.GONE else View.VISIBLE
        view.findViewById<View>(R.id.tvFilesHeader).visibility = if (empty) View.GONE else View.VISIBLE
        view.findViewById<View>(R.id.emptyFiles).visibility = if (empty) View.VISIBLE else View.GONE
        if (!isResumed) return
        titleJob = viewLifecycleOwner.lifecycleScope.launch {
            val resolved = resolveRecentTitles(context, items)
            if (resolved != items) adapter.submitList(resolved)
        }
    }

    private fun columns(widthDp: Int): Int = if (widthDp >= TWO_COLUMNS_FROM_DP) 2 else 1

    private companion object {
        const val TWO_COLUMNS_FROM_DP = 600
    }
}

/** The history's films that are files of this device, newest first as the history has them. */
internal fun localFilms(history: List<RecentEntry>): List<RecentEntry> =
    history.filter { it.source == SourceType.LOCAL }

/** Register before the fragment is started. Keep the button ID, never a previous view hierarchy. */
internal fun Fragment.registerVideoPicker(): (View) -> Unit {
    var buttonId = View.NO_ID
    fun restoreFocus() {
        view?.findViewById<View>(buttonId)?.takeIf { it.isShown }?.requestFocus()
    }

    val picker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) {
            restoreFocus()
            return@registerForActivityResult
        }
        val ctx = requireContext()
        try {
            ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: SecurityException) { /* transient read permission still works */ }
        val intent = Intent(ctx, PlayerActivity::class.java).apply {
            data = uri
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        DisplayUtils.startOnBestDisplay(requireActivity(), intent)
    }

    return click@{ button ->
        // A click can arrive after the page has left the screen.
        val ctx = context ?: return@click
        buttonId = button.id
        if (!hasDocumentPicker(ctx) || !tryOpenVideo { picker.launch(it) }) {
            var switched = false
            Sbs3dDialog.builder(ctx)
                .setMessage(R.string.file_picker_unavailable)
                .setPositiveButton(R.string.tab_network) { _, _ ->
                    activity?.findViewById<ViewPager2>(R.id.viewPager)?.let {
                        switched = true
                        it.setCurrentItem(MainPages.NETWORK, false)
                    }
                }
                .setNegativeButton(R.string.common_cancel, null)
                .setOnDismissListener { if (!switched) restoreFocus() }
                .show()
        }
    }
}

/**
 * Android TV images without DocumentsUI do not fail the launch: the system routes OPEN_DOCUMENT to a
 * stub (`com.android.tv.frameworkpackagestubs`) that shows a brief toast and returns "cancelled".
 * No exception is thrown, so the only way to offer the Network fallback there is to see the stub
 * before launching. An unresolved intent is left to [tryOpenVideo], which reports the real failure.
 */
internal fun hasDocumentPicker(context: android.content.Context): Boolean {
    val probe = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("video/*")
    val target = try {
        context.packageManager.resolveActivity(probe, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)
    } catch (_: Exception) {
        null
    }
    return !isPickerStub(target?.activityInfo?.packageName)
}

internal fun isPickerStub(packageName: String?): Boolean = packageName == TV_PICKER_STUB_PACKAGE

private const val TV_PICKER_STUB_PACKAGE = "com.android.tv.frameworkpackagestubs"

// Some TV builds omit DocumentsUI or restrict access to it. Catch only launch failures.
internal fun tryOpenVideo(launch: (Array<String>) -> Unit): Boolean = try {
    launch(arrayOf("video/*"))
    true
} catch (_: ActivityNotFoundException) {
    false
} catch (_: SecurityException) {
    false
}
