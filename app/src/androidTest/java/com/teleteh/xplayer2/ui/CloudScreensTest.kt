package com.teleteh.xplayer2.ui

import android.app.Activity
import android.app.Instrumentation
import android.content.Context
import android.content.Intent
import android.text.format.Formatter
import android.view.View
import android.widget.EditText
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.recyclerview.widget.RecyclerView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.google.android.material.appbar.MaterialToolbar
import com.teleteh.xplayer2.R
import com.teleteh.xplayer2.data.network.WebSourceStore
import com.teleteh.xplayer2.data.network.WebSourceType
import com.teleteh.xplayer2.player.InternalLaunch
import com.teleteh.xplayer2.player.PlayerActivity
import com.teleteh.xplayer2.util.CloudHttp
import com.teleteh.xplayer2.util.WebSourceClassifier
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * What the screens of a shared Yandex Disk or Mail.ru Cloud folder do: the rows, the title, what is
 * remembered and what the player is given. The services are answered here, and the player is not
 * started. Only the ways in that the app itself uses are used, not the screens' class names.
 */
@RunWith(AndroidJUnit4::class)
class CloudScreensTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext
    private val asked = CopyOnWriteArrayList<String>()
    @Volatile private var answer: (String) -> String? = { null }
    private val played = CopyOnWriteArrayList<Intent>()
    private val sent = CopyOnWriteArrayList<ByteArrayOutputStream>()
    private lateinit var realOpen: (String) -> HttpURLConnection

    private val player = object : Instrumentation.ActivityMonitor() {
        override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
            if (intent.component?.className != PlayerActivity::class.java.name) return null
            played.add(intent)
            return Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null)
        }
    }

    @Before fun setUp() {
        forget()
        realOpen = CloudHttp.open
        CloudHttp.open = { url ->
            val plain = URLDecoder.decode(url, "UTF-8")
            asked.add(plain)
            Answered(url, answer(plain)).also { sent.add(it.body) }
        }
        instrumentation.addMonitor(player)
    }

    @After fun tearDown() {
        instrumentation.runOnMainSync { screens().forEach { it.finish() } }
        // Or the next test would read the rows of the screen that is going away.
        try {
            await("the screens to close") { screens().isEmpty() }
        } finally {
            instrumentation.removeMonitor(player)
            CloudHttp.open = realOpen
            forget()
        }
    }

    // ----- Yandex Disk -----

    @Test fun yandexLinkOpensTheFolderAndRemembersItByItsName() {
        answer = yandex()
        openLink(YA_LINK)
        assertRows("Season", "clip.mp4")
        await("the title") { title() == context.getString(R.string.yadisk_title) }
        val saved = saved().single()
        assertEquals(WebSourceType.YADISK_FOLDER, saved.type)
        assertEquals("Films", saved.title)
        assertEquals(YA_LINK, saved.url)
    }

    @Test fun yandexVideoPlaysWithItsQualities() {
        answer = yandex(qualities = true)
        openLink(YA_LINK)
        assertRows("Season", "clip.mp4")
        tapRow(1)
        val intent = playedIntent()
        assertAskedForQualities("K:/clip.mp4")
        assertEquals("https://host.invalid/master.m3u8", intent.dataString)
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertTrue(InternalLaunch.isInternal(intent))
        assertEquals("clip.mp4", intent.getStringExtra(PlayerActivity.EXTRA_TITLE))
        assertTrue(intent.getBooleanExtra(PlayerActivity.EXTRA_FROM_LIST, false))
        assertEquals("https://host.invalid/p?size=XL", intent.getStringExtra(PlayerActivity.EXTRA_POSTER_URL))
        assertEquals("https://yadi.sk/i/abc", intent.getStringExtra(PlayerActivity.EXTRA_RECENT_URI))
        assertArrayEquals(arrayOf("Auto", "720p"), intent.getStringArrayExtra(PlayerActivity.EXTRA_STREAM_LABELS))
        assertArrayEquals(
            arrayOf("https://host.invalid/master.m3u8", "https://host.invalid/720.m3u8"),
            intent.getStringArrayExtra(PlayerActivity.EXTRA_STREAM_URLS),
        )
    }

    /** Then the history has the file's address in the folder, not the one that expires. */
    @Test fun yandexVideoWithoutItsOwnLinkIsKeptByItsPlaceInTheFolder() {
        val service = yandex()
        answer = { service(it)?.replace(Regex(",\\s*\"public_url\":\"[^\"]*\""), "") }
        openLink(YA_LINK)
        assertRows("Season", "clip.mp4")
        tapRow(1)
        assertEquals("$YA_LINK/clip.mp4", playedIntent().getStringExtra(PlayerActivity.EXTRA_RECENT_URI))
    }

    /** What the history opens, and what the browser shows for a file in a shared folder. */
    @Test fun yandexAddressOfAFileInAFolderPlaysIt() {
        val link = "$YA_LINK/Season/one.mp4"
        answer = { url ->
            when {
                "path=/Season/one.mp4" !in url || "public_key=$YA_LINK&" !in url -> null
                "/download?" in url -> """{"href":"https://host.invalid/signed.mp4"}"""
                else -> """{"type":"file","name":"one.mp4","path":"/Season/one.mp4"}"""
            }
        }
        openLink("$link?uid=1")
        val intent = playedIntent()
        assertEquals("https://host.invalid/signed.mp4", intent.dataString)
        assertEquals("one.mp4", intent.getStringExtra(PlayerActivity.EXTRA_TITLE))
        assertEquals(link, intent.getStringExtra(PlayerActivity.EXTRA_RECENT_URI))
        assertTrue(saved().isEmpty())
    }

    @Test fun yandexVideoWithoutQualitiesPlaysTheOriginal() {
        answer = yandex(qualities = false)
        openLink(YA_LINK)
        assertRows("Season", "clip.mp4")
        tapRow(1)
        val intent = playedIntent()
        assertEquals("https://host.invalid/signed.mp4", intent.dataString)
        assertNull(intent.getStringArrayExtra(PlayerActivity.EXTRA_STREAM_URLS))
        assertTrue(asked.any { "/download?" in it && "path=/clip.mp4" in it })
    }

    @Test fun yandexVideoFallsBackToTheAddressInTheListing() {
        val folder = yandex()
        answer = { url -> if ("/download?" in url) null else folder(url) }
        openLink(YA_LINK)
        assertRows("Season", "clip.mp4")
        tapRow(1)
        assertEquals("https://host.invalid/direct.mp4", playedIntent().dataString)
    }

    @Test fun yandexSubfolderIsAskedByItsPathAndBackReturns() {
        answer = yandex()
        openLink(YA_LINK)
        assertRows("Season", "clip.mp4")
        val before = allSaved()
        tapRow(0)
        await("the subfolder") { title() == "Season" && rows() == listOf("Season", "clip.mp4") }
        assertTrue(asked.any { "path=/Season" in it && "public_key=$YA_LINK" in it })
        assertEquals(before, allSaved())
        back()
        await("the first folder") { title() == context.getString(R.string.yadisk_title) }
    }

    @Test fun yandexRowsSayWhatTheyAre() {
        answer = yandex()
        openLink(YA_LINK)
        assertRows("Season", "clip.mp4")
        assertSubtitles()
    }

    @Test fun yandexSearchLeavesWhatMatches() {
        answer = yandex()
        openLink(YA_LINK)
        assertRows("Season", "clip.mp4")
        search("CLI")
        assertRows("clip.mp4")
        search("zzz")
        await("the note") { message() == context.getString(R.string.search_nothing_found) }
    }

    @Test fun yandexFolderThatCannotBeReadWholeOffersToTryAgain() {
        answer = { """{"type":"dir","name":"Films","_embedded":{"total":5,"items":[]}}""" }
        openLink(YA_LINK)
        await("the note") { message() == context.getString(R.string.list_incomplete) && retryShown() }
    }

    @Test fun yandexSharedFilePlaysAndTheScreenCloses() {
        answer = yandexFile()
        openLink(YA_FILE_LINK)
        val intent = playedIntent()
        assertEquals("https://host.invalid/signed.mp4", intent.dataString)
        assertEquals("one.mp4", intent.getStringExtra(PlayerActivity.EXTRA_TITLE))
        assertEquals(false, intent.getBooleanExtra(PlayerActivity.EXTRA_FROM_LIST, true))
        assertEquals(YA_FILE_LINK, intent.getStringExtra(PlayerActivity.EXTRA_RECENT_URI))
        assertNull(intent.getStringExtra(PlayerActivity.EXTRA_POSTER_URL))
        await("the screen to close") { screens().isEmpty() }
        assertTrue(saved().isEmpty())
    }

    @Test fun yandexSharedFileHasItsQualitiesAndPoster() {
        answer = yandexFile(""","public_key":"K","preview":"https://host.invalid/p?size=S"""", qualities = true)
        openLink(YA_FILE_LINK)
        val intent = playedIntent()
        assertAskedForQualities("K:/")
        assertEquals("https://host.invalid/master.m3u8", intent.dataString)
        assertEquals("https://host.invalid/p?size=XL", intent.getStringExtra(PlayerActivity.EXTRA_POSTER_URL))
        assertArrayEquals(arrayOf("Auto", "720p"), intent.getStringArrayExtra(PlayerActivity.EXTRA_STREAM_LABELS))
    }

    @Test fun yandexSavedFolderOpensAndIsNotSavedAgain() {
        WebSourceStore(context).addOrUpdate(WebSourceType.YADISK_FOLDER, "My films", YA_LINK)
        answer = yandex()
        openSaved(WebSourceType.YADISK_FOLDER, YA_LINK)
        assertRows("Season", "clip.mp4")
        await("the title") { title() == context.getString(R.string.yadisk_title) }
        assertEquals("My films", saved().single().title)
    }

    @Test fun yandexFailureOffersToTryAgain() {
        openLink(YA_LINK)
        await("the error") { message() == context.getString(R.string.yadisk_error) && retryShown() }
        assertTrue(saved().isEmpty())
        answer = yandex()
        retry()
        assertRows("Season", "clip.mp4")
    }

    @Test fun yandexEmptyFolderSaysSo() {
        answer = { """{"type":"dir","name":"Films","_embedded":{"total":0,"items":[]}}""" }
        openLink(YA_LINK)
        await("the note") { message() == context.getString(R.string.folder_empty) && !retryShown() }
    }

    // ----- Mail.ru Cloud -----

    @Test fun mailLinkOpensTheFolderAndRemembersItByItsName() {
        answer = mail()
        openLink(MAIL_LINK)
        assertRows("Season", "clip.mp4")
        await("the title") { title() == context.getString(R.string.mailru_title) }
        val saved = saved().single()
        assertEquals(WebSourceType.MAILRU_FOLDER, saved.type)
        assertEquals("Kino", saved.title)
        assertEquals(MAIL_LINK, saved.url)
    }

    @Test fun mailVideoPlays() {
        answer = mail()
        openLink(MAIL_LINK)
        assertRows("Season", "clip.mp4")
        tapRow(1)
        val intent = playedIntent()
        assertEquals("https://host.invalid/get/aaa/bbb/clip.mp4", intent.dataString)
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertTrue(InternalLaunch.isInternal(intent))
        assertEquals("clip.mp4", intent.getStringExtra(PlayerActivity.EXTRA_TITLE))
        assertTrue(intent.getBooleanExtra(PlayerActivity.EXTRA_FROM_LIST, false))
        assertNull(intent.getStringExtra(PlayerActivity.EXTRA_POSTER_URL))
        assertNull(intent.getStringArrayExtra(PlayerActivity.EXTRA_STREAM_URLS))
        assertEquals("$MAIL_LINK/clip.mp4", intent.getStringExtra(PlayerActivity.EXTRA_RECENT_URI))
    }

    @Test fun mailSubfolderIsAskedByItsOwnLinkAndIsNotRemembered() {
        answer = mail()
        openLink(MAIL_LINK)
        assertRows("Season", "clip.mp4")
        val before = allSaved()
        tapRow(0)
        await("the subfolder") { title() == "Season" && rows() == listOf("Season", "clip.mp4") }
        assertTrue(asked.any { "weblink=aaa/bbb/Season" in it })
        assertEquals(before, allSaved())
    }

    @Test fun mailRowsSayWhatTheyAre() {
        answer = mail()
        openLink(MAIL_LINK)
        assertRows("Season", "clip.mp4")
        assertSubtitles()
    }

    @Test fun mailOldListingIsReadWhenTheNewOneFails() {
        answer = { url ->
            if ("api/v2/folder" in url) {
                """{"status":200,"body":{"type":"folder","list":[
                    {"kind":"file","name":"old.mp4","weblink":"aaa/bbb/old.mp4"}]}}"""
            } else null
        }
        openLink(MAIL_LINK)
        assertRows("old.mp4")
        // The folder has no name here, so the service gives it.
        assertEquals(context.getString(R.string.mailru_title), saved().single().title)
    }

    @Test fun mailVideoWithoutAnAddressLeavesTheFolder() {
        val folder = mail()
        answer = { url -> if ("dispatcher" in url) null else folder(url) }
        openLink(MAIL_LINK)
        assertRows("Season", "clip.mp4")
        tapRow(1)
        await("the request to end") { asked.any { "dispatcher" in it } && !busy() }
        assertTrue(played.isEmpty())
        assertRows("Season", "clip.mp4")
    }

    @Test fun mailSharedFileWithoutAnAddressClosesTheScreen() {
        answer = { url -> if ("dispatcher" in url) null else """{"type":"file","name":"one.mp4","weblink":"aaa/bbb"}""" }
        openLink(MAIL_LINK)
        await("the screen to close") { asked.any { "dispatcher" in it } && screens().isEmpty() }
        assertTrue(played.isEmpty())
    }

    @Test fun mailFolderOpenedWhileAVideoIsAskedForStaysOnTop() {
        val folder = mail()
        val gate = CountDownLatch(1)
        answer = { url ->
            if ("dispatcher" in url) gate.await(PATIENCE, TimeUnit.MILLISECONDS)
            folder(url)
        }
        openLink(MAIL_LINK)
        assertRows("Season", "clip.mp4")
        tapRow(1)
        await("the address to be asked for") { asked.any { "dispatcher" in it } }
        tapRow(0)
        await("the subfolder") { title() == "Season" }
        gate.countDown()
        Thread.sleep(SETTLE)
        instrumentation.waitForIdleSync()
        assertTrue(played.isEmpty())
    }

    @Test fun mailSharedFilePlaysAndTheScreenCloses() {
        answer = { url ->
            when {
                "dispatcher" in url -> SHARD
                else -> """{"type":"file","name":"one.mp4","weblink":"aaa/bbb"}"""
            }
        }
        openLink(MAIL_LINK)
        val intent = playedIntent()
        assertEquals("https://host.invalid/get/aaa/bbb", intent.dataString)
        assertEquals("one.mp4", intent.getStringExtra(PlayerActivity.EXTRA_TITLE))
        assertEquals(false, intent.getBooleanExtra(PlayerActivity.EXTRA_FROM_LIST, true))
        assertEquals(MAIL_LINK, intent.getStringExtra(PlayerActivity.EXTRA_RECENT_URI))
        await("the screen to close") { screens().isEmpty() }
        assertTrue(saved().isEmpty())
    }

    @Test fun mailSavedFolderOpensByItsWholeAddressAndIsNotSavedAgain() {
        WebSourceStore(context).addOrUpdate(WebSourceType.MAILRU_FOLDER, "My films", MAIL_LINK)
        answer = mail()
        openSaved(WebSourceType.MAILRU_FOLDER, MAIL_LINK)
        assertRows("Season", "clip.mp4")
        assertTrue(asked.any { "weblink=aaa/bbb&" in it })
        assertEquals("My films", saved().single().title)
    }

    @Test fun mailFailureOffersToTryAgain() {
        openLink(MAIL_LINK)
        await("the error") { message() == context.getString(R.string.mailru_error) && retryShown() }
        assertTrue(saved().isEmpty())
        answer = mail()
        retry()
        assertRows("Season", "clip.mp4")
    }

    @Test fun mailEmptyFolderSaysSo() {
        answer = { """{"type":"folder","name":"Kino","list":[]}""" }
        openLink(MAIL_LINK)
        await("the note") { message() == context.getString(R.string.folder_empty) && !retryShown() }
    }

    // ----- the services -----

    /** A link to one file; [more] is added to what the service says of it. */
    private fun yandexFile(more: String = "", qualities: Boolean = false): (String) -> String? = { url ->
        when {
            "/download?" in url -> """{"href":"https://host.invalid/signed.mp4"}"""
            "get-video-streams" in url -> STREAMS
            url.startsWith(YA_API) ->
                """{"type":"file","name":"one.mp4","path":"/","file":"https://host.invalid/direct.mp4"$more}"""
            url.startsWith(YA_FILE_LINK) && qualities -> PAGE_WITH_TOKEN
            else -> null
        }
    }

    private fun yandex(qualities: Boolean = false): (String) -> String? = { url ->
        when {
            "/download?" in url -> """{"href":"https://host.invalid/signed.mp4"}"""
            "get-video-streams" in url -> STREAMS
            url.startsWith(YA_API) -> """{"type":"dir","name":"Films","_embedded":{"total":3,"items":[
                {"type":"dir","name":"Season","path":"/Season"},
                {"type":"file","name":"clip.mp4","path":"/clip.mp4","size":1048576,"public_key":"K",
                 "file":"https://host.invalid/direct.mp4","preview":"https://host.invalid/p?size=S",
                 "public_url":"https://yadi.sk/i/abc"},
                {"type":"file","name":"notes.txt","path":"/notes.txt"}]}}"""
            // The public page, from which the token for the qualities is read.
            url.startsWith(YA_LINK) && qualities -> PAGE_WITH_TOKEN
            else -> null
        }
    }

    private fun mail(): (String) -> String? = { url ->
        when {
            "dispatcher" in url -> SHARD
            "api/v4/public/list" in url -> """{"type":"folder","name":"Kino","list":[
                {"type":"folder","name":"Season","weblink":"aaa/bbb/Season"},
                {"type":"file","name":"clip.mp4","weblink":"aaa/bbb/clip.mp4","size":1048576},
                {"type":"file","name":"notes.txt","weblink":"aaa/bbb/notes.txt"}]}"""
            else -> null
        }
    }

    /** What the app asks the service for the qualities of one file. */
    private fun assertAskedForQualities(hash: String) {
        val request = JSONObject(sent.map { it.toString() }.single { it.isNotEmpty() })
        assertEquals(hash, request.getString("hash"))
        assertEquals("token", request.getString("sk"))
    }

    /** [answer] is null for a request that fails. [body] is what the app sends. */
    private class Answered(url: String, private val answer: String?) : HttpURLConnection(URL(url)) {
        val body = ByteArrayOutputStream()
        override fun getResponseCode() = if (answer == null) 500 else 200
        override fun getInputStream(): InputStream = answer.orEmpty().byteInputStream()
        override fun getErrorStream(): InputStream? = null
        override fun getOutputStream(): OutputStream = body
        override fun getHeaderFields(): MutableMap<String, MutableList<String>> = mutableMapOf()
        override fun connect() = Unit
        override fun disconnect() = Unit
        override fun usingProxy() = false
    }

    // ----- the screen -----

    private fun openLink(url: String) = instrumentation.runOnMainSync {
        val intent = WebSourceClassifier.openIntent(context, url, WebSourceClassifier.classify(url))!!
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun openSaved(type: WebSourceType, url: String) = instrumentation.runOnMainSync {
        val intent = WebSourceClassifier.savedFolderIntent(context, type, url)!!
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Main thread only. Every screen that is not yet destroyed. */
    private fun screens(): List<Activity> = Stage.values().filter { it != Stage.DESTROYED }
        .flatMap { ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(it) }

    private fun <T> onTop(read: (Activity) -> T?): T? = ActivityLifecycleMonitorRegistry.getInstance()
        .getActivitiesInStage(Stage.RESUMED).firstOrNull()?.let(read)

    private fun title(): String? = onTop { it.findViewById<MaterialToolbar>(R.id.toolbar)?.title?.toString() }

    private fun rows(): List<String>? = onTop { screen ->
        val list = screen.findViewById<RecyclerView>(R.id.rvVideos) ?: return@onTop null
        (0 until (list.adapter?.itemCount ?: 0)).mapNotNull {
            list.findViewHolderForAdapterPosition(it)?.itemView?.findViewById<TextView>(R.id.tvTitle)?.text?.toString()
        }
    }

    private fun message(): String? = onTop {
        val box = it.findViewById<View>(R.id.listMessage)
        it.findViewById<TextView>(R.id.tvEmpty)?.text?.toString()?.takeIf { _ -> box?.visibility == View.VISIBLE }
    }

    /** The rows have a button of the same id, so it is looked for under the message. */
    private fun retryButton(screen: Activity): View? =
        screen.findViewById<View>(R.id.listMessage)?.findViewById(R.id.btnRetry)

    private fun retryShown(): Boolean = onTop { retryButton(it)?.visibility == View.VISIBLE } == true

    private fun retry() = instrumentation.runOnMainSync {
        onTop { retryButton(it)!!.performClick() }
    }

    private fun tapRow(position: Int) = instrumentation.runOnMainSync {
        onTop {
            it.findViewById<RecyclerView>(R.id.rvVideos)
                .findViewHolderForAdapterPosition(position)!!.itemView.performClick()
        }
    }

    /** Main thread only, as [await] calls it. */
    private fun busy(): Boolean = onTop { it.findViewById<View>(R.id.progress)?.visibility == View.VISIBLE } == true

    private fun search(text: String) = instrumentation.runOnMainSync {
        onTop { it.findViewById<EditText>(R.id.etSearch).setText(text) }
    }

    private fun back() = instrumentation.runOnMainSync {
        onTop { (it as ComponentActivity).onBackPressedDispatcher.onBackPressed() }
    }

    /** The folder says so, the video says its size. */
    private fun assertSubtitles() {
        val expected = listOf(
            context.getString(R.string.dlna_folder_subtitle),
            Formatter.formatShortFileSize(context, 1048576),
        )
        await("subtitles $expected") {
            onTop { screen ->
                val list = screen.findViewById<RecyclerView>(R.id.rvVideos)
                (0 until 2).map {
                    list.findViewHolderForAdapterPosition(it)?.itemView
                        ?.findViewById<TextView>(R.id.tvSubtitle)?.text?.toString()
                }
            } == expected
        }
    }

    private fun assertRows(vararg names: String) = await("rows ${names.toList()}") { rows() == names.toList() }

    private fun playedIntent(): Intent {
        await("the player") { played.isNotEmpty() }
        return played.first()
    }

    /** [check] runs on the main thread until it holds. */
    private fun await(what: String, check: () -> Boolean) {
        val end = System.currentTimeMillis() + PATIENCE
        while (System.currentTimeMillis() < end) {
            var ok = false
            instrumentation.runOnMainSync { ok = check() }
            if (ok) return
            Thread.sleep(50)
        }
        throw AssertionError("No $what; asked $asked")
    }

    private fun saved() = WebSourceStore(context).getAll().filter { it.url in LINKS }

    private fun allSaved() = WebSourceStore(context).getAll().map { it.title to it.url }

    private fun forget() = LINKS.forEach { WebSourceStore(context).remove(it) }

    private companion object {
        const val YA_LINK = "https://disk.yandex.ru/d/test-folder"
        const val YA_FILE_LINK = "https://disk.yandex.ru/i/test-file"
        const val YA_API = "https://cloud-api.yandex.net/v1/disk/public/resources?"
        const val MAIL_LINK = "https://cloud.mail.ru/public/aaa/bbb"
        const val SHARD = """{"body":{"weblink_get":[{"url":"https://host.invalid/get"}]}}"""
        const val STREAMS = """{"data":{"videos":[
            {"dimension":"720p","url":"https://host.invalid/720.m3u8","size":{"height":720}},
            {"dimension":"adaptive","url":"https://host.invalid/master.m3u8"}]}}"""
        const val PAGE_WITH_TOKEN = """{"environment":{"sk":"token"}}"""
        val LINKS = listOf(YA_LINK, YA_FILE_LINK, MAIL_LINK)
        const val PATIENCE = 10_000L
        const val SETTLE = 500L
    }
}
