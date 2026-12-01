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

internal class SearchViewModel(private val coordinator: SearchCoordinator) : ViewModel() {
    private val mutableState = MutableStateFlow(SearchScreenState())
    val state = mutableState.asStateFlow()
    private var request: Job? = null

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
