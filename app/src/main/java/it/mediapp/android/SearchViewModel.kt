package it.mediapp.android

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal data class SearchScreenState(
    val query: String = "",
    val running: Boolean = false,
    val report: SearchReport? = null,
    val catalog: SavedSource? = null,
)

internal data class HomeCatalogState(
    val activeSources: List<SavedSource> = emptyList(),
    val loading: Boolean = false,
    val results: List<SearchResult> = emptyList(),
    val sourceReports: List<SearchSourceReport> = emptyList(),
    val titlesBySource: Map<SavedSource, List<SearchResult>> = emptyMap(),
)

internal class SearchViewModel(private val coordinator: SearchCoordinator) : ViewModel() {
    private val mutableState = MutableStateFlow(SearchScreenState())
    val state = mutableState.asStateFlow()
    private var request: Job? = null
    private val mutableHomeCatalog = MutableStateFlow(HomeCatalogState())
    val homeCatalog = mutableHomeCatalog.asStateFlow()
    private var homeRequest: Job? = null

    fun loadHomeCatalog(sources: List<SavedSource>, refresh: Boolean = false) {
        val active = sources.filter(SavedSource::enabled)
        if (!refresh && active == mutableHomeCatalog.value.activeSources) return
        homeRequest?.cancel()
        mutableHomeCatalog.value = HomeCatalogState(activeSources = active, loading = active.isNotEmpty())
        if (active.isEmpty()) return
        homeRequest = viewModelScope.launch {
            val reports = arrayOfNulls<SearchReport>(active.size)
            active.asReversed().forEachIndexed { index, source ->
                launch {
                    reports[index] = coordinator.browse(source)
                    val ready = reports.filterNotNull()
                    val titlesBySource = ready.mapNotNull { report ->
                        report.sources.singleOrNull()?.source?.let { it to report.results }
                    }.toMap()
                    mutableHomeCatalog.value = HomeCatalogState(
                        activeSources = active,
                        loading = ready.size < active.size,
                        results = ready.flatMap(SearchReport::results).distinctBy(SearchResult::pageUrl),
                        sourceReports = ready.flatMap(SearchReport::sources),
                        titlesBySource = titlesBySource,
                    )
                }
            }
        }
    }

    fun canBrowse(source: SavedSource): Boolean = source.enabled && (
        coordinator.canBrowse(source) ||
            homeCatalog.value.sourceReports.any {
                it.source == source && it.status in setOf(SearchSourceStatus.Found, SearchSourceStatus.Empty)
            }
        )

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
