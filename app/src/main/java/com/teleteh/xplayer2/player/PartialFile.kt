package com.teleteh.xplayer2.player

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.upstream.Loader
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.mkv.MatroskaExtractor
import java.io.EOFException

/**
 * A film that is still being downloaded, or whose download was cut short.
 *
 * An mkv file says at its start where its index is, usually at the very end. In a partial file that
 * place does not exist: the reader looks for the index before the first frame, and the film does not
 * open at all. Without the index it plays up to where the file ends, only it cannot be wound.
 */
@OptIn(UnstableApi::class)
internal class PartialFile : ExtractorsFactory {

    /** The index is not to be looked for. Read when the source is prepared (loading thread). */
    @Volatile var withoutIndex = false

    override fun createExtractors(): Array<Extractor> = factory().createExtractors()

    override fun createExtractors(uri: Uri, responseHeaders: Map<String, List<String>>): Array<Extractor> =
        factory().createExtractors(uri, responseHeaders)

    private fun factory() = DefaultExtractorsFactory()
        .setMatroskaExtractorFlags(if (withoutIndex) MatroskaExtractor.FLAG_DISABLE_SEEK_FOR_CUES else 0)

    companion object {
        /**
         * Whether [error], met before the first frame, may come from a place past the end of the
         * file. The reader itself stumbles over the missing index too (Media3 1.11), and that
         * arrives as an unexpected exception of the loader.
         */
        fun mayBeCut(error: Throwable): Boolean = generateSequence(error) { it.cause }.take(MAX_CAUSES).any {
            it is EOFException || it is Loader.UnexpectedLoaderException ||
                it is HttpDataSource.InvalidResponseCodeException && it.responseCode == 416 ||
                it is DataSourceException && it.reason == PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE
        }

        private const val MAX_CAUSES = 10
    }
}
