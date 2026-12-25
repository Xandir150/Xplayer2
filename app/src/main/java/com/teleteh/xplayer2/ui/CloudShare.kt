package com.teleteh.xplayer2.ui

import androidx.annotation.StringRes
import com.teleteh.xplayer2.R
import com.teleteh.xplayer2.data.network.WebSourceType
import com.teleteh.xplayer2.util.MailCloudApi
import com.teleteh.xplayer2.util.YaDiskApi
import com.teleteh.xplayer2.util.YaDiskLink

/**
 * The shared folders of the cloud services: what [CloudFolderActivity] shows and plays. Everything
 * in which the services differ is in this file.
 */
internal enum class CloudService(
    /** Under which kind a folder of this service is saved. */
    val source: WebSourceType,
    @StringRes val title: Int,
    @StringRes val empty: Int,
    @StringRes val error: Int,
) {
    YANDEX_DISK(WebSourceType.YADISK_FOLDER, R.string.yadisk_title, R.string.folder_empty, R.string.yadisk_error),
    MAIL_RU(WebSourceType.MAILRU_FOLDER, R.string.mailru_title, R.string.folder_empty, R.string.mailru_error),
}

/**
 * Where in a share a screen is. [link] is the share URL of Yandex Disk, with [path] for a folder
 * inside it. For Mail.ru it is the "weblink" (the part after `/public/`), which every folder has of
 * its own, or the whole share URL.
 */
internal data class CloudPlace(val service: CloudService, val link: String, val path: String? = null) {
    /** Null if the service did not answer. */
    suspend fun read(): CloudContent? = when (service) {
        CloudService.YANDEX_DISK -> readYandexDisk(link, path)
        CloudService.MAIL_RU -> readMailRu(MailCloudApi.weblinkFromUrl(link) ?: link)
    }
}

/** What is at a place. */
internal sealed interface CloudContent {
    /** The shared link is one file, not a folder. */
    class SharedVideo(val video: CloudVideo) : CloudContent

    /** [truncated]: the service did not give the whole list. */
    class Folder(val name: String?, val items: List<CloudItem>, val truncated: Boolean) : CloudContent
}

/** A line of a shared folder. */
internal sealed class CloudItem(val name: String) {
    class Folder(name: String, val place: CloudPlace) : CloudItem(name)

    /** [size] is in bytes, 0 if not known. */
    class Video(name: String, val size: Long, val picture: String?, val video: CloudVideo) : CloudItem(name)
}

/**
 * A video and what the player is told about it. [recentUri] is what the history keeps: the address
 * that plays expires, so [address] asks for a fresh one each time (null if there is none).
 */
internal class CloudVideo(
    val title: String?,
    val recentUri: String?,
    val poster: String? = null,
    val address: suspend () -> CloudAddress?,
)

/** [streams] are the qualities to choose from, the one at [url] first; empty if the service gives none. */
internal class CloudAddress(val url: String, val streams: List<YaDiskApi.VideoQuality> = emptyList())

// ----- Yandex Disk -----

private suspend fun readYandexDisk(publicKey: String, path: String?): CloudContent? {
    val listing = YaDiskApi.browse(publicKey, path) ?: return null
    if (listing.isFile) {
        // The opened link is itself the durable history key.
        return CloudContent.SharedVideo(
            yandexVideo(
                publicKey, listing.fileName, recentUri = YaDiskLink.lasting(publicKey), downloadPath = null,
                direct = listing.fileDirectUrl, streamKey = listing.filePublicKey,
                streamPath = listing.filePath, preview = listing.filePreview,
            )
        )
    }
    val items = listing.entries.map { e ->
        if (e.isDir) {
            CloudItem.Folder(e.name, CloudPlace(CloudService.YANDEX_DISK, publicKey, e.path))
        } else {
            // The history has the file's own public link (yadi.sk/i/…), not the address that expires.
            // Not every file has one: then its address in the folder.
            val video = yandexVideo(
                publicKey, e.name, recentUri = e.publicUrl ?: YaDiskLink.toFile(publicKey, e.path), downloadPath = e.path,
                direct = e.directUrl, streamKey = e.itemPublicKey, streamPath = e.path, preview = e.preview,
            )
            CloudItem.Video(e.name, e.sizeBytes, e.preview, video)
        }
    }
    return CloudContent.Folder(listing.folderName, items, listing.truncated)
}

private fun yandexVideo(
    publicKey: String, title: String?, recentUri: String?, downloadPath: String?, direct: String?,
    streamKey: String?, streamPath: String?, preview: String?,
) = CloudVideo(title, recentUri, preview?.let(YaDiskApi::largePreview)) {
    // Prefer Yandex's per-quality HLS renditions (a quality menu like VK/OK); fall back to the
    // single original-file address when the internal streams API is unavailable.
    val streams = if (streamKey != null && !streamPath.isNullOrEmpty()) {
        YaDiskApi.getVideoStreams(publicKey, streamKey, streamPath)
    } else {
        emptyList()
    }
    if (streams.isNotEmpty()) {
        CloudAddress(streams[0].url, streams)
    } else {
        // A fresh signed address is preferred over the possibly stale `file` field.
        (YaDiskApi.resolveHref(publicKey, downloadPath) ?: direct)
            ?.takeIf { it.isNotBlank() }?.let { CloudAddress(it) }
    }
}

// ----- Mail.ru Cloud -----

private suspend fun readMailRu(weblink: String): CloudContent? {
    val listing = MailCloudApi.browse(weblink) ?: return null
    if (listing.isFile) {
        return CloudContent.SharedVideo(mailRuVideo(listing.fileWeblink ?: weblink, listing.fileName))
    }
    val items = listing.entries.map { e ->
        if (e.isDir) {
            CloudItem.Folder(e.name, CloudPlace(CloudService.MAIL_RU, e.weblink))
        } else {
            CloudItem.Video(e.name, e.sizeBytes, picture = null, mailRuVideo(e.weblink, e.name))
        }
    }
    return CloudContent.Folder(listing.folderName, items, listing.truncated)
}

/** The public file is served as it was uploaded: no qualities and no picture. */
private fun mailRuVideo(weblink: String, title: String?) =
    CloudVideo(title, recentUri = MailCloudApi.publicUrl(weblink)) {
        MailCloudApi.resolveHref(weblink)?.takeIf { it.isNotBlank() }?.let { CloudAddress(it) }
    }
