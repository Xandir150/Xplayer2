package com.teleteh.xplayer2.ui.recent

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.teleteh.xplayer2.R
import com.teleteh.xplayer2.data.SourceType

/**
 * The picture of where a film is from, on the phone and in the glasses. [isLogo]: a service's own
 * app icon, which is shown as it is, only with round corners. The others are plain signs.
 */
internal enum class SourceIcon(@param:DrawableRes val picture: Int, @param:StringRes val label: Int, val isLogo: Boolean = false) {
    VK(R.drawable.ic_source_vk, R.string.source_vk, isLogo = true),
    OK(R.drawable.ic_source_ok, R.string.source_ok, isLogo = true),
    YANDEX(R.drawable.ic_source_yadisk, R.string.source_yadisk, isLogo = true),
    MAILRU(R.drawable.ic_source_mailru, R.string.source_mailru, isLogo = true),
    YOUTUBE(R.drawable.ic_source_youtube, R.string.source_youtube),
    NETWORK(R.drawable.ic_source_network, R.string.tab_network),
    MEDIA_SERVER(R.drawable.ic_media_server_24, R.string.network_media_server),
    LOCAL(R.drawable.ic_source_local, R.string.tab_files),
    UNKNOWN(R.drawable.ic_source_unknown, R.string.source_type);

    companion object {
        fun of(source: SourceType): SourceIcon = when (source) {
            SourceType.VK -> VK
            SourceType.OK -> OK
            SourceType.YANDEX -> YANDEX
            SourceType.MAILRU -> MAILRU
            SourceType.YOUTUBE -> YOUTUBE
            SourceType.NETWORK, SourceType.DROPBOX, SourceType.PCLOUD, SourceType.PEERTUBE,
            SourceType.NEXTCLOUD -> NETWORK
            SourceType.MEDIA_SERVER -> MEDIA_SERVER
            SourceType.LOCAL -> LOCAL
            SourceType.UNKNOWN -> UNKNOWN
        }

        fun isLogo(@DrawableRes picture: Int): Boolean = entries.any { it.isLogo && it.picture == picture }
    }
}
