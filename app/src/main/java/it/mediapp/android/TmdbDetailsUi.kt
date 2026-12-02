package it.mediapp.android

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.io.IOException
import java.text.NumberFormat

@Composable
internal fun TmdbTokenDialog(
    session: CatalogMetadataSession,
    onOpenWebPage: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var value by remember { mutableStateOf("") }
    var error by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.tmdb_settings)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.tmdb_token_help))
                if (session.token != null) Text(stringResource(R.string.tmdb_token_saved))
                OutlinedTextField(
                    value = value, onValueChange = { value = it.take(3000); error = false },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.tmdb_token)) },
                    singleLine = true, isError = error,
                    visualTransformation = PasswordVisualTransformation(),
                )
                if (error) Text(
                    stringResource(R.string.tmdb_token_invalid),
                    color = MaterialTheme.colorScheme.error,
                )
                TextButton(onClick = {
                    onDismiss()
                    onOpenWebPage("https://www.themoviedb.org/settings/api")
                }) {
                    Text(stringResource(R.string.tmdb_token_get))
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                if (session.saveToken(value)) onDismiss() else error = true
            }, enabled = value.isNotBlank()) { Text(stringResource(R.string.tmdb_save)) }
        },
        dismissButton = {
            if (session.token != null) {
                TextButton(onClick = { session.clearToken(); onDismiss() }) {
                    Text(stringResource(R.string.tmdb_token_remove))
                }
            } else {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
            }
        },
    )
}

@Composable
internal fun TmdbDetailsPanel(
    result: SearchResult,
    session: CatalogMetadataSession,
    onOpenWebPage: (String) -> Unit,
) {
    var setup by remember { mutableStateOf(false) }
    val token = session.token
    if (setup) TmdbTokenDialog(session, onOpenWebPage) { setup = false }
    if (token == null) {
        TextButton(onClick = { setup = true }) { Text(stringResource(R.string.tmdb_settings)) }
        return
    }

    val original = remember(result) { tmdbLookup(result) }
    var lookup by remember(result) { mutableStateOf(original) }
    var query by remember(result) { mutableStateOf(original.title) }
    var identity by remember(result) { mutableStateOf(session.matchFor(result)) }
    var choose by remember(result) { mutableStateOf(false) }
    var candidates by remember(result) { mutableStateOf<List<TmdbCandidate>>(emptyList()) }
    var details by remember(result, token) { mutableStateOf<TmdbDetails?>(null) }
    var loading by remember(result, token) { mutableStateOf(true) }
    var error by remember(result, token) { mutableStateOf<Int?>(null) }
    var retry by remember(result, token) { mutableStateOf(0) }

    LaunchedEffect(token, lookup, identity, choose, retry) {
        loading = true
        error = null
        details = null
        candidates = emptyList()
        try {
            val selected = identity ?: session.tmdb.find(lookup, token).let { matches ->
                candidates = matches
                if (choose) null else lookup.uniqueMatch(matches)?.identity
            }
            if (selected != null) details = session.tmdb.details(selected, token)
        } catch (failure: SearchIncompatibleException) {
            error = if (failure.accessDenied) R.string.tmdb_token_rejected else R.string.tmdb_error
        } catch (_: IOException) {
            error = R.string.tmdb_error
        } finally {
            loading = false
        }
    }

    when {
        loading -> {
            Text(stringResource(R.string.tmdb_loading))
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        error != null -> {
            Text(stringResource(requireNotNull(error)), color = MaterialTheme.colorScheme.error)
            TextButton(onClick = { retry++ }) { Text(stringResource(R.string.search_catalog_refresh)) }
            TextButton(onClick = { setup = true }) { Text(stringResource(R.string.tmdb_settings)) }
            if (identity != null) TextButton(onClick = { identity = null; choose = true }) {
                Text(stringResource(R.string.tmdb_change_match))
            }
        }
        details != null -> {
            TmdbInformation(requireNotNull(details), session, onOpenWebPage)
            TextButton(onClick = {
                details = null
                identity = null
                choose = true
            }) { Text(stringResource(R.string.tmdb_change_match)) }
        }
        else -> {
            Text(stringResource(if (candidates.isEmpty()) R.string.tmdb_no_match else R.string.tmdb_choose_match))
            OutlinedTextField(
                value = query, onValueChange = { query = it.take(160) }, singleLine = true,
                label = { Text(stringResource(R.string.tmdb_title_query)) }, modifier = Modifier.fillMaxWidth(),
            )
            TextButton(onClick = {
                lookup = TmdbLookup(query.trim(), null, null)
                choose = true
                retry++
            }, enabled = query.isNotBlank()) { Text(stringResource(R.string.search_submit)) }
            candidates.forEach { candidate ->
                TextButton(onClick = {
                    session.saveMatch(result, candidate.identity)
                    identity = candidate.identity
                }, modifier = Modifier.fillMaxWidth()) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        candidate.poster?.let {
                            CatalogPoster(session.artworkClient, it, Modifier.width(38.dp).height(52.dp), ContentScale.Crop)
                        }
                        Column {
                            Text(candidate.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(listOfNotNull(
                                stringResource(if (candidate.identity.kind == TmdbKind.Movie) R.string.tmdb_movie else R.string.tmdb_series),
                                candidate.year?.toString(),
                            ).joinToString(" · "), style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun TmdbInformation(
    data: TmdbDetails,
    session: CatalogMetadataSession,
    onOpenWebPage: (String) -> Unit,
) {
    data.backdrop?.let {
        CatalogPoster(session.artworkClient, it, Modifier.fillMaxWidth().height(116.dp), ContentScale.Crop)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        data.poster?.let {
            CatalogPoster(session.artworkClient, it, Modifier.width(70.dp).height(104.dp), ContentScale.Crop)
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(data.title, style = MaterialTheme.typography.titleMedium)
            val facts = listOfNotNull(
                data.year?.toString(),
                data.runtimeMinutes?.let { stringResource(R.string.tmdb_runtime, it) },
                data.genres.takeIf(List<String>::isNotEmpty)?.joinToString(", "),
            )
            if (facts.isNotEmpty()) Text(facts.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
            val votes = data.voteCount
            val score = data.score
            if (votes != null && score != null) {
                val formatted = NumberFormat.getNumberInstance().apply { maximumFractionDigits = 1 }.format(score)
                Text(stringResource(R.string.tmdb_score, formatted, votes), style = MaterialTheme.typography.labelMedium)
            }
        }
    }
    data.overview?.let { Text(it) }
    if (data.cast.isNotEmpty()) {
        Text(stringResource(R.string.tmdb_cast), style = MaterialTheme.typography.titleSmall)
        Text(data.cast.joinToString("\n") { listOfNotNull(it.name, it.character).joinToString(" · ") })
    }
    if (data.trailers.isNotEmpty()) {
        Text(stringResource(R.string.tmdb_trailers), style = MaterialTheme.typography.titleSmall)
        data.trailers.forEach { trailer ->
            TextButton(onClick = { onOpenWebPage(trailer.url.toString()) }) { Text(trailer.name, maxLines = 2) }
        }
    }
    if (data.providersByOffer.isNotEmpty()) {
        Text(stringResource(R.string.tmdb_where_italy), style = MaterialTheme.typography.titleSmall)
        data.providersByOffer.forEach { (key, names) ->
            val label = when (key) {
                "free" -> R.string.tmdb_offer_free
                "ads" -> R.string.tmdb_offer_ads
                "rent" -> R.string.tmdb_offer_rent
                "buy" -> R.string.tmdb_offer_buy
                else -> R.string.tmdb_offer_subscription
            }
            Text(stringResource(R.string.tmdb_offer, stringResource(label), names.joinToString(", ")))
        }
        Text(stringResource(R.string.tmdb_justwatch_credit), style = MaterialTheme.typography.bodySmall)
        data.providersLink?.let { url ->
            TextButton(onClick = { onOpenWebPage(url.toString()) }) { Text(stringResource(R.string.tmdb_provider_link)) }
        }
    }
    if (data.reviews.isNotEmpty()) {
        Text(stringResource(R.string.tmdb_reviews), style = MaterialTheme.typography.titleSmall)
        data.reviews.forEach { review ->
            Text(review.author, style = MaterialTheme.typography.labelMedium)
            Text(review.text, maxLines = 8, overflow = TextOverflow.Ellipsis)
        }
    }
    TextButton(onClick = { onOpenWebPage(data.page.toString()) }) {
        Image(
            painterResource(R.drawable.tmdb_approved_logo),
            contentDescription = stringResource(R.string.tmdb_open_page),
            modifier = Modifier.width(132.dp),
        )
    }
    Text(stringResource(R.string.tmdb_notice), style = MaterialTheme.typography.bodySmall)
}

@Composable
internal fun PersonalReviewPanel(result: SearchResult, session: CatalogMetadataSession) {
    var saved by remember(result) { mutableStateOf(session.reviewFor(result)) }
    var rating by remember(result) { mutableStateOf(saved.rating) }
    var note by remember(result) { mutableStateOf(saved.text) }
    Text(stringResource(R.string.personal_review), style = MaterialTheme.typography.titleSmall)
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        (1..5).forEach { score ->
            FilterChip(selected = rating == score, onClick = { rating = if (rating == score) 0 else score },
                label = { Text(score.toString()) })
        }
    }
    OutlinedTextField(
        value = note, onValueChange = { note = it.take(500) }, modifier = Modifier.fillMaxWidth(),
        label = { Text(stringResource(R.string.personal_review_note)) }, maxLines = 3,
    )
    val draft = PersonalTitleReview(rating, note.trim())
    TextButton(onClick = {
        session.saveReview(result, draft)
        saved = draft
    }, enabled = draft != saved) { Text(stringResource(R.string.tmdb_save)) }
}
