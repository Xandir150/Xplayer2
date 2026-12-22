package com.teleteh.xplayer2.player

import androidx.media3.common.PlaybackException
import androidx.media3.datasource.DataSourceException
import androidx.media3.exoplayer.upstream.Loader
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.EOFException
import java.io.IOException

class PartialFileTest {
    @Test
    fun `what a missing end of the file looks like`() {
        assertTrue(PartialFile.mayBeCut(IOException(Loader.UnexpectedLoaderException(NullPointerException()))))
        assertTrue(PartialFile.mayBeCut(RuntimeException(EOFException())))
        assertTrue(PartialFile.mayBeCut(DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)))
    }

    @Test
    fun `no network is something else`() {
        assertFalse(PartialFile.mayBeCut(IOException("timeout")))
        assertFalse(PartialFile.mayBeCut(DataSourceException(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED)))
    }
}
