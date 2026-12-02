package it.mediapp.android

import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TmdbCatalogTest {
    @Test fun looksUpTheSeriesFromAnEpisodeAndKeepsAmbiguousMatchesExplicit() {
        val lookup = tmdbLookup(SearchResult(
            "Titolo della serie (ITA) - Episodio 9", "https://publisher.example/episodio".toHttpUrl(), webPage = true,
        ))
        assertEquals(TmdbLookup("Titolo della serie", TmdbKind.Tv, null), lookup)
        val old = TmdbCandidate(TmdbIdentity(TmdbKind.Tv, 1), "Titolo della serie", null, 1986, null)
        val recent = old.copy(identity = TmdbIdentity(TmdbKind.Tv, 2), year = 2025)
        assertNull(lookup.uniqueMatch(listOf(old, recent)))
        assertEquals(recent, lookup.copy(year = 2025).uniqueMatch(listOf(old, recent)))
    }

    @Test fun fetchesMetadataOnlyFromTmdbAndReadsAvailabilityForItaly() = runBlocking {
        val requests = mutableListOf<Request>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests.add(request)
            val payload = if (request.url.encodedPath == "/3/search/multi") {
                """{"results":[{"media_type":"person","id":9,"name":"Persona"},
                    {"media_type":"movie","id":77,"title":"Film prova","release_date":"2026-03-05"}]}"""
            } else {
                """{"id":77,"title":"Film prova","release_date":"2026-03-05","runtime":93,"overview":"Sinossi",
                    "poster_path":"/poster.jpg","backdrop_path":"/backdrop.jpg","vote_average":7.8,"vote_count":17,
                    "genres":[{"name":"Avventura"}],"credits":{"cast":[{"name":"Interprete","character":"Personaggio"}]},
                    "reviews":{"results":[{"author":"Autore prova","content":"Commento pubblico"}]},
                    "videos":{"results":[{"name":"Trailer","key":"abcdefghi_1","site":"YouTube","type":"Trailer"}]},
                    "watch/providers":{"results":{"IT":{"link":"https://www.themoviedb.org/movie/77/watch",
                     "rent":[{"provider_name":"Servizio Italia"}]}, "US":{"rent":[{"provider_name":"Altro paese"}]}}}}"""
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("Fixture")
                .body(payload.toResponseBody("application/json".toMediaType())).build()
        }.build()
        val catalog = TmdbCatalog(client)
        val lookup = TmdbLookup("Film prova", null, 2026)
        val identity = requireNotNull(lookup.uniqueMatch(catalog.find(lookup, "fixture-token"))).identity
        val details = catalog.details(identity, "fixture-token")
        assertEquals(listOf("/3/search/multi", "/3/movie/77"), requests.map { it.url.encodedPath })
        assertTrue(requests.all { it.url.host == "api.themoviedb.org" && it.header("Authorization") == "Bearer fixture-token" })
        assertEquals("it-IT", requests.last().url.queryParameter("language"))
        assertEquals(93, details.runtimeMinutes)
        assertEquals(7.8, details.score)
        assertEquals(listOf(TmdbCast("Interprete", "Personaggio")), details.cast)
        assertEquals("Commento pubblico", details.reviews.single().text)
        assertEquals("https://image.tmdb.org/t/p/w342/poster.jpg", details.poster.toString())
        assertEquals("https://image.tmdb.org/t/p/w780/backdrop.jpg", details.backdrop.toString())
        assertEquals(mapOf("rent" to listOf("Servizio Italia")), details.providersByOffer)
        assertEquals("https://www.youtube.com/watch?v=abcdefghi_1", details.trailers.single().url.toString())
    }

    @Test fun neverForwardsTheTokenToARedirectOutsideTmdb() = runBlocking {
        val requests = mutableListOf<Request>()
        val client = OkHttpClient.Builder().followRedirects(false).addInterceptor(MediaRedirects())
            .addInterceptor { chain ->
                requests.add(chain.request())
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(302)
                    .message("Redirect").header("Location", "https://elsewhere.example/")
                    .body("".toResponseBody()).build()
            }.build()
        val failure = runCatching { TmdbCatalog(client).find(TmdbLookup("title", null, null), "fixture-token") }.exceptionOrNull()
        assertTrue(failure is BlockedMediaRequest)
        assertEquals(listOf("api.themoviedb.org"), requests.map { it.url.host })
    }

    @Test fun classifiesOnlySourceTitlesUsingItalianSubscriptionOffers() = runBlocking {
        val requests = java.util.concurrent.ConcurrentLinkedQueue<Request>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests += request
            val body = when (request.url.encodedPath) {
                "/3/search/multi" -> """{"results":[{"id":10,"media_type":"movie","title":"Il viaggio"}]}"""
                "/3/movie/10/watch/providers" -> """{"results":{"IT":{"flatrate":[{"provider_id":8}],
                    "rent":[{"provider_id":119}]},"US":{"flatrate":[{"provider_id":337}]}}}"""
                "/3/tv/20/watch/providers" -> """{"results":{"IT":{"flatrate":[{"provider_id":119}]}}}"""
                else -> error("Endpoint inatteso")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("Fixture")
                .body(body.toResponseBody("application/json".toMediaType())).build()
        }.build()
        val film = SearchResult("Il viaggio", "https://source.example/film.mp4".toHttpUrl(), directVideo = true)
        val series = SearchResult("La serie", "https://source.example/series".toHttpUrl(), webPage = true)
        val ambiguous = SearchResult("Titolo assente", "https://source.example/other".toHttpUrl(), webPage = true)
        val scan = TmdbCatalog(client).classifySourceTitles(
            listOf(film, series, ambiguous), mapOf(series to TmdbIdentity(TmdbKind.Tv, 20)), "fixture-token",
        )
        assertEquals(setOf(StreamingPlatform.Netflix), scan.matches[film]?.platforms)
        assertEquals(SourcePlatformMatch(TmdbKind.Tv, setOf(StreamingPlatform.PrimeVideo)), scan.matches[series])
        assertEquals(setOf(film, series), scan.matches.keys)
        assertTrue(requests.all { it.url.host == "api.themoviedb.org" && it.header("Authorization") == "Bearer fixture-token" })
    }
}
