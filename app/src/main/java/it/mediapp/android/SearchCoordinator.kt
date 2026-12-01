package it.mediapp.android

import java.io.IOException
import java.net.SocketTimeoutException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl

internal const val MAX_SEARCH_QUERY_LENGTH = 120
internal const val MAX_RESULTS_PER_SEARCH_SOURCE = 12

internal interface SearchProvider {
    fun supports(source: HttpUrl): Boolean
    fun searchScope(source: HttpUrl): HttpUrl = source
    suspend fun search(source: HttpUrl, query: String): List<SearchResult>
}

internal data class SearchResult(val title: String, val pageUrl: HttpUrl)

internal enum class SearchSourceStatus {
    Found, Empty, Unsupported, Invalid, Timeout, NetworkError, Incompatible,
}

internal data class SearchSourceReport(
    val source: SavedSource,
    val status: SearchSourceStatus,
    val count: Int = 0,
)

internal data class SearchReport(
    val results: List<SearchResult>,
    val sources: List<SearchSourceReport>,
)

internal class SearchIncompatibleException : IOException()

internal class SearchCoordinator(private val providers: List<SearchProvider>) {
    private val permits = Semaphore(3)

    suspend fun search(query: String, sources: List<SavedSource>): SearchReport = coroutineScope {
        val text = query.trim().take(MAX_SEARCH_QUERY_LENGTH)
        if (text.isEmpty()) return@coroutineScope SearchReport(emptyList(), emptyList())

        val requests = mutableMapOf<Pair<SearchProvider, HttpUrl>, Deferred<SourceAnswer>>()
        val pending = sources.take(MAX_SAVED_SOURCES).map { source ->
            val url = MediappLibrary.storableUrl(source.url)?.let(MediaUrlPolicy::parse)
            val provider = url?.let { candidate -> providers.firstOrNull { it.supports(candidate) } }
            val answer = when {
                url == null -> CompletableDeferred(SourceAnswer(SearchSourceStatus.Invalid))
                provider == null -> CompletableDeferred(SourceAnswer(SearchSourceStatus.Unsupported))
                else -> {
                    val scope = provider.searchScope(url)
                    requests.getOrPut(provider to scope) {
                        async { permits.withPermit { queryProvider(provider, scope, text) } }
                    }
                }
            }
            source to answer
        }

        val results = linkedMapOf<HttpUrl, SearchResult>()
        val reports = pending.map { (source, request) ->
            val answer = request.await()
            answer.results.forEach { results.putIfAbsent(it.pageUrl, it) }
            SearchSourceReport(source, answer.status, answer.results.size)
        }
        SearchReport(results.values.toList(), reports)
    }

    private suspend fun queryProvider(provider: SearchProvider, scope: HttpUrl, text: String): SourceAnswer =
        try {
            withTimeoutOrNull(12_000) {
                val results = provider.search(scope, text).asSequence()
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
    )
}
