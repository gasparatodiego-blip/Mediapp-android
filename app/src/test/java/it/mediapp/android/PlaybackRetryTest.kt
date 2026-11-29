package it.mediapp.android

import java.io.EOFException
import java.io.IOException
import java.net.SocketTimeoutException
import javax.net.ssl.SSLException
import androidx.media3.common.ParserException
import androidx.media3.common.util.UnstableApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

@androidx.annotation.OptIn(UnstableApi::class)
class PlaybackRetryTest {
    @Test fun retriesTransientFailuresTwice() {
        val failure = IOException(SocketTimeoutException())
        assertEquals(1_000L, playbackRetryDelayMs(failure, 1))
        assertEquals(2_000L, playbackRetryDelayMs(failure, 2))
        assertNull(playbackRetryDelayMs(failure, 3))
    }

    @Test fun treatsPolicyTlsAndParserFailuresAsTerminal() {
        assertNull(playbackRetryDelayMs(IOException(BlockedMediaRequest()), 1))
        assertNull(playbackRetryDelayMs(SSLException("Certificate rejected"), 1))
        assertNull(playbackRetryDelayMs(ParserException.createForMalformedManifest(null, EOFException()), 1))
        assertNull(playbackRetryDelayMs(IOException(), 1))
    }
}
