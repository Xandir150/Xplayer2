package com.teleteh.xplayer2.player

import androidx.media3.common.PlaybackException
import com.teleteh.xplayer2.R

/** User-facing causes only. Do not display exception text, signed URLs or server responses. */
internal enum class PlaybackFailure(val message: Int) {
    FILE(R.string.file_unavailable),
    INCOMPLETE(R.string.playback_incomplete_file),
    NETWORK(R.string.playback_network_failure),
    LINK(R.string.playback_link_failure),
    FORMAT(R.string.playback_format_failure),
    PAGE(R.string.playback_page_failure),
    EXTRACTION(R.string.stream_extraction_failed),
    OTHER(R.string.playback_generic_failure);

    companion object {
        /**
         * [contentType] is what the server called the answer that could not be read. Only an answer
         * that is no film at all makes it a page: some servers call real films text/html.
         */
        fun isPage(errorCode: Int, contentType: String?): Boolean {
            val type = contentType?.substringBefore(';')?.trim()?.lowercase(java.util.Locale.ROOT)
            return (type == "text/html" || type == "application/xhtml+xml") &&
                errorCode in PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED..
                PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED
        }

        fun classify(errorCode: Int, local: Boolean, httpStatus: Int?): PlaybackFailure = when {
            httpStatus == 401 || httpStatus == 403 || httpStatus == 404 || httpStatus == 410 -> LINK
            errorCode in PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED..
                PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED ||
                errorCode in PlaybackException.ERROR_CODE_DECODER_INIT_FAILED..
                PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED -> FORMAT
            local -> FILE
            httpStatus != null || errorCode == PlaybackException.ERROR_CODE_TIMEOUT ||
                errorCode in PlaybackException.ERROR_CODE_IO_UNSPECIFIED..
                PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE -> NETWORK
            else -> OTHER
        }
    }
}
