package it.mediapp.android

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyListState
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
import androidx.compose.runtime.key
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
    Explore(R.string.home_discover, R.drawable.nav_explore),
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
    onSubmitSource: suspend (String) -> SourceAddResult,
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
    homeCatalog: HomeCatalogState = HomeCatalogState(),
    onRefreshHomeCatalog: () -> Unit = {},
    metadata: CatalogMetadataSession? = null,
    sourceLists: List<String> = emptyList(),
    syncingLists: Boolean = false,
    failedLists: Int? = null,
    onDetachSourceList: (String) -> Unit = {},
) {
    var tab by rememberSaveable { mutableStateOf(HomeTab.Start) }
    var selectedPlatform by rememberSaveable { mutableStateOf<StreamingPlatform?>(null) }
    var platformFromHome by rememberSaveable { mutableStateOf(false) }
    var sourceChoices by remember { mutableStateOf<List<CatalogSourceChoice>>(emptyList()) }
    var homeSourceFilter by rememberSaveable { mutableStateOf<String?>(null) }
    var showMetadataSettings by remember { mutableStateOf(false) }
    var selectedTitle by remember { mutableStateOf<SearchResult?>(null) }
    var linkInput by rememberSaveable { mutableStateOf("") }
    var pendingSourceRemoval by rememberSaveable { mutableStateOf<String?>(null) }
    var remoteQuery by rememberSaveable { mutableStateOf(searchState.query) }
    var sourceInput by rememberSaveable { mutableStateOf("") }
    var addingSource by remember { mutableStateOf(false) }
    var sourceResult by remember { mutableStateOf<SourceAddResult?>(null) }
    val sourceScope = rememberCoroutineScope()
    val destinationState = rememberSaveableStateHolder()
    val clipboard = LocalClipboard.current.nativeClipboard
    val focus = LocalFocusManager.current
    val changeTab: (HomeTab) -> Unit = {
        focus.clearFocus()
        selectedPlatform = null
        tab = it
    }
    val backFromExplore = {
        if (selectedPlatform != null && !platformFromHome) {
            selectedPlatform = null
        } else changeTab(HomeTab.Start)
    }
    val explorePlatform: (StreamingPlatform) -> Unit = {
        platformFromHome = tab == HomeTab.Start
        selectedPlatform = it
        tab = HomeTab.Explore
    }
    BackHandler(enabled = tab != HomeTab.Start) {
        if (tab == HomeTab.Explore) backFromExplore() else changeTab(HomeTab.Start)
    }
    val resultsByUrl = remember(scanResults) { scanResults.associateBy { it.source.url } }
    val enabledSources = remember(sources) { sources.filter(SavedSource::enabled) }
    val hasEnabledSources = enabledSources.isNotEmpty()
    var lastHomeSources by remember { mutableStateOf(enabledSources) }
    val visibleSourceFilter = homeSourceFilter?.takeIf { url -> enabledSources.any { it.url == url } }
    val content = remember(library) { mediaHubContent(library) }
    val catalog = homeCatalog.takeIf { it.activeSources == enabledSources }
        ?: HomeCatalogState(activeSources = enabledSources, loading = enabledSources.isNotEmpty())
    val reportsBySource = remember(catalog.sourceReports) { catalog.sourceReports.associateBy { it.source } }
    val browseSource: (SavedSource) -> Unit = { source ->
        onBrowseCatalog(source)
        changeTab(HomeTab.Search)
    }
    val artworkByUrl = remember(catalog.results) {
        catalog.results.associateBy { it.pageUrl.toString() }
    }
    val sourceContent = remember(library, enabledSources, catalog.results) {
        val sourceUrls = enabledSources.mapTo(mutableSetOf(), SavedSource::url)
        catalog.results.forEach { result ->
            MediappLibrary.storableUrl(result.pageUrl.toString())?.let(sourceUrls::add)
            result.episodes.mapNotNullTo(sourceUrls) { MediappLibrary.storableUrl(it.videoUrl.toString()) }
        }
        mediaHubContent(library.filter { it.url in sourceUrls })
    }
    val openCatalogTitle: (SearchResult) -> Unit = { result ->
        when {
            result.directVideo -> onPlayDeclaredVideo(result)
            result.webPage -> onBrowseLink(result.pageUrl.toString())
            else -> onOpenCatalogLink(result.pageUrl.toString())
        }
    }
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
    val addSource: () -> Unit = {
        val input = sourceInput.trim()
        if (input.isNotEmpty() && !addingSource) {
            focus.clearFocus()
            sourceResult = null
            addingSource = true
            sourceScope.launch {
                try {
                    val result = onSubmitSource(input)
                    if (result is SourceAddResult.Saved && result.counts.added > 0) sourceInput = ""
                    sourceResult = result
                } finally {
                    addingSource = false
                }
            }
        }
    }

    if (showMetadataSettings && metadata != null) {
        TmdbTokenDialog(
            metadata,
            onOpenWebPage = onBrowseLink,
            onDismiss = { showMetadataSettings = false },
        )
    }
    if (tab == HomeTab.Start || tab == HomeTab.Explore) selectedTitle?.takeIf { it in catalog.results }?.let { result ->
        val choices = remember(result, catalog.titlesBySource, metadata?.matchRevision) {
            catalogSourceChoices(result, catalog.titlesBySource) { metadata?.matchFor(it) }
        }
        CatalogDetailsDialog(
            result = result,
            onDismiss = { selectedTitle = null },
            onOpen = { if (choices.size > 1) sourceChoices = choices else openCatalogTitle(result) },
            onPlayEpisodes = onPlayEpisodes,
            onOpenWebPage = onBrowseLink,
            metadata = metadata,
            openLabel = R.string.platform_choose_source.takeIf { choices.size > 1 },
        )
    }
    if (sourceChoices.isNotEmpty()) CatalogSourceChooser(
        choices = sourceChoices,
        onDismiss = { sourceChoices = emptyList() },
        onSelect = {
            sourceChoices = emptyList()
            openCatalogTitle(it)
        },
    )

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        Column(Modifier.safeDrawingPadding().imePadding()) {
            if (tab == HomeTab.Start) {
                Row(
                    modifier = Modifier.fillMaxWidth().background(
                        Brush.horizontalGradient(listOf(
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.52f),
                            MaterialTheme.colorScheme.background,
                        )),
                    ).padding(start = 18.dp, end = 12.dp, top = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        stringResource(R.string.home_brand),
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f).semantics { heading() },
                    )
                    IconButton(onClick = { changeTab(HomeTab.Search) }) {
                        Icon(painterResource(R.drawable.nav_search), stringResource(R.string.home_tab_search))
                    }
                    IconButton(onClick = { changeTab(HomeTab.Sources) }) {
                        Icon(painterResource(R.drawable.nav_sources), stringResource(R.string.home_tab_sources))
                    }
                }
            }
            if (tab == HomeTab.Explore && metadata != null) {
                key(selectedPlatform) {
                    PlatformCatalogPage(
                        metadata, selectedPlatform, catalog.results, catalog.loading,
                        onPlatform = explorePlatform,
                        onSelect = { selectedTitle = it },
                        onBack = backFromExplore,
                        onSetup = { showMetadataSettings = true },
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                    )
                }
            } else destinationState.SaveableStateProvider(tab.name) {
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
                    contentPadding = PaddingValues(
                        start = 18.dp, end = 18.dp, top = if (tab == HomeTab.Start) 4.dp else 18.dp, bottom = 18.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    if (tab != HomeTab.Start) {
                        item {
                            Text(
                                if (tab == HomeTab.Search && searchState.catalog != null) {
                                    displayHost(searchState.catalog.url)
                                } else {
                                    stringResource(if (tab == HomeTab.Sources) R.string.home_sources_title else tab.label)
                                },
                                style = MaterialTheme.typography.headlineMedium,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.semantics { heading() },
                            )
                        }
                    }
                    when (tab) {
                        HomeTab.Start -> {
                            if (sourceContent.resume.isNotEmpty()) {
                                item(key = R.string.home_continue) {
                                    CinemaLibraryShelf(
                                        R.string.home_continue, sourceContent.resume.take(6), artworkByUrl, artworkClient,
                                        onBrowse = { changeTab(HomeTab.History) }, onOpen = onOpenSavedLink,
                                    )
                                }
                            }
                            item(key = "home-catalog-controls") {
                                HomeCatalogControls(
                                    catalog, visibleSourceFilter,
                                    onSelectSource = { homeSourceFilter = it },
                                    onRefresh = onRefreshHomeCatalog,
                                )
                            }
                            val browsePlatforms: (@Composable () -> Unit)? = if (metadata != null) {
                                { PlatformTiles(explorePlatform) }
                            } else null
                            val browseDirectory: (@Composable () -> Unit)? = if (hasEnabledSources) {
                                { HomeSourceDirectory(catalog, browseSource, onBrowseLink) { changeTab(HomeTab.Sources) } }
                            } else null
                            homeCatalogItems(
                                catalog, artworkClient, onRefreshHomeCatalog,
                                onManageSources = { changeTab(HomeTab.Sources) },
                                onBrowseSource = browseSource,
                                onSelect = { selectedTitle = it },
                                selectedSource = visibleSourceFilter,
                                platforms = browsePlatforms,
                                sourceDirectory = browseDirectory,
                            )
                            val personalShelves = listOf(
                                Triple(R.string.home_your_library, sourceContent.saved, HomeTab.Library),
                                Triple(R.string.home_tab_favorites, sourceContent.favorites, HomeTab.Favorites),
                                Triple(R.string.hub_recent, sourceContent.recent.filter { it.positionMs <= 0 }, HomeTab.History),
                            )
                            personalShelves.filter { it.second.isNotEmpty() }.forEach { (title, entries, destination) ->
                                item(key = title) {
                                    CinemaLibraryShelf(
                                        title, entries.take(6), artworkByUrl, artworkClient,
                                        onBrowse = { changeTab(destination) },
                                        onOpen = onOpenSavedLink,
                                    )
                                }
                            }
                        }
                        HomeTab.Search -> remoteSearchItems(
                            remoteQuery, { remoteQuery = it }, searchState, hasEnabledSources,
                            submitSearch, onOpenLink, library, onToggleSaved, onToggleFavorite, onCancelSearch,
                            artworkClient, onBrowseCatalog, onOpenCatalogLink, onPlayDeclaredVideo, onPlayEpisodes,
                            onOpenWebPage = onBrowseLink, metadata = metadata,
                        )
                        HomeTab.Sources -> {
                            item { LinkEntryCard(linkInput, { linkInput = it }, openInput, pasteLink) {
                                focus.clearFocus()
                                onBrowseLink(linkInput.trim())
                            } }
                            if (metadata != null) item(key = "metadata-settings") {
                                TextButton(onClick = { showMetadataSettings = true }) {
                                    Text(stringResource(R.string.tmdb_settings))
                                }
                            }
                            item { SectionTitle(R.string.hub_configured) }
                            item {
                                OutlinedTextField(
                                    value = sourceInput,
                                    onValueChange = {
                                        sourceInput = it
                                        sourceResult = null
                                    },
                                    label = { Text(stringResource(R.string.home_source_url)) },
                                    modifier = Modifier.fillMaxWidth(),
                                    enabled = !addingSource,
                                    singleLine = true,
                                    isError = sourceResult == SourceAddResult.InvalidUrl,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                                    keyboardActions = KeyboardActions(onDone = { addSource() }),
                                )
                            }
                            item {
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Button(
                                        onClick = addSource,
                                        enabled = sourceInput.isNotBlank() && !addingSource,
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Text(stringResource(R.string.home_submit_source))
                                    }
                                    if (addingSource) {
                                        Text(stringResource(R.string.home_source_adding))
                                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                    }
                                    sourceResult?.let { Text(sourceAddMessage(it)) }
                                }
                            }
                            if (sourceLists.isNotEmpty()) item(key = "connected-source-lists") {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    SectionTitle(R.string.source_lists_title)
                                    sourceLists.forEach { list ->
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(list, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                                            TextButton(onClick = { onDetachSourceList(list) }, enabled = !syncingLists && !addingSource) {
                                                Text(stringResource(R.string.source_lists_detach))
                                            }
                                        }
                                    }
                                    OutlinedButton(onClick = onRefreshHomeCatalog, enabled = !syncingLists) {
                                        Text(stringResource(R.string.source_lists_refresh))
                                    }
                                    if (syncingLists) {
                                        LinearProgressIndicator(Modifier.fillMaxWidth())
                                    } else if (failedLists != null) {
                                        Text(stringResource(if (failedLists == 0) R.string.source_lists_refreshed
                                        else R.string.source_lists_failure))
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
                                    reportsBySource[source]?.let { report ->
                                        Text(
                                            searchSourceMessage(report, catalog = true),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        report.externalFeed?.toString()?.let(MediappLibrary::storableUrl)?.takeIf { feed ->
                                            sources.none { it.url == feed }
                                        }?.let { feed ->
                                            TextButton(
                                                enabled = !addingSource,
                                                onClick = {
                                                    sourceInput = feed
                                                    sourceResult = null
                                                    sourceScope.launch { listState.scrollToItem(0) }
                                                },
                                            ) {
                                                Text(stringResource(R.string.home_catalog_use_feed))
                                            }
                                        }
                                    }
                                    if (resolution != null) {
                                        Text(scanStatus(resolution), color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    if (canBrowseCatalog(source)) {
                                        TextButton(onClick = { browseSource(source) }) {
                                            Text(stringResource(R.string.search_catalog_browse))
                                        }
                                    }
                                    if (source.enabled) {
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
                HomeTab.entries.filterNot {
                    it == HomeTab.History || it == HomeTab.Explore && metadata == null
                }.forEach { page ->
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
private fun sourceAddMessage(result: SourceAddResult): String = when (result) {
    SourceAddResult.InvalidUrl -> stringResource(R.string.home_source_invalid)
    SourceAddResult.InvalidList -> stringResource(R.string.home_import_sources_invalid_list)
    SourceAddResult.ListUnavailable -> stringResource(R.string.home_import_sources_unavailable)
    is SourceAddResult.Saved -> with(result.counts) {
        when {
            result.isList -> stringResource(R.string.home_import_sources_result, added, duplicate, invalid, overLimit)
            duplicate > 0 -> stringResource(R.string.home_source_duplicate)
            overLimit > 0 -> stringResource(R.string.home_source_capacity, MAX_SAVED_SOURCES)
            else -> stringResource(R.string.home_source_added)
        }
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
