package it.mediapp.android

import java.io.IOException
import java.net.SocketTimeoutException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl

internal const val MAX_SEARCH_QUERY_LENGTH = 120
internal const val MAX_RESULTS_PER_SEARCH_SOURCE = 12
internal const val CATALOG_REQUEST_TIMEOUT_MILLIS = 12_000L
internal const val MAX_EPISODE_ALTERNATIVES = 9

internal interface SearchProvider {
    fun supports(source: HttpUrl): Boolean
    fun searchScope(source: HttpUrl): HttpUrl = source
    suspend fun search(source: HttpUrl, query: String): List<SearchResult>
}

internal interface CatalogProvider : SearchProvider {
    fun supportsCatalog(source: HttpUrl): Boolean
    suspend fun browse(source: HttpUrl): List<SearchResult>
}

internal data class SearchResult(
    val title: String,
    val pageUrl: HttpUrl,
    val description: String? = null,
    val year: Int? = null,
    val posterUrl: HttpUrl? = null,
    val directVideo: Boolean = false,
    val episodes: List<CatalogEpisode> = emptyList(),
    val catalogPlayback: Boolean = false,
    val webPage: Boolean = false,
)

internal data class CatalogEpisode(
    val season: Int,
    val number: Int,
    val title: String,
    val videoUrl: HttpUrl,
    val alternatives: List<HttpUrl> = emptyList(),
)

internal enum class SearchSourceStatus {
    Found, Empty, Unsupported, Invalid, Timeout, NetworkError, Incompatible, ExternalFeed,
}

internal data class SearchSourceReport(
    val source: SavedSource,
    val status: SearchSourceStatus,
    val count: Int = 0,
    val externalFeed: HttpUrl? = null,
)

internal data class SearchReport(
    val results: List<SearchResult>,
    val sources: List<SearchSourceReport>,
)

internal class SearchIncompatibleException(val accessDenied: Boolean = false) : IOException()
internal class SearchUnsupportedException : IOException()
internal class ExternalCatalogFeedException(val url: HttpUrl) : IOException()

internal class SearchCoordinator(private val providers: List<SearchProvider>) {
    private val permits = Semaphore(3)

    fun canBrowse(source: SavedSource): Boolean =
        source.enabled && catalogProvider(source, discover = false) != null

    suspend fun browse(source: SavedSource): SearchReport {
        val (provider, url) = catalogProvider(source)
            ?: return SearchReport(emptyList(), listOf(SearchSourceReport(source, SearchSourceStatus.Unsupported)))
        if (!source.enabled) {
            return SearchReport(emptyList(), listOf(SearchSourceReport(source, SearchSourceStatus.Unsupported)))
        }
        val answer = permits.withPermit { queryProvider { provider.browse(url) } }
        return SearchReport(answer.results, listOf(answer.reportFor(source)))
    }

    private fun catalogProvider(source: SavedSource, discover: Boolean = true): Pair<CatalogProvider, HttpUrl>? {
        val url = MediappLibrary.storableUrl(source.url)?.let(MediaUrlPolicy::parse) ?: return null
        val direct = providers.filterIsInstance<CatalogProvider>().firstOrNull {
            it !is RssCatalogProvider && it.supportsCatalog(url)
        }
        if (direct != null) return direct to url
        if (providers.any { it !is RssCatalogProvider && it.supports(url) }) return null
        val catalog = providers.filterIsInstance<RssCatalogProvider>().firstOrNull {
            discover || it.supportsCatalog(url)
        }
        return catalog?.let { it to url }
    }

    suspend fun search(
        query: String,
        sources: List<SavedSource>,
        onProgress: (SearchReport) -> Unit = {},
    ): SearchReport = coroutineScope {
        val text = query.trim().take(MAX_SEARCH_QUERY_LENGTH)
        if (text.isEmpty()) return@coroutineScope SearchReport(emptyList(), emptyList())

        val requests = mutableMapOf<Pair<SearchProvider, HttpUrl>, Deferred<SourceAnswer>>()
        val pending = sources.take(MAX_SAVED_SOURCES).map { source ->
            val url = MediappLibrary.storableUrl(source.url)?.let(MediaUrlPolicy::parse)
            val provider = url?.let { candidate ->
                providers.firstOrNull { it.supports(candidate) }
                    ?: providers.filterIsInstance<RssCatalogProvider>().firstOrNull()
            }
            val answer = when {
                url == null -> CompletableDeferred(SourceAnswer(SearchSourceStatus.Invalid))
                provider == null -> CompletableDeferred(SourceAnswer(SearchSourceStatus.Unsupported))
                else -> {
                    val scope = provider.searchScope(url)
                    requests.getOrPut(provider to scope) {
                        async { permits.withPermit { queryProvider { provider.search(scope, text) } } }
                    }
                }
            }
            source to answer
        }

        val completed = Channel<Pair<Int, SourceAnswer>>(pending.size)
        pending.forEachIndexed { index, (_, request) ->
            launch { completed.send(index to request.awaitAnswer()) }
        }
        val answers = arrayOfNulls<SourceAnswer>(pending.size)
        var report = SearchReport(emptyList(), emptyList())
        repeat(pending.size) {
            val (index, answer) = completed.receive()
            answers[index] = answer
            val results = linkedMapOf<HttpUrl, SearchResult>()
            val reports = pending.mapIndexedNotNull { sourceIndex, (source, _) ->
                val available = answers[sourceIndex] ?: return@mapIndexedNotNull null
                available.results.forEach { results.putIfAbsent(it.pageUrl, it) }
                available.reportFor(source)
            }
            report = SearchReport(results.values.toList(), reports)
            ensureActive()
            onProgress(report)
        }
        report
    }

    private suspend fun Deferred<SourceAnswer>.awaitAnswer(): SourceAnswer = try {
        await()
    } catch (_: CancellationException) {
        currentCoroutineContext().ensureActive()
        SourceAnswer(SearchSourceStatus.NetworkError)
    }

    private suspend fun queryProvider(fetch: suspend () -> List<SearchResult>): SourceAnswer =
        try {
            withTimeoutOrNull(CATALOG_REQUEST_TIMEOUT_MILLIS) {
                val results = fetch().asSequence()
                    .filter { MediaUrlPolicy.allows(it.pageUrl) }
                    .mapNotNull { result ->
                        sanitizeWebPageTitle(result.title)?.let { result.copy(title = it) }
                    }
                    .distinctBy(SearchResult::pageUrl)
                    .take(MAX_RESULTS_PER_SEARCH_SOURCE)
                    .toList()
                SourceAnswer(
                    if (results.isEmpty()) SearchSourceStatus.Empty else SearchSourceStatus.Found,
                    results,
                )
            } ?: SourceAnswer(SearchSourceStatus.Timeout)
        } catch (_: SearchUnsupportedException) {
            SourceAnswer(SearchSourceStatus.Unsupported)
        } catch (error: ExternalCatalogFeedException) {
            SourceAnswer(SearchSourceStatus.ExternalFeed, externalFeed = error.url)
        } catch (_: SearchIncompatibleException) {
            SourceAnswer(SearchSourceStatus.Incompatible)
        } catch (_: BlockedMediaRequest) {
            SourceAnswer(SearchSourceStatus.Incompatible)
        } catch (_: SocketTimeoutException) {
            SourceAnswer(SearchSourceStatus.Timeout)
        } catch (_: IOException) {
            SourceAnswer(SearchSourceStatus.NetworkError)
        }

    private data class SourceAnswer(
        val status: SearchSourceStatus,
        val results: List<SearchResult> = emptyList(),
        val externalFeed: HttpUrl? = null,
    ) {
        fun reportFor(source: SavedSource) = SearchSourceReport(source, status, results.size, externalFeed)
    }
}
