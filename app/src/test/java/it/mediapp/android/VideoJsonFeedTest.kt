package it.mediapp.android

import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoJsonFeedTest {
    @Test fun keepsOneEpisodeWithDistinctVideoSources() = runBlocking {
        val feed = page(items = """{"id":"1","title":"Prima","attachments":[
            {"url":"https://media.example/one.mp4","mime_type":"video/mp4"},
            {"url":"https://media.example/art.png","mime_type":"image/png"},
            {"url":"https://media.example/one.webm","mime_type":"video/webm"},
            {"url":"https://media.example/one.mp4","mime_type":"video/mp4"}],
            "_mediapp":{"series":{"title":"Serie","url":"https://publisher.example/serie","season":1,"episode":1}}}
        """)

        val episode = coordinator(feed).browse(SavedSource(FIRST_PAGE)).results.single().episodes.single()

        assertEquals("https://media.example/one.mp4".toHttpUrl(), episode.videoUrl)
        assertEquals(listOf("https://media.example/one.webm".toHttpUrl()), episode.alternatives)
    }

    @Test fun browsesAFilmAndGroupsDeclaredEpisodesBySeriesAndSeason() = runBlocking {
        val source = SavedSource("https://publisher.example/video.json")
        val coordinator = coordinator(FEED)
        assertTrue(coordinator.canBrowse(source))

        val report = coordinator.browse(source)

        assertEquals(SearchSourceStatus.Found, report.sources.single().status)
        assertEquals(listOf("Serie di prova", "Film"), report.results.map(SearchResult::title))
        val series = report.results.first()
        assertEquals("https://publisher.example/serie".toHttpUrl(), series.pageUrl)
        assertEquals(listOf(1 to 2, 2 to 1), series.episodes.map { it.season to it.number })
        assertEquals(listOf("Introduzione", "Seconda stagione"), series.episodes.map(CatalogEpisode::title))
        assertTrue(report.results.last().directVideo)
        assertEquals(listOf(series), coordinator.search("Introduzione", listOf(source)).results)
    }

    @Test fun recognizesAnM4vAttachmentDeclaredByAJsonFeed() = runBlocking {
        val videoUrl = "https://media.example/clip.m4v".toHttpUrl()
        val coordinator = coordinator(page(items = """{"id":"1","title":"Film M4V","attachments":[
            {"url":"$videoUrl","mime_type":"video/x-m4v"}]}"""))

        val report = coordinator.browse(SavedSource(FIRST_PAGE))

        assertEquals(SearchSourceStatus.Found, report.sources.single().status)
        assertEquals(videoUrl, report.results.single().pageUrl)
        assertTrue(report.results.single().directVideo)
    }

    @Test fun listsDistinctPlayableAttachmentsOfAFilmOnTheNextPage() = runBlocking {
        val first = "https://media.example/indisponibile.mp4".toHttpUrl()
        val second = "https://media.example/disponibile.m4v".toHttpUrl()
        val provider = coordinator(mapOf(
            FIRST_PAGE to page(SECOND_PAGE),
            SECOND_PAGE to page(items = """{"id":"1","title":"Pellicola","attachments":[
                {"url":"$first","mime_type":"video/mp4"},
                {"url":"https://media.example/document.pdf","mime_type":"application/pdf"},
                {"url":"$second","mime_type":"video/x-m4v","title":"Copia accessibile"},
                {"url":"$second","mime_type":"video/mp4"}]}
            """),
        ))
        val source = SavedSource(FIRST_PAGE)
        val report = provider.browse(source)

        assertEquals(listOf(first, second), report.results.map(SearchResult::pageUrl))
        assertEquals(listOf("Pellicola · indisponibile.mp4", "Pellicola · Copia accessibile"), report.results.map(SearchResult::title))
        assertTrue(report.results.all(SearchResult::directVideo))
        assertEquals(report.results, provider.search("Pellicola", listOf(source)).results)
    }

    @Test fun searchesTheFullFilmTitleWhenAttachmentLabelsAreShorter() = runBlocking {
        val title = "Una storia ".repeat(10) + "Finale speciale"
        val provider = coordinator(page(items = """{"id":"1","title":"$title","attachments":[
            {"url":"https://media.example/film.mp4","mime_type":"video/mp4"},
            {"url":"https://media.example/film.webm","mime_type":"video/webm"}]}
        """))
        val source = SavedSource(FIRST_PAGE)

        assertEquals(2, provider.search("Finale speciale", listOf(source)).results.size)
    }

    @Test fun discoversJsonFeedWithoutAFileExtensionAndSearchesItsEpisodes() = runBlocking {
        val website = "https://publisher.example/catalog"
        val feed = "https://publisher.example/catalog/feed"
        val next = "https://publisher.example/catalog/episodes"
        val requests = mutableListOf<String>()
        val coordinator = coordinator(
            pages = mapOf(feed to page("episodes"), next to FEED),
            requests = requests,
            htmlPages = mapOf(website to """<head><link rel="alternate" type="application/json" href="$feed"></head>"""),
            genericJsonPages = setOf(feed),
        )

        val report = coordinator.browse(SavedSource(website))
        assertEquals(SearchSourceStatus.Found, report.sources.single().status)
        assertEquals(listOf(website, feed, next), requests)
        requests.clear()

        val search = coordinator.search("Introduzione", listOf(SavedSource(feed)))
        assertEquals(listOf("Serie di prova"), search.results.map(SearchResult::title))
        assertEquals(listOf(feed, next), requests)
    }

    @Test fun stopsWhenADiscoveredFeedContinuationPointsBackToItsRedirectAlias() = runBlocking {
        val website = "https://publisher.example/catalog"
        val alias = "https://publisher.example/feed"
        val effective = "https://publisher.example/catalog/current"
        val requests = mutableListOf<String>()
        val coordinator = coordinator(
            pages = mapOf(effective to page(alias)),
            requests = requests,
            redirects = mapOf(alias to effective),
            htmlPages = mapOf(website to """<head><link rel="alternate" type="application/feed+json" href="$alias"></head>"""),
        )

        val report = coordinator.browse(SavedSource(website))

        assertEquals(SearchSourceStatus.Empty, report.sources.single().status)
        assertEquals(listOf(website, alias, effective), requests)
    }

    @Test fun reportsAnUnrecognizedJsonFileAsIncompatible() = runBlocking {
        val source = SavedSource("https://publisher.example/video.json")
        val report = coordinator("""{"version":"unsupported","items":[]}""").browse(source)
        assertEquals(SearchSourceStatus.Incompatible, report.sources.single().status)
        assertTrue(report.results.isEmpty())
    }

    @Test fun mergesAndSearchesWebmEpisodesFromFollowingPages() = runBlocking {
        val source = SavedSource(FIRST_PAGE)
        val coordinator = coordinator(
            mapOf(
                FIRST_PAGE to FEED.replace("\"items\":[", "\"next_url\":\"video-2.json\",\"items\":["),
                SECOND_PAGE to page(items = """
                    {"id":"9","title":"Finale","attachments":[{"url":"https://media.example/final.webm","mime_type":"video/webm; codecs=vp9"}],
                     "_mediapp":{"series":{"title":"Serie di prova","url":"https://publisher.example/serie","season":3,"episode":1}}}
                """),
            ),
        )

        val results = coordinator.browse(source).results
        val series = results.first()
        assertEquals(listOf(1 to 2, 2 to 1, 3 to 1), series.episodes.map { it.season to it.number })
        assertEquals("https://media.example/final.webm".toHttpUrl(), series.episodes.last().videoUrl)
        assertEquals(listOf(series), coordinator.search("Finale", listOf(source)).results)
    }

    @Test fun keepsTheLoadedEpisodesWhenTheNextPageStalls() = runBlocking {
        val releaseResponse = CountDownLatch(1)
        val continuationRequested = CountDownLatch(2)
        val coordinator = coordinator(
            pages = mapOf(FIRST_PAGE to FEED.replace("\"items\":[", "\"next_url\":\"video-2.json\",\"items\":[")),
            onRequest = { url ->
                if (url == SECOND_PAGE) {
                    continuationRequested.countDown()
                    releaseResponse.await(25, TimeUnit.SECONDS)
                    throw IOException("Fixture request cancelled")
                }
            },
        )

        try {
            val source = SavedSource(FIRST_PAGE)
            val catalog = async { coordinator.browse(source) }
            val missing = async { coordinator.search("Titolo assente", listOf(source)) }
            val report = catalog.await()
            assertEquals(SearchSourceStatus.Timeout, missing.await().sources.single().status)
            assertEquals(0L, continuationRequested.count)
            assertEquals(SearchSourceStatus.Found, report.sources.single().status)
            assertEquals(listOf("Introduzione", "Seconda stagione"), report.results.first().episodes.map(CatalogEpisode::title))
        } finally {
            releaseResponse.countDown()
        }
    }

    @Test fun reportsContinuationFailureOnlyWhenNoMatchingVideoWasLoaded() = runBlocking {
        val next = "\"next_url\":\"video-2.json\",\"items\":["
        val source = SavedSource(FIRST_PAGE)
        val collector = coordinator(
            pages = mapOf(FIRST_PAGE to FEED.replace("\"items\":[", next)),
            onRequest = { if (it == SECOND_PAGE) throw IOException("Fixture connection failed") },
        )

        assertEquals(SearchSourceStatus.Found, collector.browse(source).sources.single().status)
        assertEquals(SearchSourceStatus.NetworkError, collector.search("Titolo assente", listOf(source)).sources.single().status)

        val empty = coordinator(
            pages = mapOf(FIRST_PAGE to page(SECOND_PAGE)),
            onRequest = { if (it == SECOND_PAGE) throw IOException("Fixture connection failed") },
        )
        assertEquals(SearchSourceStatus.NetworkError, empty.browse(source).sources.single().status)
    }

    @Test fun stopsAtACycleOrAnExternalContinuation() = runBlocking {
        for (continuation in listOf(FIRST_PAGE, "https://other.example/feed.json")) {
            val requests = mutableListOf<String>()
            val coordinator = coordinator(
                mapOf(FIRST_PAGE to page(SECOND_PAGE), SECOND_PAGE to page(continuation)),
                requests,
            )

            val report = coordinator.browse(SavedSource(FIRST_PAGE))

            assertEquals(SearchSourceStatus.Empty, report.sources.single().status)
            assertEquals(listOf(FIRST_PAGE, SECOND_PAGE), requests)
        }
    }

    @Test fun boundsTheNumberOfRequestsToOneFeed() = runBlocking {
        val thirdPage = "https://publisher.example/video-3.json"
        val requests = mutableListOf<String>()
        val coordinator = coordinator(
            mapOf(
                FIRST_PAGE to page(SECOND_PAGE),
                SECOND_PAGE to page(thirdPage),
                thirdPage to page("https://publisher.example/video-4.json"),
            ),
            requests,
        )

        val report = coordinator.browse(SavedSource(FIRST_PAGE))

        assertEquals(SearchSourceStatus.Empty, report.sources.single().status)
        assertEquals(listOf(FIRST_PAGE, SECOND_PAGE, thirdPage), requests)
    }

    @Test fun resolvesRelativeContinuationAgainstTheRedirectedPage() = runBlocking {
        val redirected = "https://publisher.example/catalog/current.json"
        val next = "https://publisher.example/catalog/older.json"
        val requests = mutableListOf<String>()
        val coordinator = coordinator(
            pages = mapOf(redirected to page("older.json"), next to FEED),
            requests = requests,
            redirects = mapOf(FIRST_PAGE to redirected),
        )

        val report = coordinator.browse(SavedSource(FIRST_PAGE))

        assertEquals(SearchSourceStatus.Found, report.sources.single().status)
        assertEquals(listOf(FIRST_PAGE, redirected, next), requests)
    }

    @Test fun keepsEarlierItemsWithoutFollowingAnExternalRedirect() = runBlocking {
        val requests = mutableListOf<String>()
        val coordinator = coordinator(
            pages = mapOf(FIRST_PAGE to FEED.replace("\"items\":[", "\"next_url\":\"$SECOND_PAGE\",\"items\":[")),
            requests = requests,
            redirects = mapOf(SECOND_PAGE to "https://other.example/feed.json"),
        )

        val report = coordinator.browse(SavedSource(FIRST_PAGE))

        assertEquals(SearchSourceStatus.Found, report.sources.single().status)
        assertEquals(listOf("Serie di prova", "Film"), report.results.map(SearchResult::title))
        assertEquals(listOf(FIRST_PAGE, SECOND_PAGE), requests)
    }

    @Test fun stopsWhenTheCombinedItemBudgetIsExhausted() = runBlocking {
        val requests = mutableListOf<String>()
        val coordinator = coordinator(
            mapOf(FIRST_PAGE to page(SECOND_PAGE, List(120) { "null" }.joinToString())),
            requests,
        )

        val report = coordinator.browse(SavedSource(FIRST_PAGE))

        assertEquals(SearchSourceStatus.Empty, report.sources.single().status)
        assertEquals(listOf(FIRST_PAGE), requests)
    }

    private fun page(next: String? = null, items: String = ""): String {
        val nextField = next?.let { ""","next_url":"$it"""" }.orEmpty()
        return """{"version":"https://jsonfeed.org/version/1.1","items":[$items]$nextField}"""
    }

    private fun coordinator(content: String): SearchCoordinator = coordinator(mapOf(FIRST_PAGE to content))

    private fun coordinator(
        pages: Map<String, String>,
        requests: MutableList<String>? = null,
        redirects: Map<String, String> = emptyMap(),
        onRequest: (String) -> Unit = {},
        htmlPages: Map<String, String> = emptyMap(),
        genericJsonPages: Set<String> = emptySet(),
    ): SearchCoordinator {
        val client = OkHttpClient.Builder().followRedirects(false).addInterceptor(MediaRedirects()).addInterceptor { chain ->
            val request = chain.request()
            val url = request.url.toString()
            requests?.add(url)
            onRequest(url)
            val html = htmlPages[url]
            val content = html ?: pages[url]
            val redirect = redirects[url]
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).message("Fixture").apply {
                when {
                    redirect != null -> code(302).header("Location", redirect)
                    content != null -> code(200)
                    else -> code(404)
                }
            }.body(content.orEmpty().toResponseBody(when {
                html != null -> "text/html"
                url in genericJsonPages -> "application/json"
                else -> "application/feed+json"
            }.toMediaType())).build()
        }.build()
        return SearchCoordinator(publicSearchProviders(client))
    }

    private companion object {
        const val FIRST_PAGE = "https://publisher.example/video.json"
        const val SECOND_PAGE = "https://publisher.example/video-2.json"
        const val FEED = """
          {"version":"https://jsonfeed.org/version/1.1","title":"Video di prova","items":[
            {"id":"3","title":"Seconda stagione","attachments":[{"url":"https://media.example/second.mp4","mime_type":"video/mp4"}],
             "_mediapp":{"series":{"title":"Serie di prova","url":"https://publisher.example/serie","season":2,"episode":1}}},
            {"id":"4","title":"File privato","attachments":[{"url":"https://127.0.0.1/privato.mp4","mime_type":"video/mp4"}]},
            {"id":"2","title":"Introduzione","attachments":[{"url":"https://media.example/first.mp4","mime_type":"video/mp4"}],
             "_mediapp":{"series":{"title":"Serie di prova","url":"https://publisher.example/serie","season":1,"episode":2}}},
            {"id":"5","title":"Duplicato","attachments":[{"url":"https://media.example/second.mp4","mime_type":"video/mp4"}],
             "_mediapp":{"series":{"title":"Serie di prova","url":"https://publisher.example/serie","season":2,"episode":1}}},
            {"id":"1","title":"Film","attachments":[{"url":"https://media.example/film.mp4","mime_type":"video/mp4"}]},
            {"id":"6","title":"Solo audio","attachments":[{"url":"https://media.example/clip.mp3","mime_type":"audio/mpeg"}]}
          ]}
        """
    }
}
