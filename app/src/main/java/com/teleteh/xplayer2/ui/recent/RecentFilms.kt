package com.teleteh.xplayer2.ui.recent

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.ScrollView
import android.widget.ImageView
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.RecyclerView
import coil3.dispose
import coil3.load
import com.teleteh.xplayer2.R
import com.teleteh.xplayer2.data.PosterStore
import com.teleteh.xplayer2.data.RecentEntry
import com.teleteh.xplayer2.data.RecentStore
import com.teleteh.xplayer2.data.displayName
import com.teleteh.xplayer2.data.needsDisplayName
import com.teleteh.xplayer2.player.PlayerActivity
import com.teleteh.xplayer2.ui.Sbs3dDialog
import com.teleteh.xplayer2.ui.glasses.HeadMenu
import com.teleteh.xplayer2.ui.util.DisplayUtils
import com.teleteh.xplayer2.ui.util.SceneryDrawable
import com.teleteh.xplayer2.ui.util.UndoBar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.concurrent.TimeUnit

// What the lists of watched films (Recent and Files) do in the same way.

/** Play a film of the history from where it was left. */
internal fun Fragment.openRecent(entry: RecentEntry) {
    // A click can arrive after the page has left the screen.
    val ctx = context ?: return
    val host = activity ?: return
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
            HeadMenu.tell(ctx, R.string.file_unavailable, Toast.LENGTH_LONG)
            return
        }
    }

    val intent = Intent(ctx, PlayerActivity::class.java)
    intent.data = uri
    intent.putExtra(PlayerActivity.EXTRA_START_POSITION_MS, entry.lastPositionMs)
    // Pass the stored title so PlayerActivity starts with the correct display title
    intent.putExtra(PlayerActivity.EXTRA_TITLE, entry.title)
    intent.putExtra(PlayerActivity.EXTRA_FROM_HISTORY, true)
    intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    DisplayUtils.startOnBestDisplay(host, intent)
}

/** Long press, by touch or on the OK key: a question first, for it is easy to do by accident. */
internal fun Fragment.confirmRemoveFilm(entry: RecentEntry, remove: () -> Unit) {
    Sbs3dDialog.builder(context ?: return)
        .setTitle(R.string.recent_delete_confirm)
        .setMessage(entry.title)
        .setPositiveButton(R.string.delete) { _, _ -> remove() }
        .setNegativeButton(android.R.string.cancel, null)
        .show()
}

/**
 * Takes a film out of the history, with a way back. [reload] shows the history as it is and calls
 * `shown` once the list has it.
 *
 * @param position where the film is in [list].
 * @param whenEmpty takes the selection when the list has no rows left.
 * @param above what the "Undo" bar must not cover, for a page with its own buttons under the list.
 * @param emptyPage what the page shows without films, with its own buttons.
 */
internal fun Fragment.removeFilm(
    entry: RecentEntry,
    list: RecyclerView,
    position: Int,
    whenEmpty: () -> View?,
    reload: (shown: () -> Unit) -> Unit,
    above: View? = null,
    emptyPage: ScrollView? = null,
) {
    val activity = activity ?: return
    val app = activity.applicationContext
    RecentStore(app).delete(entry.uri)
    reload {}
    UndoBar.show(
        activity, list, position, getString(R.string.recent_deleted),
        whenEmpty = whenEmpty,
        undo = { shown ->
            // Played again meanwhile: the newer record stays.
            if (RecentStore(app).find(entry.uri) == null) RecentStore(app).upsert(entry)
            if (view != null) reload(shown)
        },
        // The pictures go with the film, once there is no way back and it has not come back.
        gone = { if (RecentStore(app).find(entry.uri) == null) PosterStore.delete(app, entry.uri) },
        above = above ?: activity.findViewById(R.id.bottomBar),
        emptyPage = emptyPage,
    )
}

/** The film's own picture, else the drawn scene that stands in for it. */
internal fun ImageView.showFilmPicture(item: RecentEntry) {
    val file = PosterStore.find(context, item.uri)
    if (file == null) {
        dispose()
        scaleType = ImageView.ScaleType.CENTER_CROP
        setImageDrawable(SceneryDrawable(item.uri))
        return
    }
    load(file) {
        // The file keeps its name when the picture in it is replaced.
        memoryCacheKey("${file.path}:${file.lastModified()}")
        listener(onSuccess = { _, result ->
            // An upright poster is shown whole; a frame fills the card.
            scaleType = if (result.image.height > result.image.width) {
                ImageView.ScaleType.FIT_CENTER
            } else {
                ImageView.ScaleType.CENTER_CROP
            }
        })
    }
}

/** How far the film was watched, in words. */
internal fun recentSubtitle(context: Context, item: RecentEntry): String {
    if (item.completed) return context.getString(R.string.recent_completed)
    RecentCards.minutesLeft(item.lastPositionMs, item.durationMs)?.let {
        val hours = it / 60
        return when {
            hours == 0L -> context.getString(R.string.recent_left_min, it)
            it % 60 == 0L -> context.getString(R.string.recent_left_hours, hours)
            else -> context.getString(R.string.recent_left_hours_min, hours, it % 60)
        }
    }
    // Not started yet: its length says more than "Position: 00:00".
    if (item.lastPositionMs <= 0) return if (item.durationMs > 0) formatMs(item.durationMs) else ""
    return context.getString(R.string.recent_position_prefix) + formatMs(item.lastPositionMs)
}

private fun formatMs(ms: Long): String {
    val totalSec = TimeUnit.MILLISECONDS.toSeconds(ms)
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return if (h > 0) String.format(Locale.getDefault(), "%d:%02d:%02d", h, m, s)
    else String.format(Locale.getDefault(), "%02d:%02d", m, s)
}

/**
 * The names of films that are still opaque document IDs, asked from their provider and stored.
 * Returns [items] with the names found.
 */
internal suspend fun resolveRecentTitles(context: Context, items: List<RecentEntry>): List<RecentEntry> {
    val app = context.applicationContext
    val resolver: ContentResolver = app.contentResolver
    val resolved = items.map { entry ->
        val uri = entry.uriObj()
        if (!needsDisplayName(entry.title, uri.lastPathSegment)) return@map entry
        resolver.displayName(uri)?.let { entry.copy(title = it) } ?: entry
    }
    if (resolved != items) {
        val names = resolved.zip(items).filter { (new, old) -> new.title != old.title }
            .associate { (new, _) -> new.uri to new.title }
        withContext(Dispatchers.IO) { RecentStore(app).saveTitles(names) }
    }
    return resolved
}
