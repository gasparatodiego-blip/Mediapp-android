package it.mediapp.android

import java.io.IOException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

internal data class SourcePlatformMatch(
    val kind: TmdbKind,
    val platforms: Set<StreamingPlatform>,
)

internal data class PlatformScan(
    val matches: Map<SearchResult, SourcePlatformMatch> = emptyMap(),
    val incomplete: Boolean = false,
    val tokenRejected: Boolean = false,
    val loading: Boolean = true,
)

internal suspend fun TmdbCatalog.classifySourceTitles(
    titles: List<SearchResult>,
    savedMatches: Map<SearchResult, TmdbIdentity>,
    token: String,
    onProgress: (PlatformScan) -> Unit = {},
): PlatformScan = coroutineScope {
    val groups = titles.groupBy { title ->
        val identity = savedMatches[title]
        identity to if (identity == null) tmdbLookup(title) else null
    }
    var scan = PlatformScan()
    for (batch in groups.entries.chunked(4)) {
        val checked = try {
            coroutineScope {
                batch.map { (key, sourceTitles) -> async {
                    try {
                        val (saved, lookup) = key
                        val identity = saved ?: lookup?.let { it.uniqueMatch(find(it, token))?.identity }
                        val match = identity?.let {
                            SourcePlatformMatch(it.kind, subscriptionPlatforms(it, token))
                        }
                        match?.let { sourceTitles.associateWith { match } } to false
                    } catch (failure: IOException) {
                        if (failure is SearchIncompatibleException && failure.accessDenied) throw failure
                        null to true
                    }
                } }.awaitAll()
            }
        } catch (_: SearchIncompatibleException) {
            return@coroutineScope scan.copy(tokenRejected = true, loading = false)
        }
        scan = scan.copy(
            matches = scan.matches + checked.flatMap { it.first.orEmpty().entries }.associate { it.toPair() },
            incomplete = scan.incomplete || checked.any { it.second },
        )
        onProgress(scan)
    }
    scan.copy(loading = false)
}
