package it.mediapp.android

import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import okhttp3.Call
import okhttp3.EventListener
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

    @Test fun prefersADiscoveredVideoFeedAndKeepsArticlesWhenItFails() = runBlocking {
        for (videoFeedAvailable in listOf(true, false)) {
            val requests = mutableListOf<String>()
            val client = fixture(requests) { path ->
                when (path) {
                    "/" -> """<head>
                        <link rel="alternate" type="application/rss+xml" href="/articles">
                        <link rel="alternate" type="application/feed+json" href="/videos">
                        </head>""" to "text/html"
                    "/articles" -> """<rss><channel><item><title>Articolo</title><link>/documento</link></item></channel></rss>""" to "application/rss+xml"
                    else -> {
                        if (!videoFeedAvailable) throw IOException("Fixture video feed unavailable")
                        """{"version":"https://jsonfeed.org/version/1.1","items":[
                            {"title":"Film","attachments":[{"url":"https://publisher.example/film.mp4","mime_type":"video/mp4"}]}
                            ]}""" to "application/feed+json"
                    }
                }
            }
            val coordinator = SearchCoordinator(publicSearchProviders(client))

            val report = coordinator.browse(source)

            assertEquals(listOf(source.url, "https://publisher.example/articles", "https://publisher.example/videos"), requests)
            assertEquals(SearchSourceStatus.Found, report.sources.single().status)
            assertEquals(if (videoFeedAvailable) "Film" else "Articolo", report.results.single().title)
            assertEquals(videoFeedAvailable, report.results.single().directVideo)
        }
    }

    @Test fun keepsVideoFromTheSecondFeedWhenItsContinuationStalls() = runBlocking {
        val requests = mutableListOf<String>()
        val release = CountDownLatch(1)
        val client = fixture(requests) { path ->
            when (path) {
                "/" -> """<head>
                    <link rel="alternate" type="application/rss+xml" href="/articles">
                    <link rel="alternate" type="application/feed+json" href="/videos">
                    </head>""" to "text/html"
                "/articles" -> """<rss><channel><item><title>Articolo</title><link>/documento</link></item></channel></rss>""" to "application/rss+xml"
                "/videos" -> """{"version":"https://jsonfeed.org/version/1.1","next_url":"/next","items":[
                    {"title":"Film","attachments":[{"url":"https://publisher.example/film.mp4","mime_type":"video/mp4"}]}
                    ]}""" to "application/feed+json"
                else -> {
                    release.await(25, TimeUnit.SECONDS)
                    throw IOException("Fixture continuation cancelled")
                }
            }
        }
        val report = try {
            SearchCoordinator(publicSearchProviders(client)).browse(source)
        } finally {
            release.countDown()
        }

        assertEquals(listOf(source.url, "https://publisher.example/articles", "https://publisher.example/videos", "https://publisher.example/next"), requests)
        assertEquals("Film", report.results.single().title)
        assertTrue(report.results.single().directVideo)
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

    @Test fun discoversAtomVideoEnclosuresAndSameOriginPages() = runBlocking {
        val requests = mutableListOf<String>()
        val client = fixture(requests) { path ->
            if (path == "/") """<head>
                <link rel="alternate" type="application/atom+xml" href="/videos.atom">
                </head>""" to "text/html"
            else """<a:feed xmlns:a="http://www.w3.org/2005/Atom" xml:base="/catalog/">
                <a:entry xml:base="season-1/">
                    <a:title>Primo episodio</a:title>
                    <a:link rel="http://www.iana.org/assignments/relation/enclosure" type="video/webm; codecs=vp8" href="first.webm"/>
                    <a:link rel="alternate" href="detail"/>
                </a:entry>
                <a:entry><a:title>Secondo episodio</a:title><a:link href="episode-2"/></a:entry>
                <a:entry><a:title>Pagina esterna</a:title><a:link href="https://elsewhere.example/watch"/></a:entry>
                <a:entry><a:title>Video non sicuro</a:title>
                    <a:link rel="enclosure" type="video/mp4" href="http://publisher.example/video.mp4"/>
                </a:entry>
                <a:entry xml:base="http://publisher.example/media/">
                    <a:title>Terzo episodio</a:title>
                    <a:link rel="enclosure" type="video/mp4" href="blocked.mp4"/>
                    <a:link rel="enclosure" type="video/mp4" href="https://publisher.example/third.mp4"/>
                </a:entry>
                </a:feed>""" to "application/atom+xml"
        }
        val coordinator = SearchCoordinator(publicSearchProviders(client))
        val feed = SavedSource("https://publisher.example/videos.atom")
        val report = coordinator.browse(source)

        assertEquals(listOf(source.url, feed.url), requests)
        assertTrue(coordinator.canBrowse(feed))
        assertEquals(SearchSourceStatus.Found, report.sources.single().status)
        assertEquals(listOf("Primo episodio", "Terzo episodio", "Secondo episodio"), report.results.map(SearchResult::title))
        assertTrue(report.results[0].directVideo)
        assertEquals("https://publisher.example/catalog/season-1/first.webm", report.results[0].pageUrl.toString())
        assertTrue(report.results[2].webPage)
        assertEquals("https://publisher.example/catalog/episode-2", report.results[2].pageUrl.toString())
        assertEquals("https://publisher.example/third.mp4", report.results[1].pageUrl.toString())
        assertEquals(listOf(report.results[0]), coordinator.search("Primo", listOf(feed)).results)
    }

    @Test fun discoversDefaultNamespaceAtomFromAnExtensionlessSource() = runBlocking {
        val page = SavedSource("https://publisher.example/atom-demo")
        val requests = mutableListOf<String>()
        val client = fixture(requests) { path ->
            if (path == "/atom-demo") """<head><link rel="alternate" type="application/atom+xml" href="/episodes.atom"></head>""" to "text/html"
            else """<feed xmlns="http://www.w3.org/2005/Atom">
                <entry><title>Video Atom di collaudo</title><link rel="enclosure" type="video/mp4" href="/fixture.mp4"/></entry>
                <entry><title>Episodio sul sito</title><link href="/episodes/42"/></entry>
                </feed>""" to "application/atom+xml"
        }

        val report = SearchCoordinator(publicSearchProviders(client)).browse(page)

        assertEquals(listOf(page.url, "https://publisher.example/episodes.atom"), requests)
        assertEquals(SearchSourceStatus.Found, report.sources.single().status)
        assertEquals(listOf("/fixture.mp4", "/episodes/42"), report.results.map { it.pageUrl.encodedPath })
    }

    @Test fun exposesDistinctVideoEnclosuresFromTheSameAtomEntry() = runBlocking {
        val requests = mutableListOf<String>()
        val client = fixture(requests) {
            """<feed xmlns="http://www.w3.org/2005/Atom">
                <entry><title>Due clip</title><link href="/articolo"/>
                    <link rel="enclosure" type="video/mp4" href="/prima.mp4" title="Introduzione"/>
                    <link rel="enclosure" type="video/mp4" href="/prima.mp4"/>
                    <link rel="enclosure" type="audio/mp4" href="/audio.m4a"/>
                    <link rel="enclosure" type="video/webm" href="/seconda.webm"/>
                    <link rel="enclosure" type="video/mp4" href="http://publisher.example/plain.mp4"/>
                </entry>
                </feed>""" to "application/atom+xml"
        }
        val coordinator = SearchCoordinator(publicSearchProviders(client))

        val report = coordinator.browse(source)

        assertEquals(listOf("/prima.mp4", "/seconda.webm"), report.results.map { it.pageUrl.encodedPath })
        assertEquals(listOf("Due clip · Introduzione", "Due clip · seconda.webm"), report.results.map(SearchResult::title))
        assertTrue(report.results.all(SearchResult::directVideo))
        assertEquals(report.results, coordinator.search("Due clip", listOf(source)).results)
    }

    @Test fun distinguishesIdenticalFileNamesEvenWithALongAtomEntryTitle() = runBlocking {
        val client = fixture(mutableListOf()) {
            """<feed xmlns="http://www.w3.org/2005/Atom">
                <entry><title>${"Titolo esteso ".repeat(12)}</title>
                    <link rel="enclosure" type="video/mp4" href="/preview/clip.mp4"/>
                    <link rel="enclosure" type="video/mp4" href="/full/clip.mp4"/>
                </entry>
                </feed>""" to "application/atom+xml"
        }

        val titles = SearchCoordinator(publicSearchProviders(client)).browse(source).results.map(SearchResult::title)

        assertTrue(titles[0].endsWith("clip.mp4 (1)"))
        assertTrue(titles[1].endsWith("clip.mp4 (2)"))
    }

    @Test fun exposesAtomEnclosuresBeyondTheCatalogLimitOnAnotherPage() = runBlocking {
        val feed = SavedSource("https://publisher.example/catalog/videos.atom")
        val requests = mutableListOf<String>()
        val client = fixture(requests) {
            val page = if (requests.last() == feed.url) buildString {
                append("""<feed xmlns="http://www.w3.org/2005/Atom"><link rel="next" href="?page=2"/>""")
                for (article in 1..13) {
                    append("""<entry><title>Article $article</title><link href="/article/$article"/></entry>""")
                }
                append("</feed>")
            } else atomPage("", "episode-1", "episode-2")
            page to "application/atom+xml"
        }
        val coordinator = SearchCoordinator(publicSearchProviders(client))

        val report = coordinator.browse(feed)

        assertEquals(listOf(feed.url, "${feed.url}?page=2"), requests)
        assertEquals(listOf("episode-1", "episode-2"), report.results.filter(SearchResult::directVideo).map(SearchResult::title))
        assertEquals(listOf("episode-1", "episode-2", "Article 1", "Article 2"), report.results.take(4).map(SearchResult::title))
        assertEquals(MAX_RESULTS_PER_SEARCH_SOURCE, report.results.size)
    }

    @Test fun usesAtomEnclosuresWhenAnEarlierEntryLinkedToTheSameUrl() = runBlocking {
        val requests = mutableListOf<String>()
        val client = fixture(requests) { path ->
            val page = if (path == "/") """<feed xmlns="http://www.w3.org/2005/Atom">
                <link rel="next" href="/more.atom"/>
                <entry><title>Pagina</title><link href="/video.mp4"/></entry>
                <entry><title>Pagina locale</title><link href="/local.mp4"/></entry>
                <entry><title>Primo video</title><link rel="enclosure" type="video/mp4" href="/first.mp4"/></entry>
                <entry><title>Video locale</title><link rel="enclosure" type="video/mp4" href="/local.mp4"/></entry>
                </feed>""" else atomPage("", "video")
            page to "application/atom+xml"
        }

        val report = SearchCoordinator(publicSearchProviders(client)).browse(source)

        assertEquals(listOf("Primo video", "Video locale", "video"), report.results.map(SearchResult::title))
        assertTrue(report.results.all(SearchResult::directVideo))
    }

    @Test fun followsQueryOnlyAtomContinuationAndDeduplicatesEpisodes() = runBlocking {
        val feed = SavedSource("https://publisher.example/catalog/videos.atom")
        val requests = mutableListOf<String>()
        val client = fixture(requests) {
            val page = when (requests.size) {
                1 -> atomPage("?page=2", "first")
                2 -> atomPage("?page=3", "first", "second")
                else -> atomPage("?page=4", "third")
            }
            page to "application/atom+xml"
        }

        val report = SearchCoordinator(publicSearchProviders(client)).browse(feed)

        assertEquals(listOf(feed.url, "${feed.url}?page=2", "${feed.url}?page=3"), requests)
        assertEquals(listOf("first", "second", "third"), report.results.map(SearchResult::title))
    }

    @Test fun preservesLoadedAtomEpisodesWhenContinuationTimesOut() = runBlocking {
        val requests = mutableListOf<String>()
        val releaseResponse = CountDownLatch(1)
        val cancelled = CountDownLatch(1)
        val client = fixture(requests) { path ->
            if (path == "/next.atom") {
                releaseResponse.await(25, TimeUnit.SECONDS)
                throw IOException("Fixture response released")
            }
            atomPage("/next.atom", "first") to "application/atom+xml"
        }.newBuilder().eventListener(object : EventListener() {
            override fun canceled(call: Call) {
                if (call.request().url.encodedPath == "/next.atom") cancelled.countDown()
            }
        }).build()

        val report = try {
            SearchCoordinator(publicSearchProviders(client)).browse(source)
        } finally {
            releaseResponse.countDown()
        }

        assertEquals(listOf(source.url, "https://publisher.example/next.atom"), requests)
        assertTrue(cancelled.await(2, TimeUnit.SECONDS))
        assertEquals(SearchSourceStatus.Found, report.sources.single().status)
        assertEquals(listOf("first"), report.results.map(SearchResult::title))
    }

    @Test fun stopsAtomContinuationThatLinksBackToTheFirstPage() = runBlocking {
        val requests = mutableListOf<String>()
        val client = fixture(requests) { path ->
            (if (path == "/") atomPage("/next.atom", "first") else atomPage("/", "second")) to "application/atom+xml"
        }

        val report = SearchCoordinator(publicSearchProviders(client)).browse(source)

        assertEquals(listOf(source.url, "https://publisher.example/next.atom"), requests)
        assertEquals(listOf("first", "second"), report.results.map(SearchResult::title))
    }

    @Test fun rejectsCrossOriginAtomContinuation() = runBlocking {
        val requests = mutableListOf<String>()
        val client = fixture(requests) { atomPage("https://another.example/next.atom", "first") to "application/atom+xml" }

        val report = SearchCoordinator(publicSearchProviders(client)).browse(source)

        assertEquals(listOf(source.url), requests)
        assertEquals(listOf("first"), report.results.map(SearchResult::title))
    }

    private fun atomPage(next: String, vararg titles: String): String = buildString {
        append("""<feed xmlns="http://www.w3.org/2005/Atom"><link rel="next" href="$next"/>""")
        titles.forEach { title ->
            append("""<entry><title>$title</title><link rel="enclosure" type="video/mp4" href="/$title.mp4"/></entry>""")
        }
        append("</feed>")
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
