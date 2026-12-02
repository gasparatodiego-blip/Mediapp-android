package it.mediapp.android

import androidx.activity.ComponentActivity
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PlatformDiscoveryTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun groupsSourceTitlesAndSelectsTheOriginalSource() {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val body = when (request.url.encodedPath) {
                "/3/search/multi" -> """{"results":[{"id":10,"media_type":"movie","title":"Film della fonte"}]}"""
                "/3/search/tv" -> """{"results":[{"id":20,"name":"Serie della fonte"}]}"""
                "/3/movie/10/watch/providers" -> """{"results":{"IT":{"flatrate":[{"provider_id":8}]}}}"""
                "/3/tv/20/watch/providers" -> """{"results":{"IT":{"flatrate":[{"provider_id":119}]}}}"""
                else -> error("Endpoint di prova inatteso")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("Fixture")
                .body(body.toResponseBody("application/json".toMediaType())).build()
        }.build()
        val film = SearchResult("Film della fonte", "https://publisher.example/film.mp4".toHttpUrl(), directVideo = true)
        val episode = SearchResult("Serie della fonte - Episodio 1", "https://publisher.example/ep1".toHttpUrl(), webPage = true)
        val session = CatalogMetadataSession(compose.activity, client)
        check(session.saveToken("mediapp.platform.test-token"))
        var selected: SearchResult? = null
        try {
            compose.setContent {
                MaterialTheme {
                    var platform by remember { mutableStateOf<StreamingPlatform?>(null) }
                    val category = platform
                    if (category == null) PlatformTiles { platform = it }
                    else PlatformCatalogPage(
                        session, category, listOf(film, episode), false, {},
                        onSelect = { selected = it }, onBack = { platform = null }, onSetup = {},
                    )
                }
            }
            compose.onNodeWithTag("streaming-platform:Netflix").performClick()
            compose.onNodeWithTag("platform-catalog-grid").assertIsDisplayed()
            awaitTitle(film.title)
            compose.onNodeWithText(film.title).performClick()
            compose.runOnIdle { assertEquals(film, selected) }
            compose.onNodeWithText(compose.activity.getString(R.string.platform_back)).performClick()
            compose.onNodeWithTag("streaming-platform:PrimeVideo").performClick()
            compose.onNodeWithText(compose.activity.getString(R.string.tmdb_series)).performClick()
            awaitTitle(episode.title)
            compose.onNodeWithText(film.title).assertDoesNotExist()
        } finally {
            session.clearToken()
        }
    }

    @Test fun selectsPinnedTitlesWithoutOpeningSetup() {
        val session = CatalogMetadataSession(compose.activity, OkHttpClient())
        session.clearToken()
        val film = SearchResult("Film assegnato", "https://publisher.example/pinned".toHttpUrl(), webPage = true)
        session.togglePinnedPlatform(film, StreamingPlatform.Netflix)
        try {
            compose.setContent {
                MaterialTheme {
                    PlatformCatalogPage(session, StreamingPlatform.Netflix, listOf(film), false, {}, {}, {},
                        onSetup = { error("Configurazione aperta") })
                }
            }
            awaitTitle(film.title)
        } finally {
            session.togglePinnedPlatform(film, StreamingPlatform.Netflix)
        }
    }

    private fun awaitTitle(title: String) {
        val node = compose.onNodeWithText(title)
        compose.waitUntil(45_000) { runCatching { node.fetchSemanticsNode() }.isSuccess }
        node.assertIsDisplayed()
    }
}
