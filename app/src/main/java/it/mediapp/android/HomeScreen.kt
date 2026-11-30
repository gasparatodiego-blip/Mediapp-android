package it.mediapp.android

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

private enum class HomeTab(val label: Int) {
    Start(R.string.home_tab_start),
    Library(R.string.home_tab_library),
    Favorites(R.string.home_tab_favorites),
    History(R.string.home_tab_history),
    Sources(R.string.home_tab_sources),
}

@Composable
internal fun HomeScreen(
    library: List<LibraryEntry>,
    sources: List<SavedSource>,
    onOpenLink: (String) -> Unit,
    onToggleFavorite: (String) -> Unit,
    onAddSource: (String) -> Boolean,
    onRemoveSource: (String) -> Unit,
    scanResults: List<SourceScanResult>,
    scanning: Boolean,
    onScan: () -> Unit,
    onOpenScanResult: (SourceScanResult) -> Unit,
) {
    var tab by rememberSaveable { mutableStateOf(HomeTab.Start) }
    var linkInput by remember { mutableStateOf("") }
    var search by remember { mutableStateOf("") }
    var sourceInput by remember { mutableStateOf("") }
    var sourceError by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val resultsByUrl = remember(scanResults) { scanResults.associateBy { it.source.url } }
    val visibleEntries = remember(library, tab, search) {
        val selection = when (tab) {
            HomeTab.Start -> library.take(3)
            HomeTab.Favorites -> library.filter(LibraryEntry::favorite)
            HomeTab.Library -> library.sortedBy { it.title.orEmpty().ifBlank { displayHost(it.url) }.lowercase() }
            HomeTab.History -> library
            HomeTab.Sources -> emptyList()
        }
        if (tab == HomeTab.Start || search.isBlank()) selection else {
            val query = search.trim()
            selection.filter {
                it.title.orEmpty().contains(query, ignoreCase = true) ||
                    it.url.substringBefore('?').contains(query, ignoreCase = true)
            }
        }
    }
    val openInput = {
        focus.clearFocus()
        onOpenLink(linkInput.trim())
    }
    val addSource = {
        if (onAddSource(sourceInput.trim())) {
            sourceInput = ""
            sourceError = false
            focus.clearFocus()
        } else {
            sourceError = true
        }
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        Column(Modifier.safeDrawingPadding().imePadding()) {
            Text(
                text = stringResource(R.string.app_name),
                modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 20.dp, bottom = 8.dp),
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            ScrollableTabRow(
                selectedTabIndex = tab.ordinal,
                edgePadding = 12.dp,
                containerColor = MaterialTheme.colorScheme.background,
            ) {
                HomeTab.entries.forEach { page ->
                    Tab(
                        selected = tab == page,
                        onClick = {
                            focus.clearFocus()
                            tab = page
                        },
                        text = { Text(stringResource(page.label)) },
                    )
                }
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 24.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                when (tab) {
                    HomeTab.Start -> {
                        item {
                            LinkEntryCard(linkInput, { linkInput = it }, openInput)
                        }
                        if (visibleEntries.isNotEmpty()) {
                            item { Text(stringResource(R.string.home_recent), style = MaterialTheme.typography.titleLarge) }
                        }
                    }
                    HomeTab.Sources -> {
                        item {
                            OutlinedTextField(
                                value = sourceInput,
                                onValueChange = {
                                    sourceInput = it
                                    sourceError = false
                                },
                                label = { Text(stringResource(R.string.home_source_url)) },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true,
                                isError = sourceError,
                                supportingText = if (sourceError) {
                                    { Text(stringResource(R.string.home_source_invalid)) }
                                } else {
                                    null
                                },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                                keyboardActions = KeyboardActions(onDone = { addSource() }),
                            )
                        }
                        item {
                            Button(onClick = addSource) { Text(stringResource(R.string.home_add_source)) }
                        }
                        item {
                            OutlinedButton(
                                onClick = {
                                    focus.clearFocus()
                                    onScan()
                                },
                                enabled = sources.isNotEmpty() && !scanning,
                            ) {
                                Text(stringResource(R.string.home_scan_sources))
                            }
                        }
                        if (scanning) {
                            item {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(stringResource(R.string.home_scan_running))
                                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                }
                            }
                        }
                    }
                    else -> item {
                        OutlinedTextField(
                            value = search,
                            onValueChange = { search = it },
                            label = { Text(stringResource(R.string.home_search)) },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                        )
                    }
                }

                if (tab == HomeTab.Sources) {
                    if (sources.isEmpty()) item { HomeEmpty(R.string.home_no_sources) }
                    items(sources) { source ->
                        val result = resultsByUrl[source.url]
                        val resolution = result?.resolution
                        val resultAction = when (resolution) {
                            is MediaResolution.Video -> R.string.home_scan_play
                            is MediaResolution.Candidates -> R.string.home_scan_candidates
                            is MediaResolution.Page -> R.string.home_scan_page
                            else -> null
                        }
                        SavedLinkCard(
                            title = displayHost(source.url),
                            host = source.url.removePrefix("https://"),
                            status = resolution?.let { scanStatus(it) },
                            openLabel = resultAction ?: R.string.home_open_saved,
                            onOpen = {
                                if (result != null && resultAction != null) {
                                    onOpenScanResult(result)
                                } else {
                                    onOpenLink(source.url)
                                }
                            },
                            action = R.string.home_remove_source,
                            onAction = { onRemoveSource(source.url) },
                        )
                    }
                } else {
                    if (tab != HomeTab.Start && visibleEntries.isEmpty()) {
                        val message = if (search.isNotBlank()) R.string.home_no_results else when (tab) {
                            HomeTab.Favorites -> R.string.home_no_favorites
                            HomeTab.History -> R.string.home_no_history
                            else -> R.string.home_no_library
                        }
                        item { HomeEmpty(message) }
                    }
                    items(visibleEntries) { entry ->
                        val host = displayHost(entry.url)
                        val title = entry.title.orEmpty().ifBlank { host }
                        SavedLinkCard(
                            title = title,
                            host = if (title == host) entry.url.removePrefix("https://") else host,
                            onOpen = { onOpenLink(entry.url) },
                            action = if (entry.favorite) R.string.home_unfavorite else R.string.home_favorite,
                            onAction = { onToggleFavorite(entry.url) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LinkEntryCard(input: String, onInputChange: (String) -> Unit, onOpen: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.home_link_prompt), style = MaterialTheme.typography.titleLarge)
            OutlinedTextField(
                value = input,
                onValueChange = onInputChange,
                label = { Text(stringResource(R.string.video_url)) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { onOpen() }),
            )
            Button(onClick = onOpen) { Text(stringResource(R.string.analyze)) }
        }
    }
}

@Composable
private fun SavedLinkCard(
    title: String,
    host: String?,
    onOpen: () -> Unit,
    action: Int,
    onAction: () -> Unit,
    status: String? = null,
    openLabel: Int = R.string.home_open_saved,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
            if (host != null) {
                Text(host, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (status != null) {
                Text(status, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onOpen) { Text(stringResource(openLabel)) }
                TextButton(onClick = onAction) { Text(stringResource(action)) }
            }
        }
    }
}

@Composable
private fun scanStatus(resolution: MediaResolution): String = when (resolution) {
    is MediaResolution.Video -> stringResource(R.string.home_scan_video_found, resolution.format.name)
    is MediaResolution.Candidates -> pluralStringResource(
        R.plurals.home_scan_candidates_found, resolution.urls.size, resolution.urls.size,
    )
    is MediaResolution.Page -> stringResource(
        if (resolution.hasEmbeddedContent) R.string.home_scan_embedded_found else R.string.home_scan_page_found,
    )
    MediaResolution.AccessDenied -> stringResource(R.string.home_scan_access_denied)
    MediaResolution.Unsupported -> stringResource(R.string.home_scan_unsupported)
    MediaResolution.NetworkError -> stringResource(R.string.home_scan_network_error)
    MediaResolution.Blocked -> stringResource(R.string.home_scan_blocked)
}

@Composable
private fun HomeEmpty(message: Int) {
    Text(stringResource(message), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

private fun displayHost(url: String): String = url.toHttpUrlOrNull()?.host.orEmpty()
