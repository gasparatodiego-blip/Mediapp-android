package it.mediapp.android

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import okhttp3.OkHttpClient

internal fun LazyListScope.homeCatalogItems(
    state: HomeCatalogState,
    artworkClient: OkHttpClient?,
    onRetry: () -> Unit,
    onSelect: (SearchResult) -> Unit,
) {
    if (state.loading || state.results.isEmpty()) {
        item(key = "home-catalog-status") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(if (state.loading) R.string.home_catalog_loading else R.string.home_catalog_empty),
                    modifier = Modifier.weight(1f),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (!state.loading) TextButton(onClick = onRetry) {
                    Text(stringResource(R.string.search_catalog_refresh))
                }
            }
            if (state.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        return
    }

    val (series, films) = state.results.partition { it.episodes.isNotEmpty() }
    if (films.isNotEmpty()) item(key = "home-catalog-films") {
        CatalogShelf(
            if (state.publicArchive) R.string.home_catalog_archive else R.string.home_catalog_films,
            films, artworkClient, onSelect,
        )
    }
    if (series.isNotEmpty()) item(key = "home-catalog-series") {
        CatalogShelf(R.string.home_catalog_series, series, artworkClient, onSelect)
    }
}

@Composable
private fun CatalogShelf(
    title: Int,
    results: List<SearchResult>,
    artworkClient: OkHttpClient?,
    onSelect: (SearchResult) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            stringResource(title),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.semantics { heading() },
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(results, key = { it.pageUrl.toString() }) { result ->
                Card(
                    modifier = Modifier.width(116.dp).testTag("home-poster:${result.pageUrl}"),
                    onClick = { onSelect(result) },
                ) {
                    Surface(color = MaterialTheme.colorScheme.surfaceVariant) {
                        Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f), contentAlignment = Alignment.Center) {
                            Icon(painterResource(R.drawable.nav_library), contentDescription = null)
                            val poster = result.posterUrl
                            if (artworkClient != null && poster != null) {
                                CatalogPoster(artworkClient, poster, Modifier.fillMaxSize(), ContentScale.Crop)
                            }
                        }
                    }
                    Column(Modifier.padding(9.dp)) {
                        Text(
                            result.title,
                            minLines = 2,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Text(
                            result.year?.toString() ?: result.pageUrl.host,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}
