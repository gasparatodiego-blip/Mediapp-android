package it.mediapp.android

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

private enum class HomeTab(val label: Int, val icon: Int) {
    Start(R.string.home_tab_start, R.drawable.nav_start),
    Library(R.string.home_tab_library, R.drawable.nav_library),
    Favorites(R.string.home_tab_favorites, R.drawable.nav_favorites),
    History(R.string.home_tab_history, R.drawable.nav_history),
    Sources(R.string.home_tab_sources, R.drawable.nav_sources),
}

@Composable
internal fun HomeScreen(
    library: List<LibraryEntry>,
    sources: List<SavedSource>,
    onOpenLink: (String) -> Unit,
    onToggleFavorite: (String, String?) -> Unit,
    onAddSource: (String) -> Boolean,
    onRemoveSource: (String) -> Unit,
    scanResults: List<SourceScanResult>,
    scanning: Boolean,
    onScan: () -> Unit,
    onOpenScanResult: (SourceScanResult) -> Unit,
    searchState: SearchScreenState,
    onSearch: (String) -> Unit,
    onToggleSaved: (String, String?) -> Unit,
    onCancelSearch: () -> Unit = {},
) {
    var tab by rememberSaveable { mutableStateOf(HomeTab.Start) }
    var linkInput by remember { mutableStateOf("") }
    var search by remember { mutableStateOf("") }
    var remoteQuery by rememberSaveable { mutableStateOf(searchState.query) }
    var sourceInput by remember { mutableStateOf("") }
    var sourceError by remember { mutableStateOf(false) }
    var sourceAdded by remember { mutableStateOf(false) }
    val listState = rememberSaveable(tab, saver = LazyListState.Saver) { LazyListState() }
    val focus = LocalFocusManager.current
    val changeTab: (HomeTab) -> Unit = {
        focus.clearFocus()
        tab = it
    }
    BackHandler(enabled = tab != HomeTab.Start) { changeTab(HomeTab.Start) }
    val resultsByUrl = remember(scanResults) { scanResults.associateBy { it.source.url } }
    val savedEntries = remember(library) { library.filter(LibraryEntry::saved) }
    val resumeEntries = remember(library) { library.filter { it.positionMs > 0 } }
    val visibleEntries = remember(library, savedEntries, tab, search) {
        val selection = when (tab) {
            HomeTab.Start -> library.take(3)
            HomeTab.Favorites -> library.filter(LibraryEntry::favorite)
            HomeTab.Library -> savedEntries.sortedBy { it.title.orEmpty().ifBlank { displayHost(it.url) }.lowercase() }
            HomeTab.History -> library.filter(LibraryEntry::watched)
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
    val submitSearch = {
        focus.clearFocus()
        onSearch(remoteQuery.trim())
    }
    val addSource = {
        sourceAdded = onAddSource(sourceInput.trim())
        if (sourceAdded) {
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
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth().testTag("mediapp_screen_content"),
                contentPadding = PaddingValues(horizontal = 24.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                if (tab != HomeTab.Start) {
                    item {
                        Text(
                            stringResource(if (tab == HomeTab.Sources) R.string.home_sources_title else tab.label),
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
                when (tab) {
                    HomeTab.Start -> {
                        item { LinkEntryCard(linkInput, { linkInput = it }, openInput) }
                        remoteSearchItems(
                            remoteQuery, { remoteQuery = it }, searchState, sources.isNotEmpty(),
                            submitSearch, onOpenLink, library, onToggleSaved, onToggleFavorite, onCancelSearch,
                        )
                        item {
                            OutlinedButton(
                                onClick = { changeTab(HomeTab.Sources) },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(14.dp),
                            ) { Text(stringResource(R.string.home_sources_title)) }
                        }
                        item {
                            HomeShelf(R.string.home_continue, R.string.home_no_resume, resumeEntries.take(3),
                                { changeTab(HomeTab.History) }, onOpenLink, onToggleFavorite, onToggleSaved)
                        }
                        item {
                            HomeShelf(R.string.home_your_library, R.string.home_no_library, savedEntries.take(3),
                                { changeTab(HomeTab.Library) }, onOpenLink, onToggleFavorite, onToggleSaved)
                        }
                        item {
                            HomeShelf(R.string.home_tab_favorites, R.string.home_no_favorites,
                                library.filter(LibraryEntry::favorite).take(3),
                                { changeTab(HomeTab.Favorites) }, onOpenLink, onToggleFavorite, onToggleSaved)
                        }
                    }
                    HomeTab.Sources -> {
                        item {
                            OutlinedTextField(
                                value = sourceInput,
                                onValueChange = {
                                    sourceInput = it
                                    sourceError = false
                                    sourceAdded = false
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
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Button(
                                    onClick = {
                                        focus.clearFocus()
                                        onOpenLink(sourceInput.trim())
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                    enabled = sourceInput.isNotBlank(),
                                ) { Text(stringResource(R.string.analyze)) }
                                OutlinedButton(onClick = addSource, modifier = Modifier.fillMaxWidth()) {
                                    Text(stringResource(R.string.home_add_source))
                                }
                                if (sourceAdded) {
                                    Text(stringResource(R.string.home_source_added), color = MaterialTheme.colorScheme.primary)
                                }
                            }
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
                        remoteSearchItems(
                            remoteQuery, { remoteQuery = it }, searchState, sources.isNotEmpty(),
                            submitSearch, onOpenLink, library, onToggleSaved, onToggleFavorite, onCancelSearch,
                        )
                        item {
                            SearchSourceSuggestions(sources) { url ->
                                focus.clearFocus()
                                onAddSource(url)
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
                    items(sources, key = SavedSource::url) { source ->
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
                } else if (tab != HomeTab.Start) {
                    if (visibleEntries.isEmpty()) {
                        val message = if (search.isNotBlank()) R.string.home_no_results else when (tab) {
                            HomeTab.Favorites -> R.string.home_no_favorites
                            HomeTab.History -> R.string.home_no_history
                            else -> R.string.home_no_library
                        }
                        item { HomeEmpty(message) }
                    }
                    items(visibleEntries, key = LibraryEntry::url) { entry ->
                        LibraryCard(entry, onOpenLink, onToggleFavorite, onToggleSaved)
                    }
                }
            }
            NavigationBar(
                modifier = Modifier.testTag("mediapp_bottom_navigation"),
                containerColor = MaterialTheme.colorScheme.surface,
            ) {
                HomeTab.entries.forEach { page ->
                    NavigationBarItem(
                        selected = tab == page,
                        onClick = { changeTab(page) },
                        icon = { Icon(painterResource(page.icon), contentDescription = null) },
                        label = {
                            Text(stringResource(page.label), fontSize = 10.sp, maxLines = 1,
                                overflow = TextOverflow.Ellipsis)
                        },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            selectedTextColor = MaterialTheme.colorScheme.primary,
                            indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                        ),
                    )
                }
            }
        }
    }
}

@Composable
private fun LinkEntryCard(input: String, onInputChange: (String) -> Unit, onOpen: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp))
            .background(Brush.linearGradient(listOf(Color(0xFF3C2466), Color(0xFF211633))))
            .padding(22.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(painterResource(R.drawable.nav_start), contentDescription = null,
            tint = MaterialTheme.colorScheme.primary)
        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.displaySmall,
            fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
        Text(stringResource(R.string.home_link_prompt), style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface)
        OutlinedTextField(
            value = input,
            onValueChange = onInputChange,
            label = { Text(stringResource(R.string.video_url)) },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { onOpen() }),
        )
        Button(onClick = onOpen, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
            Text(stringResource(R.string.analyze))
        }
    }
}

@Composable
private fun HomeShelf(
    title: Int,
    emptyMessage: Int,
    entries: List<LibraryEntry>,
    onBrowse: () -> Unit,
    onOpen: (String) -> Unit,
    onFavorite: (String, String?) -> Unit,
    onToggleSaved: (String, String?) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(title), style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            TextButton(onClick = onBrowse) { Text(stringResource(R.string.home_see_all)) }
        }
        if (entries.isEmpty()) {
            HomeEmpty(emptyMessage)
        } else {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(entries, key = LibraryEntry::url) { entry ->
                    Box(Modifier.width(250.dp)) { LibraryCard(entry, onOpen, onFavorite, onToggleSaved) }
                }
            }
        }
    }
}

@Composable
private fun LibraryCard(
    entry: LibraryEntry,
    onOpen: (String) -> Unit,
    onFavorite: (String, String?) -> Unit,
    onToggleSaved: (String, String?) -> Unit,
) {
    val host = displayHost(entry.url)
    val title = entry.title.orEmpty().ifBlank { host }
    val positionSeconds = entry.positionMs / 1_000
    SavedLinkCard(
        title = title,
        host = if (title == host) entry.url.removePrefix("https://") else host,
        onOpen = { onOpen(entry.url) },
        action = if (entry.favorite) R.string.home_unfavorite else R.string.home_favorite,
        onAction = { onFavorite(entry.url, entry.title) },
        openLabel = if (entry.positionMs > 0) R.string.home_resume else R.string.home_open_saved,
        status = if (entry.positionMs > 0) {
            stringResource(R.string.home_resume_position, positionSeconds / 60, positionSeconds % 60)
        } else null,
        extraAction = {
            TextButton(onClick = { onToggleSaved(entry.url, entry.title) }) {
                Text(stringResource(if (entry.saved) R.string.home_unsave else R.string.home_save))
            }
        },
    )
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
    extraAction: @Composable () -> Unit = {},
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
            Column {
                OutlinedButton(onClick = onOpen) { Text(stringResource(openLabel)) }
                TextButton(onClick = onAction) { Text(stringResource(action)) }
                extraAction()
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
    MediaResolution.PageProbeDenied, MediaResolution.AccessDenied -> stringResource(R.string.home_scan_access_denied)
    MediaResolution.Unsupported -> stringResource(R.string.home_scan_unsupported)
    MediaResolution.IncompatibleFormat -> stringResource(R.string.error_incompatible_format)
    MediaResolution.NetworkError -> stringResource(R.string.home_scan_network_error)
    MediaResolution.Blocked -> stringResource(R.string.home_scan_blocked)
}

@Composable
private fun HomeEmpty(message: Int) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
    ) {
        Text(
            stringResource(message),
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun displayHost(url: String): String = url.toHttpUrlOrNull()?.host.orEmpty()
