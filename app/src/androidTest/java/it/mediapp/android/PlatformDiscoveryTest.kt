package it.mediapp.android

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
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

    @Test fun switchesBetweenPlatformMovieAndSeriesCatalogs() {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            check(request.url.queryParameter("watch_region") == "IT")
            val body = when (request.url.encodedPath) {
                "/3/discover/movie" -> {
                    check(request.url.queryParameter("with_watch_providers") == "8")
                    """{"results":[{"id":10,"title":"Film Netflix di prova"}]}"""
                }
                "/3/discover/tv" -> {
                    val provider = request.url.queryParameter("with_watch_providers")
                    check(provider in listOf("8", "119"))
                    val label = if (provider == "8") "Netflix" else "Prime"
                    """{"results":[{"id":20,"name":"Serie $label di prova"}]}"""
                }
                else -> error("Endpoint di prova inatteso")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("Fixture")
                .body(body.toResponseBody("application/json".toMediaType())).build()
        }.build()
        val session = CatalogMetadataSession(compose.activity, client)
        check(session.saveToken("mediapp.platform.test-token"))
        try {
            compose.setContent {
                MaterialTheme { PlatformDiscovery(session, {}, {}) }
            }
            compose.onNodeWithTag("streaming-platform:Netflix").performClick()
            awaitTitle("Film Netflix di prova")
            compose.onNodeWithText(compose.activity.getString(R.string.tmdb_series)).performClick()
            awaitTitle("Serie Netflix di prova")
            compose.onNodeWithTag("streaming-platform:PrimeVideo").performClick()
            awaitTitle("Serie Prime di prova")
            compose.onNodeWithText("Serie Netflix di prova").assertDoesNotExist()
        } finally {
            session.clearToken()
        }
    }

    private fun awaitTitle(title: String) {
        val node = compose.onNodeWithText(title)
        compose.waitUntil(45_000) { runCatching { node.fetchSemanticsNode() }.isSuccess }
        node.assertIsDisplayed()
    }
}
