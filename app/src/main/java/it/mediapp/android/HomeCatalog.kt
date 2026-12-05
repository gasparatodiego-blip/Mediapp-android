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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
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
) {
    val populatedSources = state.titlesBySource.filterValues { it.isNotEmpty() }
    populatedSources.forEach { (source, entries) ->
        item(key = "home-website:${source.url}") {
            CatalogShelf(
                stringResource(R.string.home_catalog_from_site, displayHost(source.url)), entries,
                artworkClient, onSelect, modifier = Modifier.testTag("home-source-shelf:${source.url}"),
                onBrowse = { onBrowseSource(source) },
            )
        }
    }
    val (series, films) = state.results.filterNot(SearchResult::webPage)
        .partition { it.episodes.isNotEmpty() }
    if (films.isNotEmpty()) item(key = "home-catalog-films") {
        CatalogShelf(stringResource(R.string.home_catalog_films), films, artworkClient, onSelect)
    }
    if (series.isNotEmpty()) item(key = "home-catalog-series") {
        CatalogShelf(stringResource(R.string.home_catalog_series), series, artworkClient, onSelect)
    }
    if (state.loading || state.results.isEmpty()) {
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
                        TextButton(onClick = if (retry) onRetry else onManageSources) {
                            Text(stringResource(if (retry) R.string.search_catalog_refresh else R.string.home_tab_sources))
                        }
                    }
                }
                if (state.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun CatalogShelf(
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
                Card(
                    modifier = Modifier.width(114.dp).testTag(
                        if (onBrowse == null) "home-collection:${result.pageUrl}" else "home-poster:${result.pageUrl}",
                    ),
                    shape = RoundedCornerShape(12.dp),
                    onClick = { onSelect(result) },
                ) {
                    Column {
                        Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f)) {
                            CinemaBackdrop(result, artworkClient, shade = false)
                        }
                        Column(Modifier.padding(8.dp)) {
                            Text(
                                result.title,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.titleSmall,
                            )
                            result.year?.let {
                                Text(it.toString(), style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
        }
    }
}

private val CinemaCaption = Color(0xFFD8D4E5)
private val CinemaShade = Color(0xFF100D1A)

@Composable
internal fun CinemaFeature(
    result: SearchResult,
    artworkClient: OkHttpClient?,
    onShowDetails: () -> Unit,
    onPlay: (() -> Unit)?,
) {
    Box(
        Modifier.fillMaxWidth().heightIn(min = 236.dp).clip(RoundedCornerShape(24.dp)).testTag("home_hero"),
    ) {
        CinemaBackdrop(result, artworkClient)
        Column(
            modifier = Modifier.align(Alignment.BottomStart).padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(
                result.pageUrl.host,
                color = CinemaCaption,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                result.title,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                color = Color.White,
                fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.headlineMedium,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (onPlay != null) {
                    Button(onClick = onPlay) { Text(stringResource(result.catalogActionLabel())) }
                    TextButton(onClick = onShowDetails, modifier = Modifier.testTag("home_hero_details")) {
                        Text(stringResource(R.string.home_view_details), color = Color.White)
                    }
                } else {
                    Button(onClick = onShowDetails, modifier = Modifier.testTag("home_hero_details")) {
                        Text(stringResource(R.string.home_view_details))
                    }
                }
            }
        }
    }
}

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
            Text(
                stringResource(title),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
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
private fun BoxScope.CinemaBackdrop(result: SearchResult?, artworkClient: OkHttpClient?, shade: Boolean = true) {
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
    if (shade) Box(
        Modifier.matchParentSize().background(
            Brush.verticalGradient(0f to Color.Transparent, 0.4f to Color(0x30100D1A), 1f to CinemaShade),
        ),
    )
}
