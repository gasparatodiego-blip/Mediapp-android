package it.mediapp.android

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediappLibraryTest {
    private val preferences = mutableMapOf<String, String>()

    private fun openLibrary() = MediappLibrary(preferences::get) { key, value ->
        preferences[key] = value
    }

    @Test fun updatesAnExistingQueueWithoutLosingOtherSavedEpisodes() {
        val old = "https://example.com/already-saved.mp4"
        val primary = "https://example.com/primary.mp4".toHttpUrl()
        val alternative = "https://example.com/alternative.webm".toHttpUrl()
        preferences["episode_queues_v2"] = "$old\n1\t1\t$old\tEpisodio precedente"
        val episode = CatalogEpisode(1, 1, "Nuovo episodio", primary, listOf(alternative))
        openLibrary().saveEpisodeQueue(listOf(episode))

        val reopened = openLibrary()
        assertEquals("Episodio precedente", reopened.episodeQueueFor(old).single().title)
        assertEquals(listOf(episode), reopened.episodeQueueFor(primary.toString()))
    }

    @Test fun migratesTheSingleQueueAndDoesNotRestoreItAfterRemoval() {
        val legacy = "https://example.com/legacy.mp4"
        val current = "https://example.com/current.mp4".toHttpUrl()
        preferences["episode_queue_v1"] = "$legacy\n1\t1\t$legacy\tEpisodio precedente"
        val episode = CatalogEpisode(1, 1, "Episodio corrente", current)
        val library = openLibrary()
        assertEquals("Episodio precedente", library.episodeQueueFor(legacy).single().title)
        library.saveEpisodeQueue(listOf(episode))

        val reopened = openLibrary()
        assertEquals(listOf(episode), reopened.episodeQueueFor(current.toString()))
        assertEquals("Episodio precedente", reopened.episodeQueueFor(legacy).single().title)
        reopened.saveEpisodeQueue(emptyList(), legacy)
        reopened.saveEpisodeQueue(emptyList(), current.toString())
        assertTrue(openLibrary().episodeQueueFor(legacy).isEmpty())
    }

    @Test fun anUnstorableUpdateKeepsTheExistingQueueAndRetiresItsTransitionAlias() {
        val url = "https://example.com/watch.mp4".toHttpUrl()
        val episode = CatalogEpisode(1, 1, "Prima", url)
        val temporary = CatalogEpisode(1, 2, "Seconda", "https://example.com/next.mp4?token=temporary".toHttpUrl())
        val library = openLibrary()
        library.saveEpisodeQueue(listOf(episode))
        val previous = "https://example.com/previous.mp4"
        library.saveEpisodeQueue(listOf(episode), previous)
        library.saveEpisodeQueue(listOf(episode, temporary))
        val reopened = openLibrary()
        assertEquals(listOf(episode), reopened.episodeQueueFor(url.toString()))
        assertTrue(reopened.episodeQueueFor(previous).isEmpty())
        assertTrue(preferences.values.none { "token=temporary" in it })
    }

    @Test fun anUnstorableUpdateKeepsTheTransitionUntilAReplacementQueueExists() {
        val previous = "https://example.com/previous.mp4"
        val next = CatalogEpisode(1, 2, "Seconda", "https://example.com/second.mp4".toHttpUrl())
        val temporary = CatalogEpisode(1, 3, "Terza", "https://example.com/third.mp4?fixture=temporary".toHttpUrl())
        val library = openLibrary()
        library.saveEpisodeQueue(listOf(next), previous)

        library.saveEpisodeQueue(listOf(next, temporary))

        val reopened = openLibrary()
        assertEquals(listOf(next), reopened.episodeQueueFor(previous))
        assertTrue(reopened.episodeQueueFor(next.videoUrl.toString()).isEmpty())
        assertTrue(preferences.values.none { "fixture=temporary" in it })

        reopened.saveEpisodeQueue(listOf(next))
        assertTrue(openLibrary().episodeQueueFor(previous).isEmpty())
        assertEquals(listOf(next), openLibrary().episodeQueueFor(next.videoUrl.toString()))
    }

    @Test fun historyDeduplicatesAndPreservesTitleAndFavoriteAfterReload() {
        val library = openLibrary()
        val url = "https://example.com/watch"
        val newer = "https://example.com/other"
        library.record(url, "Un\ttitolo")
        library.toggleFavorite(url)
        library.record(newer, null)
        library.record("https://EXAMPLE.com/watch", null)

        val entries = openLibrary().entries.value
        assertEquals(library.entries.value, entries)
        assertEquals(
            listOf(LibraryEntry(url, "Untitolo", favorite = true, watched = true), LibraryEntry(newer, null, watched = true)),
            entries.map { it.copy(lastViewedAtMs = 0) },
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
        repeat(51) { library.record("https://example.com/video/$it", null) }

        val entries = openLibrary().entries.value
        assertEquals(51, entries.size)
        assertEquals(LibraryEntry(favorite, null, true), entries.last())
        assertFalse(entries.any { it.url == "https://example.com/video/0" })
    }

    @Test fun savedAndFavoriteVideosOnlyEnterHistoryAfterPlayback() {
        val url = "https://example.com/watch"
        val library = openLibrary()
        library.toggleSaved(url, "Dal catalogo")
        library.toggleFavorite(url)
        val saved = openLibrary().entries.value.single()
        assertTrue(saved.saved)
        assertTrue(saved.favorite)
        assertFalse(saved.watched)
        library.record(url, null)
        library.toggleSaved(url, null)
        val played = openLibrary().entries.value.single()
        assertTrue(played.watched)
        assertTrue(played.favorite)
        assertFalse(played.saved)
        assertEquals("Dal catalogo", played.title)
    }

    @Test fun legacyItemsRetainTitlesFavoritesAndHistory() {
        val url = "https://example.com/legacy"
        preferences["entries_v1"] = "$url\t1\tVideo precedente"
        val library = openLibrary()
        assertEquals(LibraryEntry(url, "Video precedente", favorite = true, saved = true, watched = true),
            library.entries.value.single())
        library.record(url, null)
        assertTrue(openLibrary().entries.value.single().watched)
    }

    @Test fun resumeSurvivesReloadAndIsClearedWithoutRemovingHistory() {
        val url = "https://example.com/watch"
        val library = openLibrary()
        library.record(url, null)
        library.updateResume(url, "source-a", 13_000)
        val loaded = openLibrary()
        assertEquals(13_000L, loaded.entries.value.single().positionMs)
        loaded.updateResume(url, "source-b", 0)
        assertEquals(13_000L, openLibrary().entries.value.single().positionMs)
        loaded.updateResume(url, "source-a", 0)
        val completed = openLibrary().entries.value.single()
        assertEquals(0L, completed.positionMs)
        assertTrue(completed.watched)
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
