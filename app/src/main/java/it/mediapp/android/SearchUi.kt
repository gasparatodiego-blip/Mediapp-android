package it.mediapp.android

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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
import okhttp3.OkHttpClient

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
    artworkClient: OkHttpClient? = null,
    onReloadCatalog: (SavedSource) -> Unit = {},
    onPlayCatalogItem: (String) -> Unit = onOpen,
    onPlayDeclaredVideo: (SearchResult) -> Unit = { onOpen(it.pageUrl.toString()) },
    onPlayEpisodes: (List<CatalogEpisode>) -> Unit = {},
    onOpenWebPage: (String) -> Unit = onOpen,
    metadata: CatalogMetadataSession? = null,
) {
    item(key = "remote-search-input") {
        RemoteSearchInput(input, onInputChange, state, hasSources, onSubmit)
    }
    state.catalog?.let { source ->
        item(key = "catalog-reload") {
            OutlinedButton(onClick = { onReloadCatalog(source) }, enabled = !state.running) {
                Text(stringResource(R.string.search_catalog_refresh))
            }
        }
    }
    if (state.running) {
        item(key = "remote-search-progress") {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    if (state.catalog != null) stringResource(R.string.search_catalog_loading)
                    else stringResource(R.string.search_running, state.query),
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
                when {
                    state.catalog != null && count == 0 -> stringResource(R.string.search_catalog_empty)
                    state.catalog != null -> pluralStringResource(R.plurals.search_catalog_results, count, count)
                    count == 0 -> stringResource(R.string.search_no_results, state.query)
                    else -> pluralStringResource(R.plurals.search_results, count, count, state.query)
                },
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.semantics {
                    heading()
                    liveRegion = LiveRegionMode.Polite
                },
            )
        }
        items(report.results, key = { "remote-search-result:${it.pageUrl}" }) { result ->
            val url = result.pageUrl.toString()
            val playFromCatalog = state.catalog != null || result.catalogPlayback
            val showDetails = playFromCatalog || result.directVideo || result.webPage || result.episodes.isNotEmpty()
            SearchResultCard(
                result, {
                    when {
                        result.directVideo -> onPlayDeclaredVideo(result)
                        result.webPage -> onOpenWebPage(url)
                        playFromCatalog -> onPlayCatalogItem(url)
                        else -> onOpen(url)
                    }
                },
                library.firstOrNull { it.url == url },
                onToggleSaved, onToggleFavorite, showCatalogDetails = showDetails,
                artworkClient = artworkClient,
                onPlayEpisodes = onPlayEpisodes,
                metadata = metadata,
                onOpenWebPage = onOpenWebPage,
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
    onOpen: () -> Unit,
    entry: LibraryEntry?,
    onToggleSaved: (String, String?) -> Unit,
    onToggleFavorite: (String, String?) -> Unit,
    showCatalogDetails: Boolean,
    artworkClient: OkHttpClient?,
    onPlayEpisodes: (List<CatalogEpisode>) -> Unit,
    metadata: CatalogMetadataSession?,
    onOpenWebPage: (String) -> Unit,
) {
    val url = result.pageUrl.toString()
    var detailsOpen by rememberSaveable { mutableStateOf(false) }
    Card(modifier = Modifier.fillMaxWidth().testTag("remote-search-result:$url")) {
        Column(
            modifier = Modifier.fillMaxWidth()
                .clickable(role = Role.Button, onClick = {
                    if (showCatalogDetails) detailsOpen = true else onOpen()
                })
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            val poster = result.posterUrl
            if (showCatalogDetails && poster != null && artworkClient != null) {
                CatalogPoster(artworkClient, poster)
            }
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
        if (result.episodes.isEmpty() && MediappLibrary.storableUrl(url) != null) {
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
    if (showCatalogDetails && detailsOpen) {
        CatalogDetailsDialog(
            result = result,
            onDismiss = { detailsOpen = false },
            onOpen = onOpen,
            onPlayEpisodes = onPlayEpisodes,
            onOpenWebPage = onOpenWebPage,
            metadata = metadata,
        )
    }
}

@Composable
internal fun CatalogSourceChooser(
    choices: List<CatalogSourceChoice>,
    onDismiss: () -> Unit,
    onSelect: (SearchResult) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.platform_choose_source)) },
        text = {
            Column(
                Modifier.heightIn(max = 408.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                choices.forEach { choice ->
                    val title = choice.title
                    TextButton(onClick = { onSelect(title) }, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(choice.source?.let { displayHost(it.url) } ?: title.pageUrl.host)
                            Text(
                                listOfNotNull(title.title, title.year?.toString(),
                                    stringResource(title.catalogActionLabel())).joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.search_catalog_close)) }
        },
    )
}

@Composable
internal fun CatalogDetailsDialog(
    result: SearchResult,
    onDismiss: () -> Unit,
    onOpen: () -> Unit,
    onPlayEpisodes: (List<CatalogEpisode>) -> Unit,
    onOpenWebPage: (String) -> Unit,
    metadata: CatalogMetadataSession? = null,
    openLabel: Int? = null,
) {
    val openReference: (String) -> Unit = { url ->
        onDismiss()
        onOpenWebPage(url)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(result.title) },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 408.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                result.year?.let { Text(stringResource(R.string.search_catalog_year, it)) }
                if (result.description != null || !result.catalogPlayback) {
                    Text(
                        result.description ?: stringResource(R.string.search_catalog_no_description),
                        maxLines = 12,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (result.catalogPlayback) {
                    TextButton(onClick = { openReference(result.pageUrl.toString()) }) {
                        Text(stringResource(R.string.search_catalog_original_source))
                    }
                }
                result.episodes.forEachIndexed { index, episode ->
                    if (index == 0 || result.episodes[index - 1].season != episode.season) {
                        Text(
                            stringResource(R.string.search_catalog_season, episode.season),
                            style = MaterialTheme.typography.titleSmall,
                        )
                    }
                    TextButton(onClick = {
                        onDismiss()
                        onPlayEpisodes(result.episodes.drop(index))
                    }) {
                        Text(stringResource(R.string.search_catalog_episode, episode.number, episode.title))
                    }
                }
                metadata?.let {
                    PinnedPlatformChoices(result, it)
                    TmdbDetailsPanel(result, it, openReference)
                    PersonalReviewPanel(result, it)
                }
            }
        },
        confirmButton = {
            if (result.episodes.isEmpty()) {
                Button(onClick = {
                    onDismiss()
                    onOpen()
                }) { Text(stringResource(openLabel ?: result.catalogActionLabel())) }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.search_catalog_close))
            }
        },
    )
}

@Composable
internal fun SearchSourceStatusRow(report: SearchSourceReport, catalog: Boolean = false) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            report.source.url.removePrefix("https://").removeSuffix("/"),
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            searchSourceMessage(report, catalog),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
internal fun searchSourceMessage(report: SearchSourceReport, catalog: Boolean): String =
    when (report.status) {
        SearchSourceStatus.Found -> pluralStringResource(R.plurals.search_source_found, report.count, report.count)
        SearchSourceStatus.Empty -> stringResource(if (catalog) R.string.home_catalog_source_empty else R.string.search_source_empty)
        SearchSourceStatus.Unsupported -> stringResource(if (catalog) R.string.home_catalog_source_unsupported else R.string.search_source_unsupported)
        SearchSourceStatus.Invalid -> stringResource(R.string.search_source_invalid)
        SearchSourceStatus.Timeout -> stringResource(R.string.search_source_timeout)
        SearchSourceStatus.NetworkError -> stringResource(R.string.search_source_network_error)
        SearchSourceStatus.Incompatible -> stringResource(R.string.search_source_incompatible)
        SearchSourceStatus.AccessDenied -> stringResource(R.string.home_source_access_denied)
        SearchSourceStatus.ExternalFeed -> stringResource(
            R.string.home_catalog_external_feed, report.externalFeed?.host.orEmpty(),
        )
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

internal fun SearchResult.catalogActionLabel(): Int =
    if (webPage) R.string.web_session_watch_in_app else R.string.search_catalog_play
