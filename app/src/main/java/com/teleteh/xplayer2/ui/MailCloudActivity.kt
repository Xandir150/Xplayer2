package com.teleteh.xplayer2.ui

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
import com.teleteh.xplayer2.data.network.WebSourceType
import com.teleteh.xplayer2.player.InternalLaunch
import com.teleteh.xplayer2.player.PlayerActivity
import com.teleteh.xplayer2.ui.glasses.HeadMenu
import com.teleteh.xplayer2.ui.glasses.VideoListPage
import com.teleteh.xplayer2.util.MailCloudApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Browses a Mail.ru Cloud (Облако Mail.ru) PUBLIC link and plays its videos. Mirrors
 * [YaDiskActivity] (and reuses its layout/row), minus the per-quality streams — the public file is
 * served as the original, so playback is always maximum quality.
 *
 * Launched with [EXTRA_PUBLIC_KEY] (the "weblink": the part after `/public/`, possibly a subfolder).
 * On open it asks the public API what the link is:
 *   - a single file -> resolve its stream URL and hand it straight to the player, then close;
 *   - a folder      -> list its subfolders (drill in = a new instance with the child weblink, so the
 *                      system back stack is the folder history) and its video files.
 *
 * Stream URLs are short-lived, so a fresh one is resolved at play time.
 */
class MailCloudActivity : AppCompatActivity() {

    private lateinit var adapter: CloudFolderAdapter<MailCloudApi.Entry>
    private lateinit var progress: ProgressBar
    private lateinit var message: ListMessage
    private lateinit var weblink: String
    private var rememberUrl: String? = null   // set only on the first open → remember a folder once
    private var resolving: Job? = null        // the video being opened

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_vk_club)
        com.teleteh.xplayer2.ui.util.TvFocus.prepareScreen(findViewById(android.R.id.content))

        findViewById<com.teleteh.xplayer2.ui.fold.FoldBrowserLayout>(R.id.foldBrowser).observe(this)
        val toolbar = findViewById<MaterialToolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        supportActionBar?.title =
            intent.getStringExtra(EXTRA_TITLE)?.takeIf { it.isNotBlank() } ?: getString(R.string.mailru_title)
        toolbar.setNavigationOnClickListener { finish() }
        HeadMenu.attach(this, VideoListPage(this))

        findViewById<View>(R.id.btnBoosty).visibility = View.GONE

        val rv = findViewById<RecyclerView>(R.id.rvVideos)
        progress = findViewById(R.id.progress)
        message = ListMessage(this) { load() }
        rv.layoutManager = LinearLayoutManager(this)
        adapter = CloudFolderAdapter(
            describe = { CloudEntry(it.name, it.isDir, it.sizeBytes) },
            onFiltered = message::showSearch,
            onClick = ::onEntry,
        )
        rv.adapter = adapter

        val search = findViewById<EditText>(R.id.etSearch)
        search.doAfterTextChanged { adapter.filter(it?.toString().orEmpty()) }
        SbsFieldEntry.attach(search)

        // EXTRA_PUBLIC_KEY is the weblink; tolerate a full share URL too (saved sources store the URL).
        val raw = intent.getStringExtra(EXTRA_PUBLIC_KEY)?.takeIf { it.isNotBlank() }
            ?: run { finish(); return }
        weblink = MailCloudApi.weblinkFromUrl(raw) ?: raw
        rememberUrl = intent.getStringExtra(EXTRA_REMEMBER_URL)?.takeIf { it.isNotBlank() }
        load()
    }

    private fun load() {
        progress.visibility = View.VISIBLE
        message.hide()
        lifecycleScope.launch {
            // No runCatching around the API calls here: they answer null on failure themselves, and it
            // would swallow the cancellation, so the player opened after the user had left the screen.
            val listing = MailCloudApi.browse(weblink)
            if (listing == null) {
                progress.visibility = View.GONE
                message.show(R.string.mailru_error, canRetry = true)
                return@launch
            }
            if (listing.isFile) {
                // The shared link itself is a single video — resolve + play, then close the browser.
                playFile(listing.fileWeblink ?: weblink, listing.fileName, finishAfter = true)
                return@launch
            }
            // Confirmed a FOLDER: remember it as a network source so it's a row in the Sources tab
            // next time. Only the original link is remembered (EXTRA_REMEMBER_URL is set on the first
            // open, not on subfolder drill-ins), so single-file links never get saved.
            rememberUrl?.let {
                val title = intent.getStringExtra(EXTRA_TITLE)?.takeIf { t -> t.isNotBlank() }
                    ?: listing.folderName?.takeIf { t -> t.isNotBlank() }
                    ?: getString(R.string.mailru_title)
                WebSourceStore(this@MailCloudActivity)
                    .addOrUpdate(WebSourceType.MAILRU_FOLDER, title, it)
            }
            progress.visibility = View.GONE
            adapter.submit(listing.entries)
            if (listing.truncated) {
                HeadMenu.tell(this@MailCloudActivity, R.string.list_incomplete)
            }
            if (listing.entries.isEmpty()) {
                message.show(if (listing.truncated) R.string.list_incomplete else R.string.mailru_empty,
                    canRetry = listing.truncated)
            }
        }
    }

    private fun onEntry(e: MailCloudApi.Entry) {
        if (e.isDir) {
            // Or the player would open on top of the folder.
            resolving?.cancel()
            progress.visibility = View.GONE
            startActivity(Intent(this, MailCloudActivity::class.java).apply {
                putExtra(EXTRA_PUBLIC_KEY, e.weblink)
                putExtra(EXTRA_TITLE, e.name)
            })
        } else {
            playFile(e.weblink, e.name, finishAfter = false)
        }
    }

    /** Resolve a fresh stream URL for [fileWeblink] and open it in the player. */
    private fun playFile(fileWeblink: String, name: String?, finishAfter: Boolean) {
        resolving?.cancel()
        progress.visibility = View.VISIBLE
        resolving = lifecycleScope.launch {
            val href = MailCloudApi.resolveHref(fileWeblink)
            progress.visibility = View.GONE
            if (href.isNullOrBlank()) {
                HeadMenu.tell(this@MailCloudActivity, R.string.mailru_error)
                if (finishAfter) finish()
                return@launch
            }
            startActivity(Intent(this@MailCloudActivity, PlayerActivity::class.java).apply {
                InternalLaunch.mark(this)   // the player takes the recents key only from us
                action = Intent.ACTION_VIEW
                data = Uri.parse(href)
                putExtra(PlayerActivity.EXTRA_TITLE, name)
                putExtra(PlayerActivity.EXTRA_FROM_LIST, !finishAfter)
                // Durable identity so it lands in Recents and replays (the stream URL expires).
                putExtra(PlayerActivity.EXTRA_RECENT_URI, MailCloudApi.publicUrl(fileWeblink))
            })
            if (finishAfter) finish()
        }
    }

    companion object {
        const val EXTRA_PUBLIC_KEY = "mailru_weblink"
        const val EXTRA_TITLE = "mailru_title"

        /** When set (only on the first open, not subfolder drill-ins), remember this public link as
         *  a [WebSourceType.MAILRU_FOLDER] source once the listing confirms it's a folder. */
        const val EXTRA_REMEMBER_URL = "mailru_remember_url"
    }
}
