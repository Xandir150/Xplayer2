package com.teleteh.xplayer2.player

import androidx.media3.common.PlaybackException
import com.teleteh.xplayer2.data.network.ServerUnreachableException
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackFailureTest {
    @Test fun smbIoAndLocalPermissionLossAreDistinct() {
        val io = PlaybackException.ERROR_CODE_IO_UNSPECIFIED
        assertEquals(PlaybackFailure.NETWORK, PlaybackFailure.classify(io, false, null))
        assertEquals(PlaybackFailure.FILE, PlaybackFailure.classify(io, true, null))
    }

    @Test fun anExpiredSignatureIsDifferentFromTemporaryServerDowntime() {
        val http = PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS
        for (code in listOf(401, 403, 404, 410)) {
            assertEquals(PlaybackFailure.LINK, PlaybackFailure.classify(http, false, code))
        }
        assertEquals(PlaybackFailure.NETWORK, PlaybackFailure.classify(http, false, 503))
    }

    @Test fun badContainersAndUnsupportedCodecsAreIdentifiedForBothSources() {
        for (local in listOf(true, false)) {
            for (code in listOf(
                PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
                PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
                PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
            )) assertEquals(PlaybackFailure.FORMAT, PlaybackFailure.classify(code, local, null))
        }
    }

    @Test fun aWebPageIsNotABrokenFilm() {
        val unread = PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED
        assertEquals(true, PlaybackFailure.isPage(unread, "text/html; charset=UTF-8"))
        assertEquals(true, PlaybackFailure.isPage(unread, "Application/XHTML+XML"))
        assertEquals(false, PlaybackFailure.isPage(unread, "video/x-matroska"))
        assertEquals(false, PlaybackFailure.isPage(unread, null))
        assertEquals(false, PlaybackFailure.isPage(PlaybackException.ERROR_CODE_DECODING_FAILED, "text/html"))
        assertEquals(false, PlaybackFailure.isPage(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS, "text/html"))
    }

    private fun of(
        code: Int, cause: Throwable? = null, status: Int? = null, atHome: Boolean = true, type: String? = null,
    ) = PlaybackFailure.of(code, cause, false, status, atHome, type)

    @Test fun aServerAtHomeThatDoesNotAnswerIsNamedAsSuch() {
        val io = PlaybackException.ERROR_CODE_IO_UNSPECIFIED
        val failed = PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED
        assertEquals(PlaybackFailure.SERVER, of(io, ServerUnreachableException(true, null)))
        assertEquals(PlaybackFailure.SERVER, of(io, java.io.IOException(java.net.ConnectException())))
        assertEquals(PlaybackFailure.SERVER, of(failed))
        assertEquals(PlaybackFailure.SERVER, of(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT))
        // A film that was cut short, a missing file on a network drive that is there, and a site in the internet.
        assertEquals(PlaybackFailure.NETWORK, of(io, java.io.IOException("no such file")))
        assertEquals(PlaybackFailure.NETWORK, of(io, java.io.EOFException()))
        assertEquals(PlaybackFailure.NETWORK, of(failed, atHome = false))
        assertEquals(PlaybackFailure.NETWORK, of(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS, status = 503))
    }

    @Test fun anotherServerAtTheSameAddressDoesNotHaveTheFilm() {
        val status = PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS
        val unread = PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED
        assertEquals(PlaybackFailure.NOT_ON_SERVER, of(status, status = 404))
        assertEquals(PlaybackFailure.NOT_ON_SERVER, of(unread, type = "text/html"))
        assertEquals(PlaybackFailure.LINK, of(status, status = 403))
        assertEquals(PlaybackFailure.LINK, of(status, status = 404, atHome = false))
        assertEquals(PlaybackFailure.PAGE, of(unread, type = "text/html", atHome = false))
        assertEquals(PlaybackFailure.FORMAT, of(unread, type = "video/x-matroska"))
    }
}
