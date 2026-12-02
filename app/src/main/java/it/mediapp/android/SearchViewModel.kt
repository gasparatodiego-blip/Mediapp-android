package it.mediapp.android

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal data class SearchScreenState(
    val query: String = "",
    val running: Boolean = false,
    val report: SearchReport? = null,
    val catalog: SavedSource? = null,
)

private const val HOME_CATALOG_LIMIT = 3
internal val homeArchiveSource = SavedSource("https://archive.org/details/prelinger")

internal data class HomeCatalogState(
    val loading: Boolean = true,
    val results: List<SearchResult> = emptyList(),
    val publicArchive: Boolean = false,
)

internal class SearchViewModel(private val coordinator: SearchCoordinator) : ViewModel() {
    private val mutableState = MutableStateFlow(SearchScreenState())
    val state = mutableState.asStateFlow()
    private var request: Job? = null
    private val mutableHomeCatalog = MutableStateFlow(HomeCatalogState())
    val homeCatalog = mutableHomeCatalog.asStateFlow()
    private var homeRequest: Job? = null
    private var homeSources: List<SavedSource>? = null
    private var offerPublicArchive = false

    fun loadHomeCatalog(sources: List<SavedSource>, refresh: Boolean = false) {
        val supported = sources.asReversed().filter(coordinator::canBrowse).take(HOME_CATALOG_LIMIT)
        val offerArchive = supported.none { it.url == homeArchiveSource.url || it.url == "https://archive.org/" } &&
            sources.none { !it.enabled && (it.url == homeArchiveSource.url || it.url == "https://archive.org/") }
        if (!refresh && supported == homeSources && offerArchive == offerPublicArchive) return
        homeSources = supported
        offerPublicArchive = offerArchive
        homeRequest?.cancel()
        mutableHomeCatalog.value = HomeCatalogState()
        homeRequest = viewModelScope.launch {
            val titles = coroutineScope {
                supported.map { source -> async { coordinator.browse(source).results } }.awaitAll()
            }.flatten().distinctBy(SearchResult::pageUrl)
            val useArchive = titles.isEmpty() && offerArchive
            val results = if (useArchive) coordinator.browse(homeArchiveSource).results else titles
            mutableHomeCatalog.value = HomeCatalogState(loading = false, results = results, publicArchive = useArchive)
        }
    }

    fun canBrowse(source: SavedSource) = coordinator.canBrowse(source)

    fun browseCatalog(source: SavedSource) {
        request?.cancel()
        val loading = SearchScreenState(query = mutableState.value.query, running = true, catalog = source)
        mutableState.value = loading
        request = viewModelScope.launch {
            mutableState.value = loading.copy(running = false, report = coordinator.browse(source))
        }
    }

    fun search(query: String, sources: List<SavedSource>) {
        val text = query.trim().take(MAX_SEARCH_QUERY_LENGTH)
        if (text.isEmpty() || sources.isEmpty()) return
        request?.cancel()
        mutableState.value = SearchScreenState(query = text, running = true)
        request = viewModelScope.launch {
            val report = coordinator.search(text, sources) { partial ->
                mutableState.value = SearchScreenState(query = text, running = true, report = partial)
            }
            mutableState.value = SearchScreenState(query = text, report = report)
        }
    }

    fun cancelSearch() {
        request?.cancel()
        val state = mutableState.value
        mutableState.value = state.copy(running = false, report = state.report?.takeIf { it.results.isNotEmpty() })
    }

    fun resetResults() {
        request?.cancel()
        mutableState.value = SearchScreenState(query = mutableState.value.query)
    }
}
