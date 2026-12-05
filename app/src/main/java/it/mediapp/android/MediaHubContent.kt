package it.mediapp.android

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal data class MediaHubContent(
    val recent: List<LibraryEntry>,
    val resume: List<LibraryEntry>,
    val saved: List<LibraryEntry>,
    val favorites: List<LibraryEntry>,
) {
    val featured: LibraryEntry?
        get() = resume.firstOrNull() ?: saved.firstOrNull() ?: favorites.firstOrNull() ?: recent.firstOrNull()
}

internal fun mediaHubContent(entries: List<LibraryEntry>): MediaHubContent {
    val recent = entries.filter(LibraryEntry::watched)
    return MediaHubContent(
        recent = recent,
        resume = recent.filter { it.positionMs > 0 },
        saved = entries.filter(LibraryEntry::saved),
        favorites = entries.filter(LibraryEntry::favorite),
    )
}

internal data class FeaturedMediaLabel(val title: String, val subtitle: String?)

internal fun featuredMediaLabel(entry: LibraryEntry): FeaturedMediaLabel {
    val host = displayHost(entry.url)
    val title = entry.title?.trim()?.takeUnless { it.isEmpty() || it.equals(host, ignoreCase = true) }
    return if (title == null) FeaturedMediaLabel(host, null)
    else FeaturedMediaLabel(title, host.takeIf(String::isNotEmpty))
}

internal fun displayHost(url: String): String = url.toHttpUrlOrNull()?.host.orEmpty()
