package com.teleteh.xplayer2.player

import android.net.Uri
import com.teleteh.xplayer2.util.MailCloudApi
import com.teleteh.xplayer2.util.VideoStreamExtractor
import com.teleteh.xplayer2.util.WebSourceClassifier
import com.teleteh.xplayer2.util.YaDiskApi

/** Re-resolve a durable share link. Never replay the expired variants supplied in the intent. */
internal suspend fun resolvePlaybackLink(
    uri: Uri,
    youtubeEnabled: Boolean,
    preferVariants: Boolean,
): VideoStreamExtractor.ExtractedStream? = when (val kind = WebSourceClassifier.classify(uri.toString())) {
    is WebSourceClassifier.Kind.MailCloud -> MailCloudApi.resolveHref(kind.weblink)
        ?.let { VideoStreamExtractor.ExtractedStream(it) }
    is WebSourceClassifier.Kind.YaDisk -> {
        val file = if (preferVariants) YaDiskApi.browse(kind.publicKey, null) else null
        val key = file?.filePublicKey
        val path = file?.filePath
        val variants = if (key != null && path != null) {
            YaDiskApi.getVideoStreams(kind.publicKey, key, path).map {
                VideoStreamExtractor.StreamVariant(it.label, it.url)
            }
        } else emptyList()
        val url = variants.firstOrNull()?.url ?: YaDiskApi.resolveHref(kind.publicKey, null)
            ?: file?.fileDirectUrl
        url?.let { VideoStreamExtractor.ExtractedStream(it, variants = variants) }
    }
    else -> VideoStreamExtractor.extract(uri, youtubeEnabled)
}
