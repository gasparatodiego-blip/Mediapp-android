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

        assertEquals(SourceImportResult.Imported(SourceBatchResult(2, 2, 1, 0)), importer.importList(LIST, library))
        assertEquals(before + 1, writes)
        val restored = MediappLibrary(disk::get) { _, _ -> }.sources.value
        assertEquals(
            listOf("https://existing.example/", "https://first.example/", "https://second.example/catalog"),
            restored.map(SavedSource::url),
        )
        assertFalse(restored.first().enabled)
        assertEquals(SourceImportResult.Imported(SourceBatchResult(0, 4, 1, 0)), importer.importList(LIST, library))
        assertEquals(before + 1, writes)
    }

    @Test fun reportsCapacityAndLeavesExistingSourcesInPlace() = runBlocking {
        val library = MediappLibrary({ null }) { _, _ -> }
        repeat(MAX_SAVED_SOURCES - 1) { library.addSource("https://saved$it.example") }
        val importer = SourceListImporter(client("https://first.example\nhttps://overflow.example"))
        assertEquals(SourceImportResult.Imported(SourceBatchResult(1, 0, 0, 1)), importer.importList(LIST, library))
        assertEquals(MAX_SAVED_SOURCES, library.sources.value.size)
        assertEquals("https://first.example/", library.sources.value.last().url)
    }

    @Test fun rejectsHtmlOversizedBodiesAndInvalidAddresses() = runBlocking {
        val library = MediappLibrary({ null }) { _, _ -> error("Invalid input should not be saved") }
        val html = SourceListImporter(client("<html></html>", "text/html"))
        assertEquals(SourceImportResult.InvalidList, html.importList(LIST, library))
        assertEquals(SourceImportResult.InvalidUrl, html.importList("http://lists.example/raw/example", library))
        assertEquals(SourceImportResult.InvalidList,
            SourceListImporter(client(" ".repeat(65_537))).importList(LIST, library))
        assertEquals(SourceImportResult.Unavailable,
            SourceListImporter(client("Denied", status = 403)).importList(LIST, library))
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
        assertEquals(SourceImportResult.Unavailable, SourceListImporter(redirecting).importList(LIST, library))
        assertEquals(1, requests)
    }

    private fun client(text: String, mime: String = "text/plain", status: Int = 200): OkHttpClient =
        OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertEquals(LIST, request.url.toString())
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(status).message("Fixture").body(text.toResponseBody(mime.toMediaType())).build()
        }.build()

    private companion object {
        const val LIST = "https://lists.example/raw/example"
    }
}
