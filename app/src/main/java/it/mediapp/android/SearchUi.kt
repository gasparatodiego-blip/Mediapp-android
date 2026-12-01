package it.mediapp.android

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

internal fun LazyListScope.remoteSearchItems(
    input: String,
    onInputChange: (String) -> Unit,
    state: SearchScreenState,
    hasSources: Boolean,
    onSubmit: () -> Unit,
    onOpen: (String) -> Unit,
    library: List<LibraryEntry>,
    onToggleSaved: (String, String?) -> Unit,
    onToggleFavorite: (String, String?) -> Unit,
    onCancelSearch: () -> Unit,
) {
    item(key = "remote-search-input") {
        RemoteSearchInput(input, onInputChange, state, hasSources, onSubmit)
    }
    if (state.running) {
        item(key = "remote-search-progress") {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    stringResource(R.string.search_running, state.query),
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                TextButton(onClick = onCancelSearch) { Text(stringResource(R.string.search_cancel)) }
            }
        }
    }
    state.report?.let { report ->
        if (!state.running || report.results.isNotEmpty()) item(key = "remote-search-summary") {
            val count = report.results.size
            Text(
                if (count == 0) stringResource(R.string.search_no_results, state.query)
                else pluralStringResource(R.plurals.search_results, count, count, state.query),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.semantics {
                    heading()
                    liveRegion = LiveRegionMode.Polite
                },
            )
        }
        items(report.results, key = { "remote-search-result:${it.pageUrl}" }) { result ->
            val url = result.pageUrl.toString()
            SearchResultCard(
                result, onOpen, library.firstOrNull { it.url == url },
                onToggleSaved, onToggleFavorite,
            )
        }
        if (report.sources.isNotEmpty()) {
            item(key = "remote-search-source-heading") {
                Text(
                    stringResource(R.string.search_source_status),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.semantics { heading() },
                )
            }
            items(report.sources, key = { "remote-search-source:${it.source.url}" }) { source ->
                SearchSourceStatusRow(source)
            }
        }
    }
}

@Composable
private fun RemoteSearchInput(
    input: String,
    onInputChange: (String) -> Unit,
    state: SearchScreenState,
    hasSources: Boolean,
    onSubmit: () -> Unit,
) {
    val query = input.trim()
    val tooLong = query.length > MAX_SEARCH_QUERY_LENGTH
    val enabled = query.isNotEmpty() && hasSources && !tooLong && (!state.running || query != state.query)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        OutlinedTextField(
            value = input,
            onValueChange = onInputChange,
            label = { Text(stringResource(R.string.search_query)) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            isError = tooLong,
            supportingText = when {
                tooLong -> { { Text(stringResource(R.string.search_query_too_long, MAX_SEARCH_QUERY_LENGTH)) } }
                !hasSources -> { { Text(stringResource(R.string.search_requires_source)) } }
                else -> null
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { if (enabled) onSubmit() }),
        )
        Button(onClick = onSubmit, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.search_submit))
        }
    }
}

@Composable
private fun SearchResultCard(
    result: SearchResult,
    onOpen: (String) -> Unit,
    entry: LibraryEntry?,
    onToggleSaved: (String, String?) -> Unit,
    onToggleFavorite: (String, String?) -> Unit,
) {
    val url = result.pageUrl.toString()
    Card(modifier = Modifier.fillMaxWidth().testTag("remote-search-result:$url")) {
        Column(
            modifier = Modifier.fillMaxWidth()
                .clickable(role = Role.Button, onClick = { onOpen(url) })
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                result.title,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleMedium,
            )
            val provider = when (result.pageUrl.host) {
                "commons.wikimedia.org" -> R.string.search_wikimedia_commons
                "archive.org" -> R.string.search_internet_archive
                else -> null
            }
            if (provider != null) {
                Text(stringResource(provider), color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.labelLarge)
            }
            Text(
                result.pageUrl.host,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (MediappLibrary.storableUrl(url) != null) {
            Column(modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp)) {
                TextButton(onClick = { onToggleSaved(url, result.title) }) {
                    Text(stringResource(if (entry?.saved == true) R.string.home_unsave else R.string.home_save))
                }
                TextButton(onClick = { onToggleFavorite(url, result.title) }) {
                    Text(stringResource(if (entry?.favorite == true) R.string.home_unfavorite else R.string.home_favorite))
                }
            }
        }
    }
}

@Composable
private fun SearchSourceStatusRow(report: SearchSourceReport) {
    val message = when (report.status) {
        SearchSourceStatus.Found -> pluralStringResource(R.plurals.search_source_found, report.count, report.count)
        SearchSourceStatus.Empty -> stringResource(R.string.search_source_empty)
        SearchSourceStatus.Unsupported -> stringResource(R.string.search_source_unsupported)
        SearchSourceStatus.Invalid -> stringResource(R.string.search_source_invalid)
        SearchSourceStatus.Timeout -> stringResource(R.string.search_source_timeout)
        SearchSourceStatus.NetworkError -> stringResource(R.string.search_source_network_error)
        SearchSourceStatus.Incompatible -> stringResource(R.string.search_source_incompatible)
    }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            report.source.url.removePrefix("https://").removeSuffix("/"),
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private val suggestedSearchSources = listOf(
    "https://commons.wikimedia.org/" to R.string.search_wikimedia_commons,
    "https://archive.org/" to R.string.search_internet_archive,
)

@Composable
internal fun SearchSourceSuggestions(sources: List<SavedSource>, onAdd: (String) -> Unit) {
    val missingSources = suggestedSearchSources.filter { (url, _) -> sources.none { it.url == url } }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            stringResource(R.string.search_supported_sources),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (missingSources.isNotEmpty() && sources.size >= MAX_SAVED_SOURCES) {
            Text(stringResource(R.string.search_source_list_full, MAX_SAVED_SOURCES))
        } else {
            missingSources.forEach { (url, label) ->
                OutlinedButton(onClick = { onAdd(url) }, modifier = Modifier.fillMaxWidth()) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(stringResource(R.string.search_add_provider, stringResource(label)))
                        Text(url, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}
