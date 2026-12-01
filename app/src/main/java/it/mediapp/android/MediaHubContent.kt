package it.mediapp.android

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
