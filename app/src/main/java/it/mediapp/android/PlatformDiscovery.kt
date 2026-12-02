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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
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
import java.io.IOException

@Composable
internal fun PlatformDiscovery(
    session: CatalogMetadataSession,
    onSetup: () -> Unit,
    onOpenWebPage: (String) -> Unit,
) {
    var platform by rememberSaveable { mutableStateOf<StreamingPlatform?>(null) }
    var kind by rememberSaveable { mutableStateOf(TmdbKind.Movie) }
    var title by remember { mutableStateOf<TmdbCandidate?>(null) }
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
                    onClick = {
                        platform = entry
                        if (token == null) onSetup()
                    },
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
        val selected = platform
        if (selected == null) return@Column
        if (token == null) {
            Text(stringResource(R.string.platform_setup_hint), style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = onSetup) { Text(stringResource(R.string.tmdb_settings)) }
            return@Column
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TmdbKind.entries.forEach { option ->
                FilterChip(
                    selected = kind == option,
                    onClick = { kind = option },
                    label = {
                        Text(stringResource(if (option == TmdbKind.Movie) R.string.tmdb_movie else R.string.tmdb_series))
                    },
                )
            }
        }
        PlatformDataSection(listOf(selected, kind, token), onSetup, { session.tmdb.discover(selected, kind, token) }) { titles ->
            if (titles.isEmpty()) {
                Text(stringResource(R.string.platform_empty, selected.label))
            } else {
                val byPage = titles.associateBy { it.identity.page }
                CatalogShelf(
                    selected.label,
                    titles.map { SearchResult(it.title, it.identity.page, year = it.year, posterUrl = it.poster) },
                    session.artworkClient,
                    onSelect = { title = byPage.getValue(it.pageUrl) },
                )
            }
            Text(stringResource(R.string.tmdb_justwatch_credit), style = MaterialTheme.typography.bodySmall)
            Text(stringResource(R.string.tmdb_notice), style = MaterialTheme.typography.bodySmall)
        }
        title?.let { candidate ->
            AlertDialog(
                onDismissRequest = { title = null },
                title = { Text(candidate.title) },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        PlatformDataSection(listOf(candidate.identity, token), {
                            title = null
                            onSetup()
                        }, { session.tmdb.details(candidate.identity, token) }) {
                            TmdbInformation(it, session) { url ->
                                title = null
                                onOpenWebPage(url)
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { title = null }) { Text(stringResource(R.string.search_catalog_close)) }
                },
            )
        }
    }
}

@Composable
private fun <T : Any> PlatformDataSection(
    request: List<Any>,
    onSetup: () -> Unit,
    load: suspend () -> T,
    content: @Composable (T) -> Unit,
) {
    var retry by remember(request) { mutableIntStateOf(0) }
    key(request, retry) {
        val state by produceState<PlatformData<T>>(PlatformData.Loading) {
            value = try {
                PlatformData.Loaded(load())
            } catch (failure: SearchIncompatibleException) {
                PlatformData.Error(failure.accessDenied)
            } catch (_: IOException) {
                PlatformData.Error(false)
            }
        }
        when (val result = state) {
            PlatformData.Loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
            is PlatformData.Loaded -> content(result.data)
            is PlatformData.Error -> {
                Text(stringResource(if (result.tokenRejected) R.string.tmdb_token_rejected else R.string.tmdb_error))
                TextButton(onClick = {
                    if (result.tokenRejected) onSetup() else retry += 1
                }) {
                    Text(stringResource(if (result.tokenRejected) R.string.tmdb_settings else R.string.search_catalog_refresh))
                }
            }
        }
    }
}

private sealed interface PlatformData<out T> {
    data object Loading : PlatformData<Nothing>
    data class Loaded<T>(val data: T) : PlatformData<T>
    data class Error(val tokenRejected: Boolean) : PlatformData<Nothing>
}
