package it.mediapp.android

import java.io.EOFException
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.time.Instant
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

    @Test fun retriesDnsFailuresWithinTheExistingBudget() {
        val failure = IOException(UnknownHostException())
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

    @Test fun honorsShortRetryAfterWithoutShorteningBackoff() {
        assertEquals(4_000L, httpDelay(429, "4"))
        assertEquals(3_000L, httpDelay(503, "Wed, 21 Oct 2015 07:28:03 GMT"))
        assertEquals(1_000L, httpDelay(503, "0"))
        assertEquals(1_000L, httpDelay(503))
    }

    @Test fun respectsRetryAfterOnOtherTransientResponses() {
        for (status in listOf(408, 500, 502, 504)) {
            assertEquals(4_000L, httpDelay(status, "4"))
            assertEquals(1_000L, httpDelay(status))
            assertNull(httpDelay(status, "6"))
        }
    }

    @Test fun refusesUnusableRetryAfterAndTerminalStatuses() {
        assertNull(httpDelay(429))
        assertNull(httpDelay(429, "6"))
        assertNull(httpDelay(503, "Wed, 21 Oct 2015 07:28:06 GMT"))
        assertNull(httpDelay(503, "18446744073709551616"))
        assertNull(httpDelay(503, "-1"))
        assertNull(httpDelay(503, "1", "2"))
        assertNull(httpDelay(403, "2"))
        assertNull(httpDelay(404, "2"))
    }

    @Test fun roundsFractionalRetryAfterUpToTheNextMillisecond() {
        assertEquals(
            3_000L,
            httpPlaybackRetryDelayMs(
                503,
                mapOf("Retry-After" to listOf("Wed, 21 Oct 2015 07:28:03 GMT")),
                1_000L,
                Instant.parse("2015-10-21T07:28:00.000500Z"),
            ),
        )
    }

    private fun httpDelay(status: Int, vararg values: String): Long? =
        httpPlaybackRetryDelayMs(
            status,
            if (values.isEmpty()) emptyMap() else mapOf("retry-after" to values.toList()),
            1_000L,
            Instant.parse("2015-10-21T07:28:00Z"),
        )
}
