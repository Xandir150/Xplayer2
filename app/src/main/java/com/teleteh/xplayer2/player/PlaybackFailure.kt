package com.teleteh.xplayer2.player

import androidx.media3.common.PlaybackException
import com.teleteh.xplayer2.R
import com.teleteh.xplayer2.data.mediaserver.MediaServerException
import com.teleteh.xplayer2.data.mediaserver.SignedOutException
import com.teleteh.xplayer2.data.network.ServerUnreachableException
import com.teleteh.xplayer2.data.network.SmbFailure
import com.teleteh.xplayer2.data.network.smbFailureOf
import jcifs.util.transport.TransportException
import java.io.EOFException

/** User-facing causes only. Do not display exception text, signed URLs or server responses. */
enum class PlaybackFailure(val message: Int) {
    FILE(R.string.file_unavailable),
    INCOMPLETE(R.string.playback_incomplete_file),
    SERVER(R.string.playback_server_unavailable),
    NOT_ON_SERVER(R.string.playback_not_on_server),
    NETWORK(R.string.playback_network_failure),
    LINK(R.string.playback_link_failure),
    FORMAT(R.string.playback_format_failure),
    PAGE(R.string.playback_page_failure),
    EXTRACTION(R.string.stream_extraction_failed),
    SIGN_IN(R.string.media_server_signed_out),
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

        /**
         * [atHome] is a server in the network at home, which is there or not: its films have no
         * links that expire and no page to copy another link from. [answerType] as in [isPage].
         */
        fun of(
            errorCode: Int, cause: Throwable?, local: Boolean, httpStatus: Int?, atHome: Boolean, answerType: String?,
        ): PlaybackFailure {
            val page = !local && isPage(errorCode, answerType)
            return when {
                atHome && (page || httpStatus == 404 || httpStatus == 410) -> NOT_ON_SERVER
                page -> PAGE
                atHome && httpStatus == null && isConnection(errorCode, cause) -> SERVER
                else -> classify(errorCode, local, httpStatus)
            }
        }

        /** Why a film of a signed-in media server could not be asked for. */
        fun ofMediaServer(error: Throwable): PlaybackFailure = when {
            error is SignedOutException -> SIGN_IN
            error is MediaServerException && error.code == 404 -> NOT_ON_SERVER
            error is java.io.IOException -> SERVER
            else -> OTHER
        }

        private fun isConnection(errorCode: Int, cause: Throwable?): Boolean =
            errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
                errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ||
                generateSequence(cause) { it.cause }.take(10).any { it is ServerUnreachableException } ||
                // The SMB client has no error codes of its own for the player.
                errorCode == PlaybackException.ERROR_CODE_IO_UNSPECIFIED &&
                cause != null && smbFailureOf(cause) == SmbFailure.CONNECTION &&
                // A film that ends too early is no lost connection, unless the client says so.
                generateSequence(cause) { it.cause }.take(10).toList().let { chain ->
                    chain.none { it is EOFException } || chain.any { it is TransportException }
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
