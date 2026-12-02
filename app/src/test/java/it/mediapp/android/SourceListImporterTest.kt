package it.mediapp.android

import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class SourceListImporterTest {
    @Test fun importsPlainTextInOneWriteAndPreservesDisabledSources() = runBlocking {
        val disk = mutableMapOf<String, String>()
        var writes = 0
        val library = MediappLibrary(disk::get) { key, value ->
            disk[key] = value
            writes++
        }
        library.addSource("https://existing.example/")
        library.setSourceEnabled("https://existing.example/", false)
        val before = writes
        val text = "\uFEFF# Lista\r\n https://first.example \r\nhttps://existing.example\r\n" +
            "https://first.example/\r\nhttp://unsafe.example\r\n\r\nhttps://second.example/catalog\r\n"
        val importer = SourceListImporter(client(text))

        assertEquals(SourceAddResult.Saved(SourceBatchResult(2, 2, 1, 0), isList = true), importer.addFromUrl(LIST, library))
        assertEquals(before + 1, writes)
        val restored = MediappLibrary(disk::get) { _, _ -> }.sources.value
        assertEquals(
            listOf("https://existing.example/", "https://first.example/", "https://second.example/catalog"),
            restored.map(SavedSource::url),
        )
        assertFalse(restored.first().enabled)
        assertEquals(SourceAddResult.Saved(SourceBatchResult(0, 4, 1, 0), isList = true), importer.addFromUrl(LIST, library))
        assertEquals(before + 1, writes)
    }

    @Test fun reportsCapacityAndLeavesExistingSourcesInPlace() = runBlocking {
        val library = MediappLibrary({ null }) { _, _ -> }
        repeat(MAX_SAVED_SOURCES - 1) { library.addSource("https://saved$it.example") }
        val importer = SourceListImporter(client("https://first.example\nhttps://overflow.example"))
        assertEquals(SourceAddResult.Saved(SourceBatchResult(1, 0, 0, 1), isList = true), importer.addFromUrl(LIST, library))
        assertEquals(MAX_SAVED_SOURCES, library.sources.value.size)
        assertEquals("https://first.example/", library.sources.value.last().url)
    }

    @Test fun rejectsHtmlOversizedBodiesAndInvalidAddresses() = runBlocking {
        val library = MediappLibrary({ null }) { _, _ -> error("Invalid input should not be saved") }
        val html = SourceListImporter(client("<html></html>", "text/html", url = PASTEBIN))
        assertEquals(SourceAddResult.InvalidList, html.addFromUrl(PASTEBIN, library))
        assertEquals(SourceAddResult.InvalidUrl, html.addFromUrl("http://lists.example/raw/example", library))
        assertEquals(SourceAddResult.InvalidList,
            SourceListImporter(client(" ".repeat(65_537), url = PASTEBIN)).addFromUrl(PASTEBIN, library))
        assertEquals(SourceAddResult.ListUnavailable,
            SourceListImporter(client("Denied", status = 403, url = PASTEBIN)).addFromUrl(PASTEBIN, library))
    }

    @Test fun savesPagesFeedsAndUnavailableSitesAsSingleSources() = runBlocking {
        val library = MediappLibrary({ null }) { _, _ -> }
        val single = SourceAddResult.Saved(SourceBatchResult(added = 1), isList = false)
        val html = SourceListImporter(client("<html></html>", "text/html"))
        assertEquals(single, html.addFromUrl(LIST, library))
        assertEquals(
            SourceAddResult.Saved(SourceBatchResult(duplicate = 1), isList = false),
            html.addFromUrl(LIST, library),
        )
        val feed = "https://publisher.example/catalog.json"
        assertEquals(single, SourceListImporter(client("{}", "application/feed+json", url = feed)).addFromUrl(feed, library))
        val offline = "https://offline.example/"
        assertEquals(single, SourceListImporter(client("", status = 503, url = offline)).addFromUrl(offline, library))
        assertEquals(listOf(LIST, feed, offline), library.sources.value.map(SavedSource::url))
    }

    @Test fun importsPastebinAndKeepsM3uAsASingleSource() = runBlocking {
        val library = MediappLibrary({ null }) { _, _ -> }
        val posterSite = "https://catalog.example/"
        val pastebin = SourceListImporter(client(posterSite, url = PASTEBIN))
        assertEquals(SourceAddResult.Saved(SourceBatchResult(added = 1), isList = true), pastebin.addFromUrl(PASTEBIN, library))
        val m3u = SourceListImporter(client("#EXTM3U\nhttps://media.example/video.mp4"))
        assertEquals(SourceAddResult.Saved(SourceBatchResult(added = 1), isList = false), m3u.addFromUrl(LIST, library))
        assertEquals(listOf(posterSite, LIST), library.sources.value.map(SavedSource::url))
    }

    @Test fun declinesRedirectsToAnotherOriginBeforeRequestingIt() = runBlocking {
        var requests = 0
        val redirecting = OkHttpClient.Builder().followRedirects(false)
            .addInterceptor(MediaRedirects())
            .addInterceptor { chain ->
                requests++
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(302).message("Fixture")
                    .header("Location", "https://other.example/raw/example")
                    .body("".toResponseBody()).build()
            }.build()
        val library = MediappLibrary({ null }) { _, _ -> error("Unexpected write") }
        assertEquals(SourceAddResult.ListUnavailable, SourceListImporter(redirecting).addFromUrl(PASTEBIN, library))
        assertEquals(1, requests)
    }

    @Test fun refreshesSavedListAfterRestartAndKeepsManualAndDisabledSources() = runBlocking {
        val disk = mutableMapOf<String, String>()
        val before = MediappLibrary(disk::get, disk::put)
        before.addSource("https://manual.example/")
        SourceListImporter(client(
            "https://retired.example\nhttps://kept.example\nhttps://manual.example\nhttps://removed.example", url = PASTEBIN,
        )).addFromUrl(PASTEBIN, before)
        before.setSourceEnabled("https://kept.example/", false)
        before.removeSource("https://removed.example/")
        val reopened = MediappLibrary(disk::get, disk::put)
        assertEquals(listOf(PASTEBIN), reopened.sourceLists.value)
        val next = SourceListImporter(client(
            "https://new.example\nhttps://kept.example\nhttps://removed.example", url = PASTEBIN,
        ))
        assertEquals(0, next.refreshLists(reopened))
        assertEquals(
            listOf(SavedSource("https://manual.example/"), SavedSource("https://kept.example/", false), SavedSource("https://new.example/")),
            reopened.sources.value,
        )
        val unavailable = SourceListImporter(client("", status = 503, url = PASTEBIN))
        assertEquals(1, unavailable.refreshLists(reopened))
        assertEquals(reopened.sources.value, MediappLibrary(disk::get, disk::put).sources.value)
        reopened.detachSourceList(PASTEBIN)
        assertEquals(emptyList<String>(), reopened.sourceLists.value)
        assertEquals(3, reopened.sources.value.size)
    }

    private fun client(text: String, mime: String = "text/plain", status: Int = 200, url: String = LIST): OkHttpClient =
        OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertEquals(url, request.url.toString())
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(status).message("Fixture").body(text.toResponseBody(mime.toMediaType())).build()
        }.build()

    private companion object {
        const val LIST = "https://lists.example/raw/example"
        const val PASTEBIN = "https://pastebin.com/raw/Example1"
    }
}
