package com.teleteh.xplayer2.ui.recent

import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.View
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.SimpleItemAnimator
import androidx.viewpager2.widget.ViewPager2
import com.google.android.material.snackbar.Snackbar
import com.teleteh.xplayer2.R
import com.teleteh.xplayer2.data.PosterStore
import com.teleteh.xplayer2.data.RecentEntry
import com.teleteh.xplayer2.data.RecentStore
import com.teleteh.xplayer2.data.displayName
import com.teleteh.xplayer2.data.needsDisplayName
import com.teleteh.xplayer2.player.PlayerActivity
import com.teleteh.xplayer2.ui.MainPages
import com.teleteh.xplayer2.ui.files.registerVideoPicker
import com.teleteh.xplayer2.ui.util.DisplayUtils
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class RecentFragment : Fragment(R.layout.fragment_recent) {
    private lateinit var recycler: RecyclerView
    private lateinit var empty: View
    private val openVideo = registerVideoPicker()
    private lateinit var adapter: RecentAdapter
    private var titleJob: Job? = null

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        recycler = view.findViewById(R.id.rvRecent)
        empty = view.findViewById(R.id.emptyRecent)
        view.findViewById<View>(R.id.btnRecentOpen).setOnClickListener { openVideo(it) }
        view.findViewById<View>(R.id.btnRecentNetwork).setOnClickListener {
            requireActivity().findViewById<ViewPager2>(R.id.viewPager)?.setCurrentItem(MainPages.NETWORK, false)
        }
        adapter = RecentAdapter(onClick = { entry ->
            val ctx = requireContext()
            val uri = entry.uriObj()
            
            // Check if we still have permission to access this URI
            val hasPermission = try {
                if (uri.scheme == "content") {
                    ctx.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }
                } else {
                    true // file:// or other schemes don't need permission check
                }
            } catch (_: Exception) { false }
            
            if (!hasPermission && uri.scheme == "content") {
                // Try to re-take permission (may fail if original grant expired)
                try {
                    ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                } catch (_: SecurityException) {
                    android.widget.Toast.makeText(ctx, R.string.file_unavailable, android.widget.Toast.LENGTH_LONG).show()
                    return@RecentAdapter
                }
            }
            
            val intent = Intent(ctx, PlayerActivity::class.java)
            intent.data = uri
            intent.putExtra(PlayerActivity.EXTRA_START_POSITION_MS, entry.lastPositionMs)
            // Pass the stored title so PlayerActivity starts with the correct display title
            intent.putExtra(PlayerActivity.EXTRA_TITLE, entry.title)
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            DisplayUtils.startOnBestDisplay(requireActivity(), intent)
        }, onLongClick = { entry -> confirmDelete(entry) })
        val grid = object : GridLayoutManager(requireContext(), 2) {
            // A card takes the focus as a finger lands on it (see the adapter): the list must not
            // jump to show the whole of it then. D-pad focus still scrolls.
            override fun onRequestChildFocus(
                parent: RecyclerView, state: RecyclerView.State, child: View, focused: View?
            ): Boolean = parent.isInTouchMode || super.onRequestChildFocus(parent, state, child, focused)
        }
        grid.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
            override fun getSpanSize(position: Int): Int =
                if (adapter.hero && position == 0) grid.spanCount else 1
        }
        recycler.layoutManager = grid
        fit(grid, resources.configuration.screenWidthDp)
        // A fold, a rotation or a split screen changes the width under a live fragment.
        recycler.addOnLayoutChangeListener { v, left, _, right, _, oldLeft, _, oldRight, _ ->
            if (right - left != oldRight - oldLeft && right > left) {
                v.post { fit(grid, ((right - left) / v.resources.displayMetrics.density).toInt()) }
            }
        }
        recycler.adapter = adapter
        // The large card is re-bound when the list below it appears or goes; no blink for that.
        (recycler.itemAnimator as? SimpleItemAnimator)?.supportsChangeAnimations = false
        recycler.descendantFocusability = android.view.ViewGroup.FOCUS_AFTER_DESCENDANTS
        attachSwipeToDelete()
        loadData()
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

    private fun fit(grid: GridLayoutManager, widthDp: Int) {
        grid.spanCount = RecentCards.columns(widthDp)
        adapter.hero = RecentCards.hasHero(widthDp)
    }

    /** Swipe a Recent row either direction to delete it — replaces the old trash button. */
    private fun attachSwipeToDelete() {
        val bg = ColorDrawable(ContextCompat.getColor(requireContext(), R.color.rc_danger))
        val trash = ContextCompat.getDrawable(requireContext(), android.R.drawable.ic_menu_delete)
            ?.mutate()?.apply { setTint(Color.BLACK) }
        val pad = (16 * resources.displayMetrics.density).toInt()
        val cb = object : ItemTouchHelper.SimpleCallback(0, ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT) {
            override fun onMove(r: RecyclerView, v: RecyclerView.ViewHolder, t: RecyclerView.ViewHolder) = false

            override fun onSwiped(vh: RecyclerView.ViewHolder, direction: Int) {
                val pos = vh.bindingAdapterPosition
                if (pos == RecyclerView.NO_POSITION) return
                val entry = adapter.currentList.getOrNull(pos) ?: return
                removeRecent(entry, withUndo = true)
            }

            override fun onChildDraw(
                c: Canvas, rv: RecyclerView, vh: RecyclerView.ViewHolder,
                dX: Float, dY: Float, actionState: Int, isActive: Boolean
            ) {
                val v = vh.itemView
                // The large card carries the label of the list below it: that stays uncovered.
                val bottom = v.findViewById<View>(R.id.tvMoreLabel)?.takeIf { it.isShown }
                    ?.let { v.top + it.top } ?: v.bottom
                when {
                    dX > 0 -> bg.setBounds(v.left, v.top, minOf(v.left + dX.toInt(), v.right), bottom)
                    dX < 0 -> bg.setBounds(maxOf(v.right + dX.toInt(), v.left), v.top, v.right, bottom)
                    else -> bg.setBounds(0, 0, 0, 0)
                }
                bg.draw(c)
                trash?.let { ic ->
                    val ih = ic.intrinsicHeight
                    val iw = ic.intrinsicWidth
                    val top = v.top + (bottom - v.top - ih) / 2
                    if (dX > 0) ic.setBounds(v.left + pad, top, v.left + pad + iw, top + ih)
                    else ic.setBounds(v.right - pad - iw, top, v.right - pad, top + ih)
                    if (dX != 0f) ic.draw(c)
                }
                super.onChildDraw(c, rv, vh, dX, dY, actionState, isActive)
            }
        }
        ItemTouchHelper(cb).attachToRecyclerView(recycler)
        // A drag that starts on a row belongs to the row, everywhere else it belongs to the tabs.
        // Without this the whole page has to give up paging so the rows can be swiped — which it
        // did, and swiping the empty space below the last row then did nothing at all.
        (requireActivity().findViewById<androidx.viewpager2.widget.ViewPager2>(com.teleteh.xplayer2.R.id.viewPager))
            ?.let { com.teleteh.xplayer2.ui.PagerSwipeGate.attach(it, recycler) }
    }

    private fun removeRecent(entry: RecentEntry, withUndo: Boolean) {
        val app = requireContext().applicationContext
        RecentStore(app).delete(entry.uri)
        loadData()
        // The pictures go with the film, once there is no way back and it has not come back.
        val dropPictures = {
            if (RecentStore(app).find(entry.uri) == null) PosterStore.delete(app, entry.uri)
        }
        if (!withUndo) {
            dropPictures()
        } else {
            Snackbar.make(recycler, R.string.recent_deleted, Snackbar.LENGTH_LONG)
                .setAnchorView(requireActivity().findViewById<View>(com.teleteh.xplayer2.R.id.bottomBar)?.takeIf { it.isShown })
                .setAction(R.string.undo) {
                    RecentStore(requireContext()).upsert(entry)
                    loadData()
                }
                .addCallback(object : Snackbar.Callback() {
                    override fun onDismissed(bar: Snackbar?, event: Int) {
                        if (event != DISMISS_EVENT_ACTION) dropPictures()
                    }
                })
                .show()
        }
    }

    /** Long-press delete (touch or D-pad) — a confirm dialog, since there's no swipe-undo for it. */
    private fun confirmDelete(entry: RecentEntry) {
        com.teleteh.xplayer2.ui.Sbs3dDialog.builder(requireContext())
            .setTitle(R.string.recent_delete_confirm)
            .setMessage(entry.title)
            .setPositiveButton(R.string.delete) { _, _ -> removeRecent(entry, withUndo = false) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    override fun onResume() {
        super.onResume()
        loadData()
    }

    private fun loadData() {
        titleJob?.cancel()
        val items = RecentStore(requireContext()).getAll()
        val firstBefore = adapter.currentList.firstOrNull()?.uri
        adapter.submitList(items) {
            // The large card says whether there is a list below it.
            if (adapter.hero && adapter.itemCount > 0) adapter.notifyItemChanged(0)
            // The film just watched comes first: show it, not the card that was first before.
            if (firstBefore != null && items.firstOrNull()?.uri != firstBefore) recycler.scrollToPosition(0)
        }
        empty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        recycler.visibility = if (items.isEmpty()) View.GONE else View.VISIBLE
        if (!isResumed) return
        val resolver = requireContext().contentResolver
        titleJob = viewLifecycleOwner.lifecycleScope.launch {
            // Bind immediately above. A slow provider must not block scrolling or deletion.
            val resolved = items.map { entry ->
                val uri = entry.uriObj()
                if (!needsDisplayName(entry.title, uri.lastPathSegment)) return@map entry
                resolver.displayName(uri)?.let { entry.copy(title = it) } ?: entry
            }
            if (resolved != items) {
                adapter.submitList(resolved)
                val names = resolved.zip(items).filter { (new, old) -> new.title != old.title }
                    .associate { (new, _) -> new.uri to new.title }
                val appContext = requireContext().applicationContext
                withContext(Dispatchers.IO) { RecentStore(appContext).saveTitles(names) }
            }
        }
    }
}
