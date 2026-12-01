package it.mediapp.android

import java.io.IOException
import java.net.SocketTimeoutException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SearchCoordinatorTest {
    @Test fun queriesSavedSourcesAndDeduplicatesByPageUrl() = runTest {
        val storage = mutableMapOf<String, String>()
        fun library() = MediappLibrary(storage::get) { key, value -> storage[key] = value }
        library().apply {
            addSource("https://first.example/")
            addSource("https://second.example/")
        }
        val calls = mutableListOf<Pair<String, String>>()
        val shared = SearchResult("Video originale", "https://first.example/watch/video".toHttpUrl())
        val coordinator = SearchCoordinator(listOf(
            provider("first.example") { source, query ->
                calls += source.host to query
                delay(500)
                listOf(shared)
            },
            provider("second.example") { source, query ->
                calls += source.host to query
                listOf(shared, SearchResult("Altro video", "https://second.example/video".toHttpUrl()))
            },
        ))

        val report = coordinator.search("  video  ", library().sources.value)

        assertEquals(listOf("first.example" to "video", "second.example" to "video"), calls)
        assertEquals(listOf("Video originale", "Altro video"), report.results.map(SearchResult::title))
        assertEquals(listOf(1, 2), report.sources.map(SearchSourceReport::count))
    }

    @Test fun aTimeoutDoesNotDiscardOtherSources() = runTest {
        val coordinator = SearchCoordinator(listOf(provider(null) { source, _ ->
            if (source.host == "slow.example") delay(60_000)
            listOf(SearchResult("Video", source))
        }))

        val report = coordinator.search("video", listOf(source("slow"), source("fast")))

        assertEquals(listOf(SearchSourceStatus.Timeout, SearchSourceStatus.Found), report.sources.map { it.status })
        assertEquals(listOf("fast.example"), report.results.map { it.pageUrl.host })
    }

    @Test fun publishesTheFastCatalogBeforeTheFirstSourceTimesOut() = runTest {
        val snapshots = mutableListOf<SearchReport>()
        val coordinator = SearchCoordinator(listOf(provider(null) { source, _ ->
            if (source.host == "slow.example") delay(60_000)
            listOf(SearchResult("Video", source))
        }))
        coordinator.search("video", listOf(source("slow"), source("fast")), snapshots::add)
        assertEquals(listOf("fast.example"), snapshots.first().results.map { it.pageUrl.host })
        assertEquals(listOf(SearchSourceStatus.Found), snapshots.first().sources.map { it.status })
        assertEquals(listOf(SearchSourceStatus.Timeout, SearchSourceStatus.Found),
            snapshots.last().sources.map { it.status })
    }

    @Test fun providerLocalCancellationDoesNotLeaveOtherCatalogsWaiting() = runTest {
        val coordinator = SearchCoordinator(listOf(provider(null) { source, _ ->
            if (source.host == "cancelled.example") throw CancellationException("Provider stopped")
            listOf(SearchResult("Video", source))
        }))
        val report = coordinator.search("video", listOf(source("cancelled"), source("fast")))
        assertEquals(listOf(SearchSourceStatus.NetworkError, SearchSourceStatus.Found),
            report.sources.map { it.status })
        assertEquals(listOf("fast.example"), report.results.map { it.pageUrl.host })
    }

    @Test fun cancellingSearchKeepsCompletedResultsAndCancelsUnfinishedCatalogs() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        try {
            var cancelled = false
            val model = SearchViewModel(SearchCoordinator(listOf(provider(null) { source, _ ->
                if (source.host == "slow.example") {
                    try {
                        awaitCancellation()
                    } finally {
                        cancelled = true
                    }
                }
                listOf(SearchResult("Video", source))
            })))

            model.search("video", listOf(source("slow"), source("fast")))
            runCurrent()
            assertEquals(true, model.state.value.running)
            model.cancelSearch()
            runCurrent()
            assertEquals(true, cancelled)
            assertEquals(false, model.state.value.running)
            assertEquals(listOf("fast.example"), model.state.value.report?.results?.map { it.pageUrl.host })
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test fun distinguishesEmptyInvalidUnsupportedNetworkAndIncompatibleSources() = runTest {
        val providers = listOf(
            provider("empty.example") { _, _ -> emptyList() },
            provider("offline.example") { _, _ -> throw IOException() },
            provider("slow.example") { _, _ -> throw SocketTimeoutException() },
            provider("changed.example") { _, _ -> throw SearchIncompatibleException() },
            provider("unsafe.example") { _, _ ->
                listOf(SearchResult("Privato", "https://127.0.0.1/video".toHttpUrl()))
            },
        )
        val report = SearchCoordinator(providers).search(
            "video",
            listOf(source("empty"), SavedSource("http://broken.example/"), source("unknown"),
                source("offline"), source("slow"), source("changed"), source("unsafe")),
        )

        assertEquals(
            listOf(SearchSourceStatus.Empty, SearchSourceStatus.Invalid, SearchSourceStatus.Unsupported,
                SearchSourceStatus.NetworkError, SearchSourceStatus.Timeout, SearchSourceStatus.Incompatible,
                SearchSourceStatus.Empty),
            report.sources.map { it.status },
        )
        assertEquals(emptyList<SearchResult>(), report.results)
    }

    @Test fun coalescesSourcesSharingAnEndpointAndBoundsConcurrency() = runTest {
        val scope = "https://same.example/".toHttpUrl()
        val called = mutableListOf<HttpUrl>()
        var concurrent = 0
        var peak = 0
        val provider = object : SearchProvider {
            override fun supports(source: HttpUrl) = true
            override fun searchScope(source: HttpUrl) = if (source.host == scope.host) scope else source
            override suspend fun search(source: HttpUrl, query: String): List<SearchResult> {
                called += source
                concurrent++
                peak = maxOf(peak, concurrent)
                delay(500)
                concurrent--
                return listOf(SearchResult("Video", source))
            }
        }
        val sources = listOf(SavedSource("https://same.example/one"), SavedSource("https://same.example/two")) +
            (1..5).map { source("site-$it") }

        val report = SearchCoordinator(listOf(provider)).search("video", sources)

        assertEquals(3, peak)
        assertEquals(1, called.count { it == scope })
        assertEquals(6, report.results.size)
        assertEquals(sources, report.sources.map { it.source })
    }

    @Test fun openingAResultRunsTheResolverWithoutAssumingThatItPlays() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        try {
            val resultUrl = "https://example.com/watch/title".toHttpUrl()
            val searched = SearchCoordinator(listOf(provider(null) { _, _ ->
                listOf(SearchResult("Video", resultUrl))
            })).search("video", listOf(source("example")))
            val resolved = mutableListOf<HttpUrl>()
            val model = LinkViewModel(object : MediaResolver {
                override suspend fun resolve(url: HttpUrl): MediaResolution {
                    resolved += url
                    return MediaResolution.Page("Video", hasEmbeddedContent = false)
                }
            })

            model.openLink(searched.results.single().pageUrl.toString())

            assertEquals(listOf(resultUrl), resolved)
            assertEquals(LinkError.Unsupported, model.state.value.error)
            assertNull(model.state.value.video)
        } finally {
            Dispatchers.resetMain()
        }
    }

    private fun source(name: String) = SavedSource("https://$name.example/")

    private fun provider(host: String?, answer: suspend (HttpUrl, String) -> List<SearchResult>) =
        object : SearchProvider {
            override fun supports(source: HttpUrl) = host == null || source.host == host
            override suspend fun search(source: HttpUrl, query: String) = answer(source, query)
        }
}
