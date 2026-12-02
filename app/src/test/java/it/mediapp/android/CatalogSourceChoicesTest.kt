package it.mediapp.android

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Test

class CatalogSourceChoicesTest {
    @Test fun keepsSourceProvenanceAndExcludesTitleCollisions() {
        val film = SearchResult("Il viaggio", "https://cdn.example/film.mp4".toHttpUrl(), year = 2025, directVideo = true)
        val alternate = film.copy(pageUrl = "https://second.example/film".toHttpUrl(), directVideo = false, webPage = true)
        val otherYear = alternate.copy(pageUrl = "https://second.example/remake".toHttpUrl(), year = 2005)
        val uncertain = alternate.copy(pageUrl = "https://second.example/unknown".toHttpUrl(), year = null)
        val first = SavedSource("https://first.example/")
        val second = SavedSource("https://second.example/")
        val catalogs = mapOf(first to listOf(film), second to listOf(alternate, otherYear, uncertain))
        assertEquals(
            listOf(CatalogSourceChoice(film, first), CatalogSourceChoice(alternate, second)),
            catalogSourceChoices(film, catalogs) { null },
        )
    }

    @Test fun acceptsConfirmedMovieIdentityButKeepsEpisodeQueuesSeparate() {
        val film = SearchResult("Il viaggio", "https://cdn.example/film.mp4".toHttpUrl(), directVideo = true)
        val alias = film.copy(title = "The Journey", pageUrl = "https://second.example/movie".toHttpUrl())
        val series = alias.copy(episodes = listOf(CatalogEpisode(1, 1, "Pilota", film.pageUrl)))
        val source = SavedSource("https://second.example/")
        val titles = mapOf(source to listOf(alias, series))
        val movie = TmdbIdentity(TmdbKind.Movie, 42)
        assertEquals(listOf(film, alias), catalogSourceChoices(film, titles) { movie }.map { it.title })
        assertEquals(listOf(series), catalogSourceChoices(series, titles) { movie }.map { it.title })
    }
}
