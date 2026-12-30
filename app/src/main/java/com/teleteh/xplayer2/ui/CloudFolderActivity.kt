package com.teleteh.xplayer2.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.ProgressBar
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.appbar.MaterialToolbar
import com.teleteh.xplayer2.R
import com.teleteh.xplayer2.data.network.WebSourceStore
import com.teleteh.xplayer2.player.InternalLaunch
import com.teleteh.xplayer2.player.PlayQueue
import com.teleteh.xplayer2.player.PlayerActivity
import com.teleteh.xplayer2.ui.glasses.HeadMenu
import com.teleteh.xplayer2.ui.glasses.VideoListPage
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Browses a PUBLIC link of Yandex Disk or Mail.ru Cloud and plays its videos. Reuses the VK-club
 * screen layout. On open it asks the service what is at the link:
 *   - a single file -> get its address and hand it straight to the player, then close;
 *   - a folder      -> list its subfolders (drill in = a new instance of this screen, so the system
 *                      back stack is the folder history) and its video files.
 *
 * The addresses that play are short-lived, so a fresh one is asked for at play time.
 */
class CloudFolderActivity : AppCompatActivity() {

    private lateinit var adapter: CloudFolderAdapter
    private lateinit var progress: ProgressBar
    private lateinit var message: ListMessage
    private lateinit var place: CloudPlace
    private var rememberUrl: String? = null   // set only on the first open → remember a folder once
    private var resolving: Job? = null        // the video being opened

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val service = CloudService.entries.firstOrNull { it.name == intent.getStringExtra(EXTRA_SERVICE) }
        val link = intent.getStringExtra(EXTRA_LINK)?.takeIf { it.isNotBlank() }
        if (service == null || link == null) {
            finish()
            return
        }
        place = CloudPlace(service, link, intent.getStringExtra(EXTRA_PATH))
        rememberUrl = intent.getStringExtra(EXTRA_REMEMBER_URL)?.takeIf { it.isNotBlank() }

        setContentView(R.layout.activity_vk_club)
        com.teleteh.xplayer2.ui.util.TvFocus.prepareScreen(findViewById(android.R.id.content))

        findViewById<com.teleteh.xplayer2.ui.fold.FoldBrowserLayout>(R.id.foldBrowser).observe(this)
        val toolbar = findViewById<MaterialToolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        supportActionBar?.title =
            intent.getStringExtra(EXTRA_TITLE)?.takeIf { it.isNotBlank() } ?: getString(service.title)
        toolbar.setNavigationOnClickListener { finish() }
        HeadMenu.attach(this, VideoListPage(this))

        // The VK-club layout has an optional "Boosty" row at the top — not used here.
        findViewById<View>(R.id.btnBoosty).visibility = View.GONE

        val rv = findViewById<RecyclerView>(R.id.rvVideos)
        progress = findViewById(R.id.progress)
        message = ListMessage(this) { load() }
        rv.layoutManager = LinearLayoutManager(this)
        adapter = CloudFolderAdapter(onFiltered = message::showSearch, onClick = ::onItem)
        rv.adapter = adapter

        val search = findViewById<EditText>(R.id.etSearch)
        search.doAfterTextChanged { adapter.filter(it?.toString().orEmpty()) }
        SbsFieldEntry.attach(search)

        load()
    }

    private fun load() {
        progress.visibility = View.VISIBLE
        message.hide()
        lifecycleScope.launch {
            // No runCatching around the API calls here: they answer null on failure themselves, and it
            // would swallow the cancellation, so the player opened after the user had left the screen.
            when (val content = place.read()) {
                null -> {
                    progress.visibility = View.GONE
                    message.show(place.service.error, canRetry = true)
                }
                is CloudContent.SharedVideo -> play(content.video, finishAfter = true)
                is CloudContent.Folder -> show(content)
            }
        }
    }

    private fun show(folder: CloudContent.Folder) {
        // Confirmed a FOLDER: remember it as a network source so it's a row in the Sources tab next
        // time. Only the original link is remembered (EXTRA_REMEMBER_URL is set on the first open,
        // not on subfolder drill-ins), so single-file links never get saved.
        // The saved source has the folder's name, or the service's if the folder has none.
        rememberUrl?.let {
            WebSourceStore(this).addOrUpdate(place.service.source, folder.name ?: getString(place.service.title), it)
        }
        progress.visibility = View.GONE
        videos = folder.items.filterIsInstance<CloudItem.Video>().map { it.video }
        adapter.submit(folder.items)
        if (folder.truncated) {
            HeadMenu.tell(this, R.string.list_incomplete)
        }
        if (folder.items.isEmpty()) {
            message.show(if (folder.truncated) R.string.list_incomplete else place.service.empty,
                canRetry = folder.truncated)
        }
    }

    /** The videos of the folder on the screen, in its order. */
    private var videos: List<CloudVideo> = emptyList()

    private fun onItem(item: CloudItem) {
        when (item) {
            is CloudItem.Folder -> {
                // Or the player would open on top of the folder.
                resolving?.cancel()
                progress.visibility = View.GONE
                startActivity(intentFor(this, item.place, title = item.name))
            }
            is CloudItem.Video -> play(item.video, finishAfter = false)
        }
    }

    /** Get a fresh address of [video] and open it in the player. */
    private fun play(video: CloudVideo, finishAfter: Boolean) {
        resolving?.cancel()
        progress.visibility = View.VISIBLE
        resolving = lifecycleScope.launch {
            val address = video.address()
            progress.visibility = View.GONE
            if (address == null) {
                HeadMenu.tell(this@CloudFolderActivity, place.service.error)
                if (finishAfter) finish()
                return@launch
            }
            val intent = playerIntent(this@CloudFolderActivity, video, address, fromList = !finishAfter)
            // The videos of the folder are the player's previous and next.
            PlayQueue.around(videos, video, { it.title.orEmpty() }) { context, other ->
                other.address()?.let { playerIntent(context, other, it, fromList = true) }
            }?.let { PlayQueue.attach(intent, it) }
            startActivity(intent)
            if (finishAfter) finish()
        }
    }

    companion object {
        /** Not of this screen: the queue keeps it after the screen is gone. */
        private fun playerIntent(context: Context, video: CloudVideo, address: CloudAddress, fromList: Boolean) =
            Intent(context, PlayerActivity::class.java).apply {
                InternalLaunch.mark(this)   // the player takes the recents key only from us
                action = Intent.ACTION_VIEW
                data = Uri.parse(address.url)
                putExtra(PlayerActivity.EXTRA_TITLE, video.title)
                putExtra(PlayerActivity.EXTRA_FROM_LIST, fromList)
                video.poster?.let { putExtra(PlayerActivity.EXTRA_POSTER_URL, it) }
                // Durable identity so this lands in Recents and replays/resumes.
                if (!video.recentUri.isNullOrBlank()) putExtra(PlayerActivity.EXTRA_RECENT_URI, video.recentUri)
                if (address.streams.isNotEmpty()) {
                    // The player reads the arrays and offers the choice.
                    putExtra(PlayerActivity.EXTRA_STREAM_LABELS, address.streams.map { it.label }.toTypedArray())
                    putExtra(PlayerActivity.EXTRA_STREAM_URLS, address.streams.map { it.url }.toTypedArray())
                }
            }

        private const val EXTRA_SERVICE = "cloud_service"
        private const val EXTRA_LINK = "cloud_link"
        private const val EXTRA_PATH = "cloud_path"
        private const val EXTRA_TITLE = "cloud_title"
        private const val EXTRA_REMEMBER_URL = "cloud_remember_url"

        /**
         * The screen of [place]. [title] is the folder's name, known when it is opened from its
         * parent. [rememberUrl] is given on the first open of a link only: it is saved as a source
         * once the listing confirms that it is a folder.
         */
        internal fun intentFor(context: Context, place: CloudPlace, title: String? = null, rememberUrl: String? = null) =
            Intent(context, CloudFolderActivity::class.java)
                .putExtra(EXTRA_SERVICE, place.service.name)
                .putExtra(EXTRA_LINK, place.link)
                .putExtra(EXTRA_PATH, place.path)
                .putExtra(EXTRA_TITLE, title)
                .putExtra(EXTRA_REMEMBER_URL, rememberUrl)
    }
}
