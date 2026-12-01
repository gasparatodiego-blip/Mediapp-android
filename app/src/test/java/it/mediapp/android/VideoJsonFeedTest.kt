package it.mediapp.android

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

    @Test fun reportsAnUnrecognizedJsonFileAsIncompatible() = runBlocking {
        val source = SavedSource("https://publisher.example/video.json")
        val report = coordinator("""{"version":"unsupported","items":[]}""").browse(source)
        assertEquals(SearchSourceStatus.Incompatible, report.sources.single().status)
        assertTrue(report.results.isEmpty())
    }

    private fun coordinator(content: String): SearchCoordinator {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            check(request.url.toString() == "https://publisher.example/video.json")
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("Fixture")
                .body(content.toResponseBody("application/feed+json".toMediaType())).build()
        }.build()
        return SearchCoordinator(publicSearchProviders(client))
    }

    private companion object {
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
