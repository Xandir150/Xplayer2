package com.teleteh.xplayer2.ui.recent

import android.os.Bundle
import android.view.View
import android.widget.ScrollView
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.SimpleItemAnimator
import androidx.viewpager2.widget.ViewPager2
import com.teleteh.xplayer2.R
import com.teleteh.xplayer2.ui.util.EmptyPage
import com.teleteh.xplayer2.data.PosterStore
import com.teleteh.xplayer2.data.RecentEntry
import com.teleteh.xplayer2.data.RecentStore
import com.teleteh.xplayer2.ui.MainPages
import com.teleteh.xplayer2.ui.files.registerVideoPicker
import com.teleteh.xplayer2.ui.util.SwipeToDelete
import com.teleteh.xplayer2.ui.util.TvFocus
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class RecentFragment : Fragment(R.layout.fragment_recent) {
    private lateinit var recycler: RecyclerView
    private lateinit var empty: View
    private var holdHint: View? = null
    private val openVideo = registerVideoPicker()
    private lateinit var adapter: RecentAdapter
    private var titleJob: Job? = null

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        recycler = view.findViewById(R.id.rvRecent)
        empty = view.findViewById(R.id.emptyRecent)
        EmptyPage.keepButtonsInSight(empty as ScrollView, view.findViewById(R.id.ivRecentEmpty))
        // Nobody finds a long press on a remote without being told. On a phone there is the swipe.
        holdHint = view.findViewById<View>(R.id.tvHoldHint).takeIf { TvFocus.isTelevision(view.context) }
        holdHint?.let { hint ->
            recycler.setPadding(
                recycler.paddingLeft, recycler.paddingTop, recycler.paddingRight,
                recycler.paddingBottom + hint.layoutParams.height
            )
        }
        view.findViewById<View>(R.id.btnRecentOpen).setOnClickListener { openVideo(it) }
        view.findViewById<View>(R.id.btnRecentNetwork).setOnClickListener {
            requireActivity().findViewById<ViewPager2>(R.id.viewPager)?.setCurrentItem(MainPages.NETWORK, false)
        }
        adapter = RecentAdapter(
            onClick = ::openRecent,
            onLongClick = { entry -> confirmRemoveFilm(entry) { removeRecent(entry) } },
        )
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
        SwipeToDelete.attach(
            recycler,
            requireActivity().findViewById(R.id.viewPager),
            // The large card carries the label of the list below it: that stays uncovered.
            bottomOf = { card ->
                card.findViewById<View>(R.id.tvMoreLabel)?.takeIf { it.isShown }?.let { card.top + it.top } ?: card.bottom
            },
        ) { position -> adapter.currentList.getOrNull(position)?.let(::removeRecent) }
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

    private fun removeRecent(entry: RecentEntry) {
        removeFilm(
            entry, recycler, adapter.currentList.indexOfFirst { it.uri == entry.uri },
            whenEmpty = { empty.findViewById(R.id.btnRecentOpen) },
            reload = { shown -> loadData(shown) },
            emptyPage = empty as ScrollView,
        )
    }

    override fun onResume() {
        super.onResume()
        loadData()
    }

    private fun loadData(shown: () -> Unit = {}) {
        titleJob?.cancel()
        val items = RecentStore(requireContext()).getAll()
        val firstBefore = adapter.currentList.firstOrNull()?.uri
        adapter.submitList(items) {
            // The large card says whether there is a list below it.
            if (adapter.hero && adapter.itemCount > 0) adapter.notifyItemChanged(0)
            // The film just watched comes first: show it, not the card that was first before.
            if (firstBefore != null && items.firstOrNull()?.uri != firstBefore) recycler.scrollToPosition(0)
            if (view != null) shown()
        }
        empty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        recycler.visibility = if (items.isEmpty()) View.GONE else View.VISIBLE
        holdHint?.visibility = if (items.isEmpty()) View.GONE else View.VISIBLE
        if (!isResumed) return
        val context = requireContext()
        titleJob = viewLifecycleOwner.lifecycleScope.launch {
            // Bind immediately above. A slow provider must not block scrolling or deletion.
            val resolved = resolveRecentTitles(context, items)
            if (resolved != items) adapter.submitList(resolved)
        }
    }
}
