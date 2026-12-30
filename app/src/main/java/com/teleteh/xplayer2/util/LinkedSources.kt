package com.teleteh.xplayer2.util

/** The services whose link gives its file through a documented way, without a sign-in. */
internal object LinkedSources {
    fun matches(link: String): Boolean = DropboxLink.matches(link) || PCloudLink.matches(link) ||
        PeerTubeLink.matches(link) || NextcloudLink.matches(link)

    suspend fun resolve(link: String): VideoStreamExtractor.ExtractedStream? = when {
        DropboxLink.matches(link) -> DropboxLink.stream(link)
        PCloudLink.matches(link) -> PCloudLink.resolve(link)
        PeerTubeLink.matches(link) -> PeerTubeLink.resolve(link)
        else -> NextcloudLink.resolve(link)
    }
}
