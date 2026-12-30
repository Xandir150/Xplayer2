package com.teleteh.xplayer2.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil3.dispose
import coil3.load
import coil3.request.crossfade
import com.google.android.material.appbar.MaterialToolbar
import com.teleteh.xplayer2.R
import com.teleteh.xplayer2.data.network.WebSourceStore
import com.teleteh.xplayer2.data.network.WebSourceType
import com.teleteh.xplayer2.player.InternalLaunch
import com.teleteh.xplayer2.player.PlayQueue
import com.teleteh.xplayer2.player.PlayerActivity
import com.teleteh.xplayer2.ui.glasses.HeadMenu
import com.teleteh.xplayer2.ui.glasses.VideoListPage
import com.teleteh.xplayer2.util.VideoStreamExtractor
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Lists a VK owner's (user/group) videos with covers and opens the chosen one in the player.
 * Driven entirely by intent extras so it's reusable for any club — the "Hughey" button in the
 * Network tab passes that group's owner id and a "3D" title filter. Results are cached to disk
 * for a short 10-minute window so reopening is instant, but once that expires the list is
 * re-fetched on open so new uploads show up. Can be filtered by title on screen.
 */
class VkClubActivity : AppCompatActivity() {

    private lateinit var adapter: VideoAdapter
    private lateinit var progress: ProgressBar
    private lateinit var message: ListMessage

    // When opened from a remembered Sources link, the url + type to refresh once we know the real
    // community name (the eager save used a generic "VK" title). Null for the Hughey button etc.
    private var rememberUrl: String? = null
    private var rememberType: WebSourceType? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_vk_club)
        com.teleteh.xplayer2.ui.util.TvFocus.prepareScreen(findViewById(android.R.id.content))

        findViewById<com.teleteh.xplayer2.ui.fold.FoldBrowserLayout>(R.id.foldBrowser).observe(this)
        val toolbar = findViewById<MaterialToolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        supportActionBar?.title = intent.getStringExtra(EXTRA_TITLE)?.takeIf { it.isNotBlank() } ?: "VK"
        toolbar.setNavigationOnClickListener { finish() }
        HeadMenu.attach(this, VideoListPage(this))

        rememberUrl = intent.getStringExtra(EXTRA_REMEMBER_URL)?.takeIf { it.isNotBlank() }
        rememberType = if (!intent.getStringExtra(EXTRA_PLAYLIST_ID).isNullOrBlank())
            WebSourceType.VK_PLAYLIST else WebSourceType.VK_GROUP

        // Optional first row: an external link (the author's Boosty) opened in the browser.
        val btnBoosty = findViewById<com.google.android.material.button.MaterialButton>(R.id.btnBoosty)
        val boostyUrl = intent.getStringExtra(EXTRA_BOOSTY_URL)?.takeIf { it.startsWith("http") }
        if (boostyUrl != null) {
            btnBoosty.visibility = View.VISIBLE
            btnBoosty.setOnClickListener {
                runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(boostyUrl))) }
            }
        }

        val rv = findViewById<RecyclerView>(R.id.rvVideos)
        progress = findViewById(R.id.progress)
        rv.layoutManager = LinearLayoutManager(this)
        adapter = VideoAdapter { openVideo(it) }
        rv.adapter = adapter

        val search = findViewById<EditText>(R.id.etSearch)
        search.doAfterTextChanged {
            adapter.filter(it?.toString().orEmpty())
            if (adapter.hasVideos) message.showSearch(adapter.itemCount == 0)
        }
        SbsFieldEntry.attach(search)

        val ownerId = intent.getStringExtra(EXTRA_OWNER_ID)
        if (ownerId.isNullOrBlank()) { finish(); return }
        fun load() = load(ownerId, intent.getStringExtra(EXTRA_PLAYLIST_ID), intent.getStringExtra(EXTRA_TITLE_FILTER))
        message = ListMessage(this) { load() }
        load()
    }

    private fun load(ownerId: String, playlistId: String?, titleFilter: String?) {
        // A playlist lists that album's videos; otherwise the owner's whole library. Distinct cache.
        val cacheTag = if (!playlistId.isNullOrBlank()) "pl${playlistId}" else (titleFilter ?: "all")
        val cacheFile = File(cacheDir, "vkclub_${ownerId}_${cacheTag}.json")
        readCache(cacheFile)?.let { applyResult(it); return }   // fresh cache (<10 min) — show instantly
        progress.visibility = View.VISIBLE
        message.hide()
        lifecycleScope.launch {
            val items = if (!playlistId.isNullOrBlank())
                VideoStreamExtractor.listPlaylistVideos(ownerId, playlistId, titleFilter)
            else
                VideoStreamExtractor.listOwnerVideos(ownerId, titleFilter)
            progress.visibility = View.GONE
            if (items == null) {
                message.show(R.string.vk_club_error, canRetry = true)
                return@launch
            }
            if (items.isNotEmpty()) writeCache(cacheFile, items)
            applyResult(items)
        }
    }

    /** The videos on the screen, in its order: the player's previous and next. */
    private var videos: List<VideoStreamExtractor.VkVideoItem> = emptyList()

    private fun showItems(items: List<VideoStreamExtractor.VkVideoItem>) {
        videos = items
        adapter.submit(items)
        // The search may have been typed before the videos were there.
        if (items.isEmpty()) message.show(R.string.vk_club_empty) else message.showSearch(adapter.itemCount == 0)
    }

    /**
     * Show the list and, once we know the real community/owner name (parsed from the list), upgrade
     * the screen title and the remembered Sources row from the generic "VK" to that real name. The
     * name is identical across rows, so we take it off the first item that carries one.
     */
    private fun applyResult(items: List<VideoStreamExtractor.VkVideoItem>) {
        showItems(items)
        val name = items.firstOrNull { !it.ownerName.isNullOrBlank() }?.ownerName?.trim()
        if (name.isNullOrBlank()) return
        // Only override the screen title when the caller didn't pass an explicit one (e.g. Hughey).
        if (intent.getStringExtra(EXTRA_TITLE).isNullOrBlank()) supportActionBar?.title = name
        val url = rememberUrl
        val type = rememberType
        if (url != null && type != null) {
            WebSourceStore(this).addOrUpdate(type, name, url)
        }
    }

    private fun openVideo(item: VideoStreamExtractor.VkVideoItem) {
        val intent = playerIntent(this, item)
        PlayQueue.around(videos, item, { it.title }) { context, other -> playerIntent(context, other) }
            ?.let { PlayQueue.attach(intent, it) }
        startActivity(intent)
    }

    // --- disk cache (cacheDir/vkclub_<owner>_<filter>.json, 10-min TTL gated by file mtime) ---
    private fun readCache(f: File): List<VideoStreamExtractor.VkVideoItem>? {
        if (!f.exists() || System.currentTimeMillis() - f.lastModified() > CACHE_TTL_MS) return null
        return runCatching {
            val arr = JSONArray(f.readText())
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                VideoStreamExtractor.VkVideoItem(
                    url = o.getString("u"),
                    title = o.getString("t"),
                    thumbnailUrl = o.optString("th").takeIf { it.isNotBlank() },
                    duration = o.optString("d").takeIf { it.isNotBlank() },
                    ownerName = o.optString("on").takeIf { it.isNotBlank() },
                )
            }
        }.getOrNull()?.takeIf { it.isNotEmpty() }
    }

    private fun writeCache(f: File, items: List<VideoStreamExtractor.VkVideoItem>) {
        runCatching {
            val arr = JSONArray()
            items.forEach {
                arr.put(JSONObject()
                    .put("u", it.url).put("t", it.title)
                    .put("th", it.thumbnailUrl ?: "").put("d", it.duration ?: "")
                    .put("on", it.ownerName ?: ""))
            }
            f.writeText(arr.toString())
        }
    }

    private class VideoAdapter(
        val onClick: (VideoStreamExtractor.VkVideoItem) -> Unit,
    ) : RecyclerView.Adapter<VideoAdapter.VH>() {
        private val all = mutableListOf<VideoStreamExtractor.VkVideoItem>()
        private val shown = mutableListOf<VideoStreamExtractor.VkVideoItem>()
        private var query = ""

        @SuppressLint("NotifyDataSetChanged")
        fun submit(list: List<VideoStreamExtractor.VkVideoItem>) {
            all.clear(); all.addAll(list); applyFilter()
        }

        val hasVideos: Boolean get() = all.isNotEmpty()

        fun filter(q: String) { query = q.trim().lowercase(); applyFilter() }

        @SuppressLint("NotifyDataSetChanged")
        private fun applyFilter() {
            shown.clear()
            shown.addAll(if (query.isEmpty()) all else all.filter { it.title.lowercase().contains(query) })
            notifyDataSetChanged()
        }

        class VH(v: View) : RecyclerView.ViewHolder(v) {
            val thumb: ImageView = v.findViewById<ImageView>(R.id.ivThumb).apply { clipToOutline = true }
            val titleTv: TextView = v.findViewById(R.id.tvTitle)
            val duration: TextView = v.findViewById(R.id.tvDuration)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
            VH(LayoutInflater.from(parent.context).inflate(R.layout.item_vk_video, parent, false).also(com.teleteh.xplayer2.ui.util.TvFocus::ringForKeys))

        override fun getItemCount() = shown.size

        override fun onBindViewHolder(holder: VH, position: Int) {
            val item = shown[position]
            holder.titleTv.text = item.title
            holder.duration.text = item.duration.orEmpty()
            holder.duration.visibility = if (item.duration.isNullOrBlank()) View.GONE else View.VISIBLE
            // Always go through Coil so it cancels any in-flight request bound to this recycled
            // view (prevents a stale/wrong poster); explicitly clear when there's no thumbnail.
            if (item.thumbnailUrl != null) {
                holder.thumb.load(item.thumbnailUrl) { crossfade(true) }
            } else {
                holder.thumb.dispose()
                holder.thumb.setImageDrawable(null)
            }
            holder.itemView.setOnClickListener { onClick(item) }
        }
    }

    companion object {
        /** Not of this screen: the queue keeps it after the screen is gone. */
        private fun playerIntent(context: Context, item: VideoStreamExtractor.VkVideoItem) =
            Intent(context, PlayerActivity::class.java).apply {
                action = Intent.ACTION_VIEW
                data = Uri.parse(item.url)
                putExtra(PlayerActivity.EXTRA_TITLE, item.title)
                putExtra(PlayerActivity.EXTRA_FROM_LIST, true)
                item.thumbnailUrl?.let {
                    InternalLaunch.mark(this)   // the player fetches a poster only when we ask
                    putExtra(PlayerActivity.EXTRA_POSTER_URL, it)
                }
            }

        const val EXTRA_OWNER_ID = "vk_owner_id"
        const val EXTRA_PLAYLIST_ID = "vk_playlist_id"
        // Original Sources URL to refresh once the real community name is known (set by the classifier).
        const val EXTRA_REMEMBER_URL = "vk_remember_url"
        const val EXTRA_TITLE_FILTER = "vk_title_filter"
        const val EXTRA_TITLE = "vk_screen_title"
        const val EXTRA_BOOSTY_URL = "vk_boosty_url"
        private const val CACHE_TTL_MS = 10 * 60 * 1000L  // 10 minutes
    }
}
