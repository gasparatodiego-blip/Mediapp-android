package it.mediapp.android

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

@Composable
internal fun PlatformDiscovery(
    session: CatalogMetadataSession,
    onSetup: () -> Unit,
    sourceTitles: List<SearchResult>,
    sourcesLoading: Boolean,
    onSelect: (SearchResult) -> Unit,
) {
    var platform by rememberSaveable { mutableStateOf<StreamingPlatform?>(null) }
    var kind by rememberSaveable { mutableStateOf<TmdbKind?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    val token = session.token
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            stringResource(R.string.platform_discover),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.semantics { heading() },
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(StreamingPlatform.entries, key = StreamingPlatform::providerId) { entry ->
                val active = platform == entry
                Card(
                    onClick = { platform = entry },
                    modifier = Modifier.width(124.dp).semantics { selected = active }
                        .testTag("streaming-platform:${entry.name}"),
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = if (active) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.surfaceVariant,
                    ),
                ) {
                    Column(
                        Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(entry.label, style = MaterialTheme.typography.titleSmall)
                    }
                }
            }
        }
        val selected = platform ?: return@Column
        val pinned = remember(sourceTitles, session.platformRevision) {
            sourceTitles.associateWith(session::pinnedPlatforms)
        }
        val scan = if (token != null && sourceTitles.isNotEmpty()) {
            key(sourceTitles, token, session.matchRevision, retry) {
                val state by produceState(PlatformScan()) {
                    val savedMatches = sourceTitles.mapNotNull { result ->
                        session.matchFor(result)?.let { result to it }
                    }.toMap()
                    value = session.tmdb.classifySourceTitles(sourceTitles, savedMatches, token) { value = it }
                }
                state
            }
        } else PlatformScan(loading = false)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            (listOf(null) + TmdbKind.entries).forEach { option ->
                FilterChip(
                    selected = kind == option,
                    onClick = { kind = option },
                    label = {
                        Text(stringResource(when (option) {
                            null -> R.string.home_catalog_all
                            TmdbKind.Movie -> R.string.tmdb_movie
                            TmdbKind.Tv -> R.string.tmdb_series
                        }))
                    },
                )
            }
        }
        val titles = sourceTitles.filter { result ->
            val match = scan.matches[result]
            val verifiedKind = match?.kind ?: tmdbLookup(result).kind
            (kind == null || verifiedKind == kind) &&
                (selected in pinned[result].orEmpty() || selected in match?.platforms.orEmpty())
        }
        if (titles.isNotEmpty()) {
            CatalogShelf(selected.label, titles, session.artworkClient, onSelect)
        } else if (!scan.loading && !sourcesLoading) {
            Text(stringResource(if (sourceTitles.isEmpty()) R.string.home_catalog_empty else R.string.platform_empty))
        }
        if (scan.loading || sourcesLoading) {
            Text(stringResource(R.string.platform_checking), style = MaterialTheme.typography.bodySmall)
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        if (sourceTitles.isNotEmpty() && (token == null || scan.tokenRejected)) {
            Text(stringResource(if (scan.tokenRejected) R.string.tmdb_token_rejected else R.string.platform_setup_hint))
            TextButton(onClick = onSetup) { Text(stringResource(R.string.tmdb_settings)) }
        } else if (scan.incomplete && !scan.loading) {
            Text(stringResource(R.string.tmdb_error))
            TextButton(onClick = { retry += 1 }) { Text(stringResource(R.string.search_catalog_refresh)) }
        }
        if (scan.matches.isNotEmpty()) {
            Text(stringResource(R.string.tmdb_justwatch_credit), style = MaterialTheme.typography.bodySmall)
            Text(stringResource(R.string.tmdb_notice), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
internal fun PinnedPlatformChoices(result: SearchResult, session: CatalogMetadataSession) {
    val platforms = remember(result, session.platformRevision) { session.pinnedPlatforms(result) }
    Text(stringResource(R.string.platform_manual_title), style = MaterialTheme.typography.titleSmall)
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(StreamingPlatform.entries, key = StreamingPlatform::providerId) { platform ->
            FilterChip(
                selected = platform in platforms,
                onClick = { session.togglePinnedPlatform(result, platform) },
                label = { Text(platform.label) },
            )
        }
    }
}
