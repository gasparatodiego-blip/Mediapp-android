package it.mediapp.android

import org.junit.Assert.assertEquals
import org.junit.Test

class MediaHubContentTest {
    @Test fun highlightsTheHumanTitleWithoutRepeatingUntitledHosts() {
        val host = "interactive-examples.mdn.mozilla.net"
        val url = "https://$host/media/flower.mp4"
        assertEquals(FeaturedMediaLabel(host, null), featuredMediaLabel(LibraryEntry(url, null)))
        assertEquals(FeaturedMediaLabel(host, null), featuredMediaLabel(LibraryEntry(url, host.uppercase())))
        assertEquals(FeaturedMediaLabel("Flower", host), featuredMediaLabel(LibraryEntry(url, "Flower")))
    }

    @Test fun onlyWatchedEntriesAppearInHistoryAndResumeShelves() {
        val saved = LibraryEntry("https://example.com/saved", "Saved", saved = true)
        val finished = LibraryEntry("https://example.com/finished", "Finished", watched = true)
        val inProgress = LibraryEntry(
            "https://example.com/progress", "In progress", watched = true, positionMs = 30_000,
        )
        val content = mediaHubContent(listOf(saved, finished, inProgress))

        assertEquals(listOf(finished, inProgress), content.recent)
        assertEquals(listOf(inProgress), content.resume)
        assertEquals(listOf(saved), content.saved)
        assertEquals(inProgress, content.featured)
    }
}

class MediaHubStorageTest {
    @Test fun existingLibraryAndSourceRecordsSurviveTheUpgrade() {
        val url = "https://example.com/video"
        val storage = mutableMapOf(
            "entries_v2" to "$url\t1\t1\t1\tsource\t12000\tVideo",
            "sources_v1" to url,
        )
        fun store() = MediappLibrary(storage::get, { key, value -> storage[key] = value })
        val library = store()
        assertEquals(SavedSource(url), library.sources.value.single())
        assertEquals(12_000L, library.entry(url)?.positionMs)
        library.setSourceEnabled(url, false)
        library.record(url, "Video")
        val restored = store()
        assertEquals(SavedSource(url, enabled = false), restored.sources.value.single())
        assertEquals(12_000L, restored.entry(url)?.positionMs)
        assertEquals(true, restored.entry(url)?.let { it.saved && it.favorite && it.watched })
        assertEquals(url, storage["sources_v1"])
    }

    @Test fun savesSourceAvailabilityAndPlaybackMetadataAcrossRestart() {
        val storage = mutableMapOf<String, String>()
        fun store() = MediappLibrary(storage::get, { key, value -> storage[key] = value })
        val url = "https://example.com/video"
        val library = store()
        library.addSource(url)
        library.setSourceEnabled(url, false)
        library.record(url, "Video", "source")
        library.updateResume(url, "source", 10_000, 40_000)

        val restored = store()
        assertEquals(false, restored.sources.value.single().enabled)
        val entry = requireNotNull(restored.entry(url))
        assertEquals(40_000L, entry.durationMs)
        org.junit.Assert.assertTrue(entry.lastViewedAtMs > 0)

        restored.updateResume(url, "source", 0)
        assertEquals(0L, restored.entry(url)?.positionMs)
    }
}
