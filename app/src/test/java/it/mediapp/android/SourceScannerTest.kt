package it.mediapp.android

import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SourceScannerTest {
    @Test fun reportsResultsInConfiguredOrderAndSkipsBlockedUrls() = runTest {
        val sources = listOf(
            source(0),
            SavedSource("https://127.0.0.1/private"),
            source(1),
            SavedSource("https://example.com/private?token=secret"),
            source(2),
            source(3),
        )
        val seen = mutableListOf<String>()
        var inFlight = 0
        var peak = 0
        val scanner = scanner { url ->
            val path = url.encodedPath
            seen.add(path)
            inFlight++
            peak = maxOf(peak, inFlight)
            try {
                delay(if (path == "/0") 1_000 else 10)
                when (path) {
                    "/0" -> MediaResolution.Video(url, MediaFormat.HLS)
                    "/1" -> throw IOException()
                    "/2" -> MediaResolution.AccessDenied
                    else -> MediaResolution.Unsupported
                }
            } finally {
                inFlight--
            }
        }

        val results = scanner.scan(sources)

        assertEquals(sources, results.map(SourceScanResult::source))
        assertEquals(setOf("/0", "/1", "/2", "/3"), seen.toSet())
        assertEquals(4, seen.size)
        assertEquals(3, peak)
        assertEquals(MediaFormat.HLS, (results[0].resolution as MediaResolution.Video).format)
        assertEquals(MediaResolution.Blocked, results[1].resolution)
        assertEquals(MediaResolution.NetworkError, results[2].resolution)
        assertEquals(MediaResolution.Blocked, results[3].resolution)
        assertEquals(MediaResolution.AccessDenied, results[4].resolution)
        assertEquals(MediaResolution.Unsupported, results[5].resolution)
    }

    @Test fun scanIsBoundedByTheSavedSourceLimit() = runTest {
        val seen = mutableListOf<String>()
        val scanner = scanner { url ->
            seen.add(url.toString())
            MediaResolution.Unsupported
        }
        val sources = (0..MAX_SAVED_SOURCES).map(::source)
        val expected = sources.take(MAX_SAVED_SOURCES)

        assertEquals(expected, scanner.scan(sources).map(SourceScanResult::source))
        assertEquals(expected.map(SavedSource::url), seen)
    }

    @Test fun cancellingScanCancelsRunningRequestsAndDoesNotStartQueuedOnes() = runTest {
        var started = 0
        var cancelled = 0
        val scanner = scanner {
            started++
            try {
                awaitCancellation()
            } finally {
                cancelled++
            }
        }
        val job = launch { scanner.scan((0..5).map(::source)) }

        runCurrent()
        assertEquals(3, started)
        job.cancelAndJoin()
        assertEquals(3, started)
        assertEquals(3, cancelled)
    }

    private fun source(index: Int) = SavedSource("https://example.com/$index")

    private fun scanner(resolve: suspend (HttpUrl) -> MediaResolution) = SourceScanner(object : MediaResolver {
        override suspend fun resolve(url: HttpUrl): MediaResolution = resolve.invoke(url)
    })
}
