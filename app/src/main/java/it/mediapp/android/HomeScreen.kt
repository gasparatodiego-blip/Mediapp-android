package it.mediapp.android

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.launch

private enum class HomeTab(val label: Int, val icon: Int) {
    Start(R.string.home_tab_start, R.drawable.nav_start),
    Search(R.string.home_tab_search, R.drawable.nav_search),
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
    onBrowseLink: (String) -> Unit = onOpenLink,
    onSetSourceEnabled: (String, Boolean) -> Unit = { _, _ -> },
    canBrowseCatalog: (SavedSource) -> Boolean = { false },
    onBrowseCatalog: (SavedSource) -> Unit = {},
    artworkClient: okhttp3.OkHttpClient? = null,
    onOpenCatalogLink: (String) -> Unit = onOpenLink,
    onPlayDeclaredVideo: (SearchResult) -> Unit = { onOpenLink(it.pageUrl.toString()) },
    onPlayEpisodes: (List<CatalogEpisode>) -> Unit = {},
    onOpenSavedLink: (String) -> Unit = onOpenLink,
    onImportSources: (suspend (String) -> SourceImportResult)? = null,
    homeCatalog: HomeCatalogState = HomeCatalogState(loading = false),
    onRefreshHomeCatalog: () -> Unit = {},
) {
    var tab by rememberSaveable { mutableStateOf(HomeTab.Start) }
    var selectedTitle by remember { mutableStateOf<SearchResult?>(null) }
    var linkInput by rememberSaveable { mutableStateOf("") }
    var pendingSourceRemoval by rememberSaveable { mutableStateOf<String?>(null) }
    var remoteQuery by rememberSaveable { mutableStateOf(searchState.query) }
    var sourceInput by rememberSaveable { mutableStateOf("") }
    var sourceError by remember { mutableStateOf(false) }
    var sourceAdded by remember { mutableStateOf(false) }
    var importingSources by remember { mutableStateOf(false) }
    var importResult by remember { mutableStateOf<SourceImportResult?>(null) }
    val importScope = rememberCoroutineScope()
    val destinationState = rememberSaveableStateHolder()
    val clipboard = LocalClipboard.current.nativeClipboard
    val focus = LocalFocusManager.current
    val changeTab: (HomeTab) -> Unit = {
        focus.clearFocus()
        tab = it
    }
    BackHandler(enabled = tab != HomeTab.Start) { changeTab(HomeTab.Start) }
    val resultsByUrl = remember(scanResults) { scanResults.associateBy { it.source.url } }
    val enabledSources = remember(sources) { sources.filter(SavedSource::enabled) }
    val hasEnabledSources = enabledSources.isNotEmpty()
    var lastHomeSources by remember { mutableStateOf(enabledSources) }
    val canSubmitFromHome = hasEnabledSources && remoteQuery.trim().length in 1..MAX_SEARCH_QUERY_LENGTH
    val content = remember(library) { mediaHubContent(library) }
    val pasteLink = {
        val clip = clipboard.primaryClip
        if (clip != null && clip.itemCount > 0) {
            clip.getItemAt(0).text?.toString()?.trim()?.takeIf(String::isNotEmpty)?.let { linkInput = it }
        }
        changeTab(HomeTab.Sources)
    }
    val openInput = {
        focus.clearFocus()
        onOpenLink(linkInput.trim())
    }
    val submitSearch = {
        focus.clearFocus()
        onSearch(remoteQuery.trim())
    }
    val searchFromHome = {
        changeTab(HomeTab.Search)
        if (canSubmitFromHome) submitSearch()
    }
    val addSource = {
        importResult = null
        sourceAdded = onAddSource(sourceInput.trim())
        if (sourceAdded) {
            sourceInput = ""
            sourceError = false
            focus.clearFocus()
        } else {
            sourceError = true
        }
    }

    if (tab == HomeTab.Start) selectedTitle?.let { result ->
        CatalogDetailsDialog(
            result = result,
            onDismiss = { selectedTitle = null },
            onOpen = {
                if (result.directVideo) onPlayDeclaredVideo(result)
                else onOpenCatalogLink(result.pageUrl.toString())
            },
            onPlayEpisodes = onPlayEpisodes,
        )
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        Column(Modifier.safeDrawingPadding().imePadding()) {
            destinationState.SaveableStateProvider(tab.name) {
                var search by rememberSaveable { mutableStateOf("") }
                var sortByTitle by rememberSaveable { mutableStateOf(false) }
                val visibleEntries = remember(content, tab, search, sortByTitle) {
                    val entries = when (tab) {
                        HomeTab.Library -> content.saved
                        HomeTab.Favorites -> content.favorites
                        HomeTab.History -> content.recent
                        else -> emptyList()
                    }.filter { entry ->
                        entry.title.orEmpty().contains(search.trim(), ignoreCase = true) ||
                            entry.url.substringBefore('?').contains(search.trim(), ignoreCase = true)
                    }
                    if (sortByTitle) entries.sortedBy { it.title.orEmpty().ifBlank { displayHost(it.url) }.lowercase() }
                    else entries
                }
                val listState = rememberSaveable(saver = LazyListState.Saver) { LazyListState() }
                LaunchedEffect(tab, enabledSources) {
                    if (tab == HomeTab.Start && lastHomeSources != enabledSources) {
                        lastHomeSources = enabledSources
                        listState.scrollToItem(0)
                    }
                }
                LazyColumn(
                    state = listState,
                    modifier = Modifier.weight(1f).fillMaxWidth().testTag("mediapp_screen_content"),
                    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    if (tab != HomeTab.Start) {
                        item {
                            Text(
                                stringResource(if (tab == HomeTab.Sources) R.string.home_sources_title else tab.label),
                                style = MaterialTheme.typography.headlineMedium,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.semantics { heading() },
                            )
                        }
                    }
                    when (tab) {
                        HomeTab.Start -> {
                            item {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        stringResource(R.string.app_name),
                                        style = MaterialTheme.typography.headlineMedium,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.weight(1f).semantics { heading() },
                                    )
                                    TextButton(onClick = { changeTab(HomeTab.Sources) }) {
                                        Text(stringResource(R.string.home_tab_sources))
                                    }
                                }
                            }
                            item {
                                OutlinedTextField(
                                    value = remoteQuery,
                                    onValueChange = { remoteQuery = it },
                                    label = { Text(stringResource(R.string.search_query)) },
                                    modifier = Modifier.fillMaxWidth(),
                                    singleLine = true,
                                    shape = RoundedCornerShape(18.dp),
                                    trailingIcon = {
                                        IconButton(onClick = searchFromHome) {
                                            Icon(
                                                painterResource(R.drawable.nav_search),
                                                contentDescription = stringResource(R.string.home_tab_search),
                                            )
                                        }
                                    },
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                    keyboardActions = KeyboardActions(onSearch = { searchFromHome() }),
                                )
                            }
                            homeCatalogItems(
                                homeCatalog, artworkClient, onRefreshHomeCatalog,
                                onSelect = { selectedTitle = it },
                            )
                            if (hasEnabledSources) item(key = "home-saved-sources") {
                                Column(
                                    modifier = Modifier.testTag("home_saved_sources"),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Box(Modifier.weight(1f)) { SectionTitle(R.string.hub_configured) }
                                        TextButton(onClick = { changeTab(HomeTab.Sources) }) {
                                            Text(stringResource(R.string.home_all_sources))
                                        }
                                    }
                                    enabledSources.takeLast(3).asReversed().forEach { source ->
                                        OutlinedButton(
                                            modifier = Modifier.fillMaxWidth(),
                                            onClick = {
                                                if (canBrowseCatalog(source)) {
                                                    onBrowseCatalog(source)
                                                    changeTab(HomeTab.Search)
                                                } else {
                                                    onOpenLink(source.url)
                                                }
                                            },
                                        ) {
                                            Text(displayHost(source.url), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                }
                            }
                            item {
                                FeaturedMediaCard(content.featured, onOpenSavedLink, { changeTab(HomeTab.Search) },
                                    pasteLink, { changeTab(HomeTab.Sources) })
                            }
                            item {
                                HomeShelf(R.string.home_continue, R.string.home_no_resume, content.resume.take(4),
                                    { changeTab(HomeTab.History) }, onOpenSavedLink, onToggleFavorite, onToggleSaved)
                            }
                            item {
                                HomeShelf(R.string.home_your_library, R.string.home_no_library, content.saved.take(4),
                                    { changeTab(HomeTab.Library) }, onOpenSavedLink, onToggleFavorite, onToggleSaved)
                            }
                            item {
                                HomeShelf(R.string.home_tab_favorites, R.string.home_no_favorites, content.favorites.take(4),
                                    { changeTab(HomeTab.Favorites) }, onOpenSavedLink, onToggleFavorite, onToggleSaved)
                            }
                            item {
                                HomeShelf(R.string.hub_recent, R.string.home_no_history, content.recent.take(4),
                                    { changeTab(HomeTab.History) }, onOpenSavedLink, onToggleFavorite, onToggleSaved)
                            }
                            item {
                                SectionTitle(R.string.hub_quick)
                                HubActions({ changeTab(HomeTab.Search) }, pasteLink, { changeTab(HomeTab.Sources) })
                            }
                        }
                        HomeTab.Search -> remoteSearchItems(
                            remoteQuery, { remoteQuery = it }, searchState, hasEnabledSources,
                            submitSearch, onOpenLink, library, onToggleSaved, onToggleFavorite, onCancelSearch,
                            artworkClient, onBrowseCatalog, onOpenCatalogLink, onPlayDeclaredVideo, onPlayEpisodes,
                        )
                        HomeTab.Sources -> {
                            item { LinkEntryCard(linkInput, { linkInput = it }, openInput, pasteLink) {
                                focus.clearFocus()
                                onBrowseLink(linkInput.trim())
                            } }
                            item { SectionTitle(R.string.hub_configured) }
                            item {
                                OutlinedTextField(
                                    value = sourceInput,
                                    onValueChange = {
                                        sourceInput = it
                                        sourceError = false
                                        sourceAdded = false
                                        importResult = null
                                    },
                                    label = { Text(stringResource(R.string.home_source_url)) },
                                    modifier = Modifier.fillMaxWidth(),
                                    enabled = !importingSources,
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
                                    OutlinedButton(onClick = addSource, enabled = !importingSources,
                                        modifier = Modifier.fillMaxWidth()) {
                                        Text(stringResource(R.string.home_add_source))
                                    }
                                    onImportSources?.let { importList ->
                                        OutlinedButton(
                                            enabled = !importingSources && sourceInput.isNotBlank(),
                                            modifier = Modifier.fillMaxWidth(),
                                            onClick = {
                                                val input = sourceInput.trim()
                                                focus.clearFocus()
                                                sourceAdded = false
                                                sourceError = false
                                                importResult = null
                                                importingSources = true
                                                importScope.launch {
                                                    try {
                                                        val result = importList(input)
                                                        if (result is SourceImportResult.Imported && result.result.added > 0) {
                                                            sourceInput = ""
                                                        }
                                                        importResult = result
                                                    } finally {
                                                        importingSources = false
                                                    }
                                                }
                                            },
                                        ) { Text(stringResource(R.string.home_import_sources)) }
                                    }
                                    if (importingSources) {
                                        Text(stringResource(R.string.home_import_sources_loading))
                                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                    }
                                    importResult?.let { result ->
                                        Text(sourceImportMessage(result))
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
                                    enabled = hasEnabledSources && !scanning,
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
                            TextButton(onClick = { sortByTitle = !sortByTitle }) {
                                Text(stringResource(if (sortByTitle) R.string.hub_sort_recent else R.string.hub_sort_title))
                            }
                            if (tab == HomeTab.Library) {
                                TextButton(onClick = { changeTab(HomeTab.History) }) {
                                    Text(stringResource(R.string.home_tab_history))
                                }
                            }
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
                                status = stringResource(
                                    if (source.enabled) R.string.hub_source_enabled else R.string.hub_source_disabled,
                                ),
                                openLabel = resultAction ?: R.string.home_open_saved,
                                onOpen = {
                                    if (result != null && resultAction != null) {
                                        onOpenScanResult(result)
                                    } else {
                                        onOpenLink(source.url)
                                    }
                                },
                                action = R.string.home_remove_source,
                                onAction = { pendingSourceRemoval = source.url },
                                extraAction = {
                                    if (resolution != null) {
                                        Text(scanStatus(resolution), color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    if (canBrowseCatalog(source)) {
                                        TextButton(onClick = {
                                            onBrowseCatalog(source)
                                            changeTab(HomeTab.Search)
                                        }) { Text(stringResource(R.string.search_catalog_browse)) }
                                    } else if (source.enabled) {
                                        TextButton(onClick = { onBrowseLink(source.url) }) {
                                            Text(stringResource(R.string.web_session_open_site))
                                        }
                                    }
                                    TextButton(onClick = { onSetSourceEnabled(source.url, !source.enabled) }) {
                                        Text(stringResource(if (source.enabled) R.string.hub_disable else R.string.hub_enable))
                                    }
                                },
                            )
                        }
                        item {
                            SectionTitle(R.string.hub_providers)
                            SearchSourceSuggestions(sources) { url ->
                                focus.clearFocus()
                                onAddSource(url)
                            }
                        }
                    } else if (tab != HomeTab.Start && tab != HomeTab.Search) {
                        if (visibleEntries.isEmpty()) {
                            val message = if (search.isNotBlank()) R.string.home_no_results else when (tab) {
                                HomeTab.Favorites -> R.string.home_no_favorites
                                HomeTab.History -> R.string.home_no_history
                                else -> R.string.home_no_library
                            }
                            item { HomeEmpty(message) }
                        }
                        items(visibleEntries, key = LibraryEntry::url) { entry ->
                            LibraryCard(entry, onOpenSavedLink, onToggleFavorite, onToggleSaved)
                        }
                    }
                }
            }
            NavigationBar(
                modifier = Modifier.testTag("mediapp_bottom_navigation"),
                containerColor = MaterialTheme.colorScheme.surface,
            ) {
                HomeTab.entries.filterNot { it == HomeTab.History }.forEach { page ->
                    NavigationBarItem(
                        selected = tab == page || tab == HomeTab.History && page == HomeTab.Library,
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
    pendingSourceRemoval?.let { url ->
        ConfirmRemoval(displayHost(url), { pendingSourceRemoval = null }) {
            onRemoveSource(url)
            pendingSourceRemoval = null
        }
    }

}

@Composable
private fun sourceImportMessage(result: SourceImportResult): String = when (result) {
    SourceImportResult.InvalidUrl -> stringResource(R.string.home_import_sources_invalid_url)
    SourceImportResult.InvalidList -> stringResource(R.string.home_import_sources_invalid_list)
    SourceImportResult.Unavailable -> stringResource(R.string.home_import_sources_unavailable)
    is SourceImportResult.Imported -> with(result.result) {
        stringResource(R.string.home_import_sources_result, added, duplicate, invalid, overLimit)
    }
}

@Composable
private fun LinkEntryCard(
    input: String,
    onInputChange: (String) -> Unit,
    onOpen: () -> Unit,
    onPaste: () -> Unit,
    onBrowse: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp))
            .background(Brush.linearGradient(listOf(MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.surface)))
            .padding(22.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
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
        TextButton(onClick = onPaste) { Text(stringResource(R.string.hub_paste)) }
        Button(onClick = onOpen, enabled = input.isNotBlank(), modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
            Text(stringResource(R.string.analyze))
        }
        OutlinedButton(onClick = onBrowse, enabled = input.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.web_session_open_site))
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
                fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f).semantics { heading() })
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
    var confirm by rememberSaveable { mutableStateOf<Int?>(null) }
    SavedLinkCard(
        title = title,
        host = if (title == host) entry.url.removePrefix("https://") else host,
        onOpen = { onOpen(entry.url) },
        action = if (entry.favorite) R.string.home_unfavorite else R.string.home_favorite,
        onAction = { if (entry.favorite) confirm = R.string.home_unfavorite else onFavorite(entry.url, entry.title) },
        openLabel = if (entry.positionMs > 0) R.string.home_resume else R.string.home_open_saved,
        status = if (entry.positionMs > 0) {
            stringResource(R.string.home_resume_position, positionSeconds / 60, positionSeconds % 60)
        } else null,
        extraAction = {
            if (entry.durationMs > entry.positionMs && entry.positionMs > 0) {
                val progress = entry.positionMs.toFloat() / entry.durationMs
                LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
            }
            if (entry.lastViewedAtMs > 0) {
                val date = remember(entry.lastViewedAtMs) {
                    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(entry.lastViewedAtMs))
                }
                Text(stringResource(R.string.hub_last_viewed, date),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            TextButton(onClick = { if (entry.saved) confirm = R.string.home_unsave else onToggleSaved(entry.url, entry.title) }) {
                Text(stringResource(if (entry.saved) R.string.home_unsave else R.string.home_save))
            }
        },
    )
    confirm?.let { action ->
        ConfirmRemoval(title, { confirm = null }) {
            if (action == R.string.home_unsave) onToggleSaved(entry.url, entry.title)
            else onFavorite(entry.url, entry.title)
            confirm = null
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

@Composable
private fun SectionTitle(label: Int) {
    Text(stringResource(label), style = MaterialTheme.typography.titleLarge,
        modifier = Modifier.semantics { heading() })
}

@Composable
private fun ConfirmRemoval(title: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.hub_confirm)) },
        text = { Text(title) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(R.string.home_remove_source)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HubActions(onSearch: () -> Unit, onPaste: () -> Unit, onSources: () -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = onSearch) { Text(stringResource(R.string.home_tab_search)) }
        OutlinedButton(onClick = onPaste) { Text(stringResource(R.string.hub_paste)) }
        OutlinedButton(onClick = onSources) { Text(stringResource(R.string.home_add_source)) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FeaturedMediaCard(
    entry: LibraryEntry?,
    onOpen: (String) -> Unit,
    onSearch: () -> Unit,
    onPaste: () -> Unit,
    onSources: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (entry == null) {
                SectionTitle(R.string.hub_welcome)
                Text(
                    stringResource(R.string.hub_welcome_body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                HubActions(onSearch, onPaste, onSources)
            } else {
                val label = featuredMediaLabel(entry)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier.size(48.dp).clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painterResource(R.drawable.nav_library),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            label.title,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = if (label.subtitle == null) 1 else 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        label.subtitle?.let { host ->
                            Text(
                                host,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { onOpen(entry.url) }) {
                        Text(stringResource(if (entry.positionMs > 0) R.string.home_resume else R.string.home_scan_play))
                    }
                    TextButton(onClick = onPaste) { Text(stringResource(R.string.hub_paste)) }
                }
            }
        }
    }
}
