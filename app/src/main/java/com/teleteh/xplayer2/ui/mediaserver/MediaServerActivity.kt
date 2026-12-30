package com.teleteh.xplayer2.ui.mediaserver

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.EditText
import android.widget.ProgressBar
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.appbar.MaterialToolbar
import com.teleteh.xplayer2.R
import com.teleteh.xplayer2.data.mediaserver.EntryType
import com.teleteh.xplayer2.data.mediaserver.FoundServer
import com.teleteh.xplayer2.data.mediaserver.MediaEntry
import com.teleteh.xplayer2.data.mediaserver.MediaLink
import com.teleteh.xplayer2.data.mediaserver.MediaServerApi
import com.teleteh.xplayer2.data.mediaserver.MediaServerException
import com.teleteh.xplayer2.data.mediaserver.MediaServerStore
import com.teleteh.xplayer2.data.mediaserver.MediaServers
import com.teleteh.xplayer2.data.mediaserver.PlaybackReports
import com.teleteh.xplayer2.data.mediaserver.SignedOutException
import com.teleteh.xplayer2.data.network.ServerUnreachableException
import com.teleteh.xplayer2.player.InternalLaunch
import com.teleteh.xplayer2.player.PlayQueue
import com.teleteh.xplayer2.player.PlayerActivity
import com.teleteh.xplayer2.ui.ListMessage
import com.teleteh.xplayer2.ui.SbsFieldEntry
import com.teleteh.xplayer2.ui.glasses.HeadMenu
import com.teleteh.xplayer2.ui.glasses.VideoListPage
import com.teleteh.xplayer2.ui.util.DisplayUtils
import com.teleteh.xplayer2.ui.util.TvFocus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The library of a signed-in media server: what is being watched and the libraries, then what is in
 * them. Each folder is a new instance of this screen, so Back walks up.
 */
class MediaServerActivity : AppCompatActivity() {

    private lateinit var adapter: MediaServerAdapter
    private lateinit var progress: ProgressBar
    private lateinit var message: ListMessage
    private lateinit var serverId: String
    private var folder: MediaEntry? = null
    private var loading: Job? = null
    private var signIn: SignInHandle? = null
    private var askedToSignIn = false
    private var shownOnce = false

    /** The films of this folder in its order: the previous and next ones of the one opened. */
    private var films: List<MediaEntry> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val server = intent.getStringExtra(EXTRA_SERVER)
        val account = server?.let { MediaServerStore(this).find(it) }
        if (server == null || account == null) {
            finish()
            return
        }
        serverId = server
        folder = intent.getStringExtra(EXTRA_ID)?.let { id ->
            val type = EntryType.entries.firstOrNull { it.name == intent.getStringExtra(EXTRA_TYPE) } ?: EntryType.FOLDER
            MediaEntry(id, type, intent.getStringExtra(EXTRA_TITLE).orEmpty(), collection = intent.getStringExtra(EXTRA_COLLECTION))
        }

        setContentView(R.layout.activity_vk_club)
        TvFocus.prepareScreen(findViewById(android.R.id.content))
        findViewById<com.teleteh.xplayer2.ui.fold.FoldBrowserLayout>(R.id.foldBrowser).observe(this)
        val toolbar = findViewById<MaterialToolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        supportActionBar?.title = folder?.title?.ifBlank { null } ?: account.name
        toolbar.setNavigationOnClickListener { finish() }
        HeadMenu.attach(this, VideoListPage(this))
        findViewById<View>(R.id.btnBoosty).visibility = View.GONE

        val list = findViewById<RecyclerView>(R.id.rvVideos)
        progress = findViewById(R.id.progress)
        message = ListMessage(this) {
            askedToSignIn = false
            load()
        }
        adapter = MediaServerAdapter(onFiltered = message::showSearch, onClick = ::onEntry)
        val density = resources.displayMetrics.density
        list.layoutManager = GridLayoutManager(this, spans(resources.configuration)).also { grid ->
            grid.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
                override fun getSpanSize(position: Int) = adapter.spanOf(position, grid.spanCount)
            }
        }
        list.adapter = adapter
        // The posters carry their own margins.
        list.setPadding((10 * density).toInt(), list.paddingTop, (10 * density).toInt(), list.paddingBottom)

        val search = findViewById<EditText>(R.id.etSearch)
        search.doAfterTextChanged { adapter.filter(it?.toString().orEmpty()) }
        SbsFieldEntry.attach(search)

        load()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // An unfolded or turned screen takes more posters in a row.
        val grid = findViewById<RecyclerView>(R.id.rvVideos)?.layoutManager as? GridLayoutManager ?: return
        grid.spanCount = spans(newConfig)
        grid.spanSizeLookup.invalidateSpanIndexCache()
    }

    private fun spans(configuration: Configuration) = (configuration.screenWidthDp / POSTER_DP).coerceIn(2, 8)

    override fun onRestart() {
        super.onRestart()
        // Back from a film: its place and what is next have changed.
        if (::adapter.isInitialized && signIn?.active() != true) load(quietly = true)
    }

    /** [quietly]: the list stays as it is until the new one is there, and a failure leaves it. */
    private fun load(quietly: Boolean = false) {
        loading?.cancel()
        if (!quietly || !shownOnce) {
            progress.visibility = View.VISIBLE
            message.hide()
        }
        loading = lifecycleScope.launch {
            try {
                if (quietly && shownOnce) {
                    // The player says where it stopped as it closes, which may be after we are back.
                    delay(REPORT_WAIT_MS)
                    PlaybackReports.settle()
                }
                val api = MediaServers(applicationContext).connect(serverId)
                val parent = folder
                val sections = if (parent == null) firstScreen(api)
                else listOf(MediaSection(null, api.children(parent)))
                progress.visibility = View.GONE
                message.hide()
                askedToSignIn = false
                // The rows of the first screen are no list to walk through.
                films = if (parent == null) emptyList()
                else sections.flatMap { it.entries }.filter { it.type.playable }
                adapter.submit(sections)
                shownOnce = true
                if (sections.all { it.entries.isEmpty() }) message.show(R.string.folder_empty)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Cannot read the media server (${e.javaClass.simpleName})")
                progress.visibility = View.GONE
                if (e is SignedOutException || (e as? MediaServerException)?.unauthorized == true) {
                    askToSignIn()
                } else if (!quietly || !shownOnce) {
                    message.show(
                        if (e is ServerUnreachableException || e is java.net.SocketException) {
                            R.string.playback_server_unavailable
                        } else R.string.network_folder_failed,
                        canRetry = true,
                    )
                }
            }
        }
    }

    private suspend fun firstScreen(api: MediaServerApi): List<MediaSection> = coroutineScope {
        // The two rows of the top are extras: the libraries show without them.
        suspend fun extra(read: suspend () -> List<MediaEntry>): List<MediaEntry> = try {
            read()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
        val libraries = async { api.libraries() }
        val continued = async { extra { api.continueWatching() } }
        val next = async { extra { api.nextUp() } }
        val begun = continued.await()
        listOf(
            MediaSection(R.string.media_continue_watching, begun),
            MediaSection(R.string.media_next_up, next.await().filter { entry -> begun.none { it.id == entry.id } }),
            MediaSection(R.string.media_libraries, libraries.await()),
        )
    }

    /** The server no longer takes the sign-in: the password changed, or the device was removed. */
    private fun askToSignIn() {
        message.show(R.string.media_server_signed_out, canRetry = true)
        val account = MediaServerStore(this).find(serverId) ?: return finish()
        // Once by itself: a given-up or refused sign-in must not bring the browser up on every return.
        if (askedToSignIn || signIn?.active() == true) return
        askedToSignIn = true
        val server = FoundServer(account.kind, account.id, account.name, account.address)
        signIn = showServerSignIn(this, lifecycleScope, server, account.userName) { load() }
    }

    private fun onEntry(entry: MediaEntry) {
        if (entry.type.playable) {
            // The queue outlives this screen: it must hold the server's name, not the screen.
            val server = serverId
            val intent = filmIntent(this, server, entry)
            PlayQueue.around(films, entry, ::queueName) { context, film -> filmIntent(context, server, film) }
                ?.let { PlayQueue.attach(intent, it) }
            intent.putExtra(PlayerActivity.EXTRA_FROM_LIST, true)
            DisplayUtils.startOnBestDisplay(this, intent)
        } else {
            startActivity(intentFor(this, serverId, entry))
        }
    }

    companion object {
        private const val TAG = "MediaServerActivity"
        private const val POSTER_DP = 120
        private const val REPORT_WAIT_MS = 1_000L
        private const val EXTRA_SERVER = "media_server"
        private const val EXTRA_ID = "media_folder"
        private const val EXTRA_TYPE = "media_type"
        private const val EXTRA_TITLE = "media_title"
        private const val EXTRA_COLLECTION = "media_collection"

        // The name is what the player calls the film until the server answers, and when it does not.
        private fun filmIntent(context: Context, serverId: String, film: MediaEntry) = InternalLaunch.mark(
            Intent(context, PlayerActivity::class.java)
                .setData(MediaLink.of(serverId, film.id))
                .putExtra(PlayerActivity.EXTRA_TITLE, queueName(film))
        )

        /**
         * Episodes of one season differ in their number only, so the next one follows by itself.
         * A film's second line is its year: with it, films of neighbouring years would pass for that.
         */
        private fun queueName(film: MediaEntry) = if (film.type == EntryType.EPISODE) {
            listOfNotNull(film.subtitle, film.title).distinct().joinToString(" ")
        } else film.title

        /** The screen of the server [serverId], or of [folder] on it. */
        internal fun intentFor(context: Context, serverId: String, folder: MediaEntry? = null) =
            Intent(context, MediaServerActivity::class.java)
                .putExtra(EXTRA_SERVER, serverId)
                .putExtra(EXTRA_ID, folder?.id)
                .putExtra(EXTRA_TYPE, folder?.type?.name)
                .putExtra(EXTRA_TITLE, folder?.title)
                .putExtra(EXTRA_COLLECTION, folder?.collection)
    }
}
