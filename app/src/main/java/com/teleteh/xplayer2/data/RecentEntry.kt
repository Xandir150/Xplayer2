package com.teleteh.xplayer2.data

import android.net.Uri
import com.teleteh.xplayer2.data.mediaserver.MediaLink
import com.teleteh.xplayer2.util.DropboxLink
import com.teleteh.xplayer2.util.NextcloudLink
import com.teleteh.xplayer2.util.PCloudLink
import com.teleteh.xplayer2.util.PeerTubeLink
import com.teleteh.xplayer2.util.YouTubeLink

/**
 * Source type for displaying appropriate icon in history
 */
enum class SourceType {
    LOCAL,      // Local file
    NETWORK,    // SMB, HTTP stream, DLNA
    VK,         // vk.com, vkvideo.ru
    OK,         // ok.ru
    YANDEX,     // Yandex Disk public links (disk.yandex.* / yadi.sk)
    MAILRU,     // Mail.ru Cloud public links (cloud.mail.ru)
    YOUTUBE,    // A film's page on YouTube
    DROPBOX,    // A shared file of Dropbox
    PCLOUD,     // A shared file of pCloud
    PEERTUBE,   // A video of a PeerTube server
    NEXTCLOUD,  // A shared file of a Nextcloud or ownCloud server
    MEDIA_SERVER, // A film on a signed-in Jellyfin, Emby or Plex server
    UNKNOWN
}

data class RecentEntry(
    val uri: String,
    val title: String,
    val lastPositionMs: Long,
    val durationMs: Long,
    val lastPlayedAt: Long,
    val framePacking: Int? = null,
    val sbsShiftEnabled: Boolean? = null,
    val sourceType: SourceType? = null,
    // 0=Auto, 1=16:9, 2=4:3, 3=21:9, 4=32:9, 5=1:1, 6=2.39:1
    val resizeMode: Int = 0,
    // Last effective mode for the history badge: -1 = unknown, 0 = 2D, 1 = OU→SBS, 2 = SBS.
    val stereoMode: Int = -1,
    // Per-clip audio gain boost in millibels (0 = off, max 2400 = +24 dB). Per-clip because a
    // gain that rescues a quiet upload clips/distorts a normally-mastered one.
    val volumeBoostMb: Int = 0,
    // Older entries did not record provenance. Preserve their saved overrides on reopen.
    val stereoAuto: Boolean = false,
    val completed: Boolean = false,
    // The tracks picked by hand; null leaves the sound to the languages and the subtitles off.
    val audioTrack: TrackChoice? = null,
    val textTrack: TrackChoice? = null,
) {
    fun uriObj(): Uri = Uri.parse(uri)

    /** Where the film is from. Entries from before [SourceType.YOUTUBE] have it as a network film. */
    val source: SourceType
        get() = sourceType?.takeIf { it != SourceType.NETWORK || !YouTubeLink.isYouTube(uri) }
            ?: detectSourceType(uriObj())
    
    companion object {
        /**
         * Determine source type from URI
         */
        fun detectSourceType(uri: Uri): SourceType {
            val scheme = uri.scheme?.lowercase() ?: ""
            val host = uri.host?.lowercase() ?: ""
            // Not every address with the name in it: "book.ru" is not ok.ru.
            fun isAt(domain: String) = host == domain || host.endsWith(".$domain")
            
            return when {
                scheme == MediaLink.SCHEME -> SourceType.MEDIA_SERVER
                // VK video
                isAt("vk.com") || isAt("vk.ru") || isAt("vkvideo.ru") -> SourceType.VK
                // OK.ru
                isAt("ok.ru") -> SourceType.OK
                // Yandex Disk public links (the durable yadi.sk/i/… we store for recents)
                host == "yadi.sk" || host.endsWith("disk.yandex.ru") || host.endsWith("disk.yandex.com") ||
                    host.endsWith("disk.yandex.kz") || host.endsWith("disk.yandex.by") ||
                    host.endsWith("disk.360.yandex.ru") || host.endsWith("disk.360.yandex.com") -> SourceType.YANDEX
                // Mail.ru Cloud public links (the durable cloud.mail.ru/public/… we store for recents)
                host == "cloud.mail.ru" -> SourceType.MAILRU
                YouTubeLink.isYouTube(uri.toString()) -> SourceType.YOUTUBE
                DropboxLink.matches(uri.toString()) -> SourceType.DROPBOX
                PCloudLink.matches(uri.toString()) -> SourceType.PCLOUD
                PeerTubeLink.matches(uri.toString()) -> SourceType.PEERTUBE
                NextcloudLink.matches(uri.toString()) -> SourceType.NEXTCLOUD
                // Local files
                scheme == "content" || scheme == "file" -> SourceType.LOCAL
                // Network sources
                scheme in setOf("smb", "ftp", "http", "https") -> SourceType.NETWORK
                else -> SourceType.UNKNOWN
            }
        }
    }
}
