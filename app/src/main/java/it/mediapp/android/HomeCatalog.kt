package it.mediapp.android

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import okhttp3.OkHttpClient

internal fun LazyListScope.homeCatalogItems(
    state: HomeCatalogState,
    artworkClient: OkHttpClient?,
    onRetry: () -> Unit,
    onManageSources: () -> Unit,
    onBrowseSource: (SavedSource) -> Unit,
    onSelect: (SearchResult) -> Unit,
    selectedSource: String? = null,
    platforms: (@Composable () -> Unit)? = null,
    sourceDirectory: (@Composable () -> Unit)? = null,
) {
    val populatedSources = state.titlesBySource.filter { (source, entries) ->
        entries.isNotEmpty() && (selectedSource == null || source.url == selectedSource)
    }
    populatedSources.forEach { (source, entries) ->
        item(key = "home-website:${source.url}") {
            CatalogShelf(
                stringResource(R.string.home_catalog_from_site, displayHost(source.url).removePrefix("www.")), entries,
                artworkClient, onSelect, modifier = Modifier.testTag("home-source-shelf:${source.url}"),
                onBrowse = { onBrowseSource(source) },
            )
        }
    }
    if (platforms != null) item(key = "home-platform-discovery") { platforms() }
    val (series, films) = state.results.filter { !it.webPage && selectedSource == null }
        .partition { it.episodes.isNotEmpty() }
    if (films.isNotEmpty()) item(key = "home-catalog-films") {
        CatalogShelf(stringResource(R.string.home_catalog_films), films, artworkClient, onSelect)
    }
    if (series.isNotEmpty()) item(key = "home-catalog-series") {
        CatalogShelf(stringResource(R.string.home_catalog_series), series, artworkClient, onSelect)
    }
    if (sourceDirectory != null) item(key = "home-source-directory") { sourceDirectory() }
    if (state.loading || populatedSources.isEmpty()) {
        item(key = "home-catalog-status") {
            val label = when {
                state.activeSources.isEmpty() -> R.string.home_catalog_add_source
                state.loading -> R.string.home_catalog_loading
                else -> R.string.home_catalog_empty
            }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(label),
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    if (!state.loading) {
                        val retry = state.sourceReports.any {
                            it.status == SearchSourceStatus.NetworkError || it.status == SearchSourceStatus.Timeout
                        }
                        TextButton(onClick = if (retry || selectedSource != null) onRetry else onManageSources) {
                            Text(stringResource(if (retry || selectedSource != null) R.string.search_catalog_refresh else R.string.home_tab_sources))
                        }
                    }
                }
                if (state.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
internal fun HomeSourceDirectory(
    state: HomeCatalogState,
    onBrowseSource: (SavedSource) -> Unit,
    onOpenWebPage: (String) -> Unit,
    onManageSources: () -> Unit,
) {
    val reports = state.sourceReports.associateBy { it.source }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            HomeShelfHeading(stringResource(R.string.home_source_directory), Modifier.weight(1f))
            TextButton(onClick = onManageSources) { Text(stringResource(R.string.home_tab_sources)) }
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.testTag("home-source-directory")) {
            items(state.activeSources, key = SavedSource::url) { source ->
                val catalogReady = !state.titlesBySource[source].isNullOrEmpty()
                Card(
                    onClick = {
                        if (catalogReady) onBrowseSource(source) else onOpenWebPage(source.url)
                    },
                    modifier = Modifier.width(164.dp).testTag("home-source:${source.url}"),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(displayHost(source.url).removePrefix("www."), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val label = when {
                            catalogReady -> R.string.search_catalog_browse
                            reports[source]?.status == SearchSourceStatus.AccessDenied -> R.string.home_source_access_denied
                            else -> R.string.web_session_open_site
                        }
                        Text(
                            stringResource(label), maxLines = 2,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun HomeCatalogControls(
    state: HomeCatalogState,
    selectedSource: String?,
    onSelectSource: (String?) -> Unit,
    onRefresh: () -> Unit,
) {
    val loaded = state.activeSources.filter { !state.titlesBySource[it].isNullOrEmpty() }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.home_your_sources),
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.semantics { heading() },
                )
                if (state.activeSources.isNotEmpty()) {
                    Text(
                        stringResource(R.string.home_catalog_count, loaded.size, state.activeSources.size),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (state.activeSources.isNotEmpty()) {
                TextButton(onClick = onRefresh, enabled = !state.loading) {
                    Text(stringResource(R.string.search_catalog_refresh))
                }
            }
        }
        if (loaded.size > 1 || selectedSource != null) {
            LazyRow(
                modifier = Modifier.testTag("home-source-filters"),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item {
                    SourceFilter(stringResource(R.string.home_catalog_all), selectedSource == null) {
                        onSelectSource(null)
                    }
                }
                items(loaded, key = SavedSource::url) { source ->
                    SourceFilter(displayHost(source.url).removePrefix("www."), selectedSource == source.url) {
                        onSelectSource(source.url)
                    }
                }
            }
        }
    }
}

@Composable
private fun SourceFilter(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        shape = RoundedCornerShape(24.dp),
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = MaterialTheme.colorScheme.primary,
            selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
        ),
    )
}

@Composable
internal fun CatalogShelf(
    title: String,
    results: List<SearchResult>,
    artworkClient: OkHttpClient?,
    onSelect: (SearchResult) -> Unit,
    modifier: Modifier = Modifier,
    onBrowse: (() -> Unit)? = null,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                title,
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            if (onBrowse != null) {
                TextButton(onClick = onBrowse) { Text(stringResource(R.string.home_see_all)) }
            }
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(results, key = { it.pageUrl.toString() }) { result ->
                CatalogPosterTile(
                    result, artworkClient, { onSelect(result) },
                    Modifier.width(114.dp).testTag(
                        if (onBrowse == null) "home-collection:${result.pageUrl}" else "home-poster:${result.pageUrl}",
                    ),
                )
            }
        }
    }
}

@Composable
internal fun CatalogPosterTile(
    result: SearchResult,
    artworkClient: OkHttpClient?,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        onClick = onSelect,
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f)) {
            CinemaBackdrop(result, artworkClient)
            Column(Modifier.align(Alignment.BottomStart).padding(10.dp)) {
                Text(
                    result.title,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    color = Color.White,
                    style = MaterialTheme.typography.titleSmall,
                )
                result.year?.let {
                    Text(it.toString(), color = CinemaCaption, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

private val CinemaCaption = Color(0xFFCFDFE1)
private val CinemaShade = Color(0xFF0B1519)

@Composable
internal fun CinemaLibraryShelf(
    title: Int,
    entries: List<LibraryEntry>,
    artworkByUrl: Map<String, SearchResult>,
    artworkClient: OkHttpClient?,
    onBrowse: () -> Unit,
    onOpen: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            HomeShelfHeading(stringResource(title), Modifier.weight(1f))
            TextButton(onClick = onBrowse) { Text(stringResource(R.string.home_see_all)) }
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(entries, key = LibraryEntry::url) { entry ->
                val result = artworkByUrl[entry.url]
                Card(
                    modifier = Modifier.width(206.dp).testTag("home-library:${entry.url}"),
                    shape = RoundedCornerShape(16.dp),
                    onClick = { onOpen(entry.url) },
                ) {
                    Box(Modifier.fillMaxWidth().heightIn(min = 108.dp)) {
                        CinemaBackdrop(result, artworkClient)
                        Column(
                            modifier = Modifier.align(Alignment.BottomStart).padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                result?.title ?: featuredMediaLabel(entry).title,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                color = Color.White,
                                style = MaterialTheme.typography.titleSmall,
                            )
                            if (entry.positionMs > 0) {
                                val seconds = entry.positionMs / 1_000
                                Text(
                                    stringResource(R.string.home_resume_position, seconds / 60, seconds % 60),
                                    color = CinemaCaption,
                                    style = MaterialTheme.typography.labelSmall,
                                )
                                if (entry.durationMs > entry.positionMs) {
                                    LinearProgressIndicator(
                                        progress = { entry.positionMs.toFloat() / entry.durationMs },
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun HomeShelfHeading(title: String, modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(width = 4.dp, height = 20.dp).clip(RoundedCornerShape(4.dp))
            .background(MaterialTheme.colorScheme.primary))
        Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
    }
}

@Composable
private fun BoxScope.CinemaBackdrop(result: SearchResult?, artworkClient: OkHttpClient?) {
    Box(
        Modifier.matchParentSize().background(
            Brush.linearGradient(listOf(MaterialTheme.colorScheme.primaryContainer, CinemaShade)),
        ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(R.drawable.nav_library), contentDescription = null, tint = CinemaCaption)
        val poster = result?.posterUrl
        if (artworkClient != null && poster != null) {
            CatalogPoster(artworkClient, poster, Modifier.matchParentSize(), ContentScale.Crop)
        }
    }
    Box(
        Modifier.matchParentSize().background(
            Brush.verticalGradient(0f to Color.Transparent, 0.4f to Color(0x30100D1A), 1f to CinemaShade),
        ),
    )
}
