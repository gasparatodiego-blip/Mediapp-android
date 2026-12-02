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

    @Test fun followsPublicHomepageRedirectAndKeepsTheSavedSource() = runBlocking {
        val requests = mutableListOf<String>()
        val client = OkHttpClient.Builder().followRedirects(false)
            .addInterceptor(MediaRedirects())
            .addInterceptor { chain ->
                val request = chain.request()
                requests += request.url.toString()
                val response = Response.Builder().request(request).protocol(Protocol.HTTP_1_1).message("Fixture")
                when (request.url.toString()) {
                    source.url -> response.code(301).header("Location", "https://new.example/")
                        .body("".toResponseBody()).build()
                    "https://new.example/" -> response.code(200).body(
                        """<head><link rel="alternate" type="application/rss+xml" href="/feed/"></head>"""
                            .toResponseBody("text/html".toMediaType()),
                    ).build()
                    "https://new.example/feed/" -> response.code(200).body(
                        """<rss><channel><item><title>Film</title><link>/film</link>
                            <description><![CDATA[<img src="/poster.jpg">]]></description>
                            </item></channel></rss>""".toResponseBody("application/rss+xml".toMediaType()),
                    ).build()
                    else -> error("Richiesta inattesa")
                }
            }.build()
        val report = SearchCoordinator(publicSearchProviders(client)).browse(source)
        assertEquals(SearchSourceReport(source, SearchSourceStatus.Found, 1), report.sources.single())
        assertEquals("https://new.example/film", report.results.single().pageUrl.toString())
        assertEquals("https://new.example/poster.jpg", report.results.single().posterUrl.toString())
        assertEquals(listOf(source.url, "https://new.example/", "https://new.example/feed/"), requests)
    }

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
                <item><title>Fuori sito</title><link>https://elsewhere.example/episode</link></item>
                </channel></rss>""" to "application/rss+xml"
        }
        val coordinator = SearchCoordinator(publicSearchProviders(client))
        val report = coordinator.browse(source)

        assertEquals(listOf("https://publisher.example/", "https://publisher.example/episodes"), requests)
        assertEquals(SearchSourceStatus.Found, report.sources.single().status)
        assertEquals(listOf("Puntata 1", "Puntata 2"), report.results.map(SearchResult::title))
        val (page, video) = report.results
        assertTrue(page.webPage)
        assertFalse(page.directVideo)
        assertEquals("https://images.example/copertina.jpg", page.posterUrl.toString())
        assertEquals("https://publisher.example/puntate/1", page.pageUrl.toString())
        assertFalse(video.webPage)
        assertTrue(video.directVideo)
        assertEquals("https://publisher.example/video.mp4", video.pageUrl.toString())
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

    @Test fun attributesTheDeclaredExternalFeedAndItsPostersToTheSavedWebsite() = runBlocking {
        val requests = mutableListOf<String>()
        val feed = "https://catalog.example/feed/"
        val client = fixture(requests) { path ->
            if (path == "/") """<head>
                <link rel="alternate" type="application/rss+xml" href="$feed">
                </head>""" to "text/html"
            else """<rss version="2.0" xmlns:content="http://purl.org/rss/1.0/modules/content/"><channel>
                <item><title>Film di prova</title><link>/video/1</link>
                  <description><![CDATA[<img src="/tracking.gif" width="1"><img src="/poster.jpg"> Trama]]></description>
                </item>
                <item><title>Secondo film</title><link>/video/2</link>
                  <content:encoded><![CDATA[<img src="https://images.example/second.jpg">]]></content:encoded>
                </item>
                <item><title>Pagina di terzi</title><link>https://unrelated.example/video</link></item>
                </channel></rss>""" to "application/rss+xml"
        }
        val coordinator = SearchCoordinator(publicSearchProviders(client))
        val original = coordinator.browse(source)
        assertEquals(SearchSourceReport(source, SearchSourceStatus.Found, 2), original.sources.single())
        assertEquals(listOf("https://catalog.example/video/1", "https://catalog.example/video/2"),
            original.results.map { it.pageUrl.toString() })
        assertEquals(listOf("https://catalog.example/poster.jpg", "https://images.example/second.jpg"),
            original.results.map { it.posterUrl.toString() })
        assertEquals("Trama", original.results.first().description)
        assertEquals(listOf(source.url, feed), requests)
    }

    @Test fun rejectsAnExternalFeedThatRedirectsOutsideItsDeclaredOrigin() = runBlocking {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val response = Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("Fixture")
            if (request.url.host == "publisher.example") {
                response.body("""<head><link rel="alternate" type="application/rss+xml"
                    href="https://catalog.example/feed/"></head>""".toResponseBody("text/html".toMediaType())).build()
            } else {
                assertEquals(request.url, request.tag(FixedRedirectOrigin::class.java)?.url)
                response.request(request.newBuilder().url("https://elsewhere.example/feed/").build())
                    .body("<rss><channel/></rss>".toResponseBody("application/rss+xml".toMediaType())).build()
            }
        }.build()
        val report = SearchCoordinator(publicSearchProviders(client)).browse(source)
        assertEquals(SearchSourceStatus.ExternalFeed, report.sources.single().status)
        assertTrue(report.results.isEmpty())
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
