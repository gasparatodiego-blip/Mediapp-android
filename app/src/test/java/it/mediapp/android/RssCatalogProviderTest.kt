package it.mediapp.android

import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RssCatalogProviderTest {
    private val source = SavedSource("https://publisher.example/")

    @Test fun discoversTheSameOriginFeedAndDistinguishesPosterAndVideoEnclosures() = runBlocking {
        val requests = mutableListOf<String>()
        val client = fixture(requests) { path ->
            if (path == "/") """<head>
                <link rel="alternate" type="application/rss+xml" href="https://elsewhere.example/feed.xml">
                <link rel="alternate" type="application/rss+xml" href="/episodes">
                </head>""" to "text/html"
            else """<rss version="2.0"><channel>
                <item><title>Puntata 1</title><link>/puntate/1</link>
                    <enclosure type="image/jpeg" url="https://images.example/copertina.jpg"/></item>
                <item><title>Puntata 2</title><link>/puntate/2</link>
                    <enclosure type="video/mp4" url="/video.mp4"/></item>
                <item><title>Puntata 3</title><link>/puntate/3</link>
                    <enclosure type="video/webm; codecs=vp8" url="/video.webm"/></item>
                <item><title>Fuori sito</title><link>https://elsewhere.example/episode</link></item>
                </channel></rss>""" to "application/rss+xml"
        }
        val coordinator = SearchCoordinator(publicSearchProviders(client))
        val report = coordinator.browse(source)

        assertEquals(listOf("https://publisher.example/", "https://publisher.example/episodes"), requests)
        assertEquals(SearchSourceStatus.Found, report.sources.single().status)
        assertEquals(listOf("Puntata 1", "Puntata 2", "Puntata 3"), report.results.map(SearchResult::title))
        val (page, video, webm) = report.results
        assertTrue(page.webPage)
        assertFalse(page.directVideo)
        assertEquals("https://images.example/copertina.jpg", page.posterUrl.toString())
        assertEquals("https://publisher.example/puntate/1", page.pageUrl.toString())
        assertFalse(video.webPage)
        assertTrue(video.directVideo)
        assertEquals("https://publisher.example/video.mp4", video.pageUrl.toString())
        assertTrue(webm.directVideo)
        assertEquals("https://publisher.example/video.webm", webm.pageUrl.toString())
        assertEquals(listOf(video), coordinator.search("puntata 2", listOf(source)).results)
    }

    @Test fun leavesAnUnrelatedWebsiteUnsupported() = runBlocking {
        val requests = mutableListOf<String>()
        val client = fixture(requests) { "<html><head><title>Pagina</title></head></html>" to "text/html" }
        val report = SearchCoordinator(publicSearchProviders(client)).browse(source)

        assertEquals(listOf(source.url), requests)
        assertEquals(SearchSourceStatus.Unsupported, report.sources.single().status)
        assertTrue(report.results.isEmpty())
    }

    @Test fun reportsAnExternalFeedAndReadsItOnlyWhenConfiguredSeparately() = runBlocking {
        val requests = mutableListOf<String>()
        val feed = "https://catalog.example/feed/"
        val client = fixture(requests) { path ->
            if (path == "/") """<head>
                <link rel="alternate" type="application/rss+xml" href="$feed">
                </head>""" to "text/html"
            else """<rss version="2.0"><channel>
                <item><title>Film di prova</title><link>/video/1</link></item>
                </channel></rss>""" to "application/rss+xml"
        }
        val coordinator = SearchCoordinator(publicSearchProviders(client))
        val original = coordinator.browse(source)
        assertEquals(SearchSourceStatus.ExternalFeed, original.sources.single().status)
        assertEquals(feed, original.sources.single().externalFeed.toString())
        assertTrue(original.results.isEmpty())
        assertEquals(listOf(source.url), requests)

        val catalog = coordinator.browse(SavedSource(feed))
        assertEquals(SearchSourceStatus.Found, catalog.sources.single().status)
        assertEquals(listOf("https://catalog.example/video/1"), catalog.results.map { it.pageUrl.toString() })
        assertEquals(listOf(source.url, feed), requests)
    }

    @Test fun rejectsFeedsWithDoctypeWithoutRequestingAnExternalResource() = runBlocking {
        val requests = mutableListOf<String>()
        val client = fixture(requests) {
            """<!DOCTYPE rss SYSTEM "https://elsewhere.example/external.dtd"><rss><channel/></rss>""" to "application/rss+xml"
        }
        val report = SearchCoordinator(publicSearchProviders(client)).browse(source)

        assertEquals(listOf(source.url), requests)
        assertEquals(SearchSourceStatus.Incompatible, report.sources.single().status)
        assertTrue(report.results.isEmpty())
    }

    private fun fixture(requests: MutableList<String>, respond: (String) -> Pair<String, String>): OkHttpClient =
        OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests.add(request.url.toString())
            val (text, mime) = respond(request.url.encodedPath)
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("Fixture")
                .body(text.toResponseBody(mime.toMediaType())).build()
        }.build()
}
