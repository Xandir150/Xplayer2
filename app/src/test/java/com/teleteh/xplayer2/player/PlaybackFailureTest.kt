package com.teleteh.xplayer2.player

import androidx.media3.common.PlaybackException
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
}
