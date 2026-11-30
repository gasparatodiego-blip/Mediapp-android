package it.mediapp.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediappLibraryTest {
    private val preferences = mutableMapOf<String, String>()

    private fun openLibrary() = MediappLibrary(preferences::get) { key, value ->
        preferences[key] = value
    }

    @Test fun historyDeduplicatesAndPreservesTitleAndFavoriteAfterReload() {
        val library = openLibrary()
        val url = "https://example.com/watch"
        val newer = "https://example.com/other"
        library.record(url, "Un\ttitolo")
        library.toggleFavorite(url)
        library.record(newer, null)
        library.record("https://EXAMPLE.com/watch", null)

        assertEquals(
            listOf(LibraryEntry(url, "Untitolo", true), LibraryEntry(newer, null, false)),
            openLibrary().entries.value,
        )
    }

    @Test fun linksWithQueryOrDisallowedHostsNeverReachStorage() {
        val library = openLibrary()
        for (url in listOf("https://example.com/watch?token=test", "https://example.com/watch?",
            "https://127.0.0.1/watch", "http://example.com/watch")) {
            library.record(url, "Titolo")
            library.toggleFavorite(url)
            assertFalse(library.addSource(url))
        }
        assertTrue(preferences.isEmpty())
        assertTrue(library.entries.value.isEmpty())
    }

    @Test fun historyLimitEvictsTheOldestNonFavorite() {
        val library = openLibrary()
        val favorite = "https://example.com/favorite"
        library.toggleFavorite(favorite)
        repeat(50) { library.record("https://example.com/video/$it", null) }

        val entries = openLibrary().entries.value
        assertEquals(50, entries.size)
        assertEquals(LibraryEntry(favorite, null, true), entries.last())
        assertFalse(entries.any { it.url == "https://example.com/video/0" })
    }

    @Test fun sourceChangesSurviveReloadAndRespectTheLimit() {
        val library = openLibrary()
        repeat(25) { assertTrue(library.addSource("https://example.com/site/$it")) }
        assertFalse(library.addSource("https://example.com/overflow"))
        val loaded = openLibrary()
        assertEquals(25, loaded.sources.value.size)
        loaded.removeSource("https://example.com/site/0")
        assertFalse(loaded.addSource("https://EXAMPLE.com/site/1"))
        assertTrue(loaded.addSource("https://example.com/replacement"))
        assertEquals(SavedSource("https://example.com/replacement"), openLibrary().sources.value.last())
    }
}
