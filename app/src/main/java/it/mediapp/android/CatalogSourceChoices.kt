package it.mediapp.android

internal data class CatalogSourceChoice(val title: SearchResult, val source: SavedSource?)

internal fun catalogSourceChoices(
    selected: SearchResult,
    titlesBySource: Map<SavedSource, List<SearchResult>>,
    savedMatch: (SearchResult) -> TmdbIdentity?,
): List<CatalogSourceChoice> {
    val selectedSource = titlesBySource.entries.firstOrNull { (_, titles) ->
        titles.any { it.pageUrl == selected.pageUrl }
    }?.key
    val original = CatalogSourceChoice(selected, selectedSource)
    if (selected.episodes.isNotEmpty()) return listOf(original)

    val selectedIdentity = savedMatch(selected)
    val alternatives = titlesBySource.flatMap { (source, titles) ->
        titles.filter { candidate ->
            if (candidate.pageUrl == selected.pageUrl || candidate.episodes.isNotEmpty()) return@filter false
            val candidateIdentity = savedMatch(candidate)
            if (selectedIdentity != null && candidateIdentity != null) {
                selectedIdentity.kind == TmdbKind.Movie && selectedIdentity == candidateIdentity
            } else {
                selected.year != null && selected.year == candidate.year &&
                    selected.title.trim().equals(candidate.title.trim(), ignoreCase = true)
            }
        }.map { CatalogSourceChoice(it, source) }
    }.distinctBy { it.title.pageUrl }
    return listOf(original) + alternatives
}
