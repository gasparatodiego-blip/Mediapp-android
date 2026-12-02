package it.mediapp.android

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FeaturedMediaLayoutTest {
    @get:Rule val compose = createComposeRule()

    @Test fun browsesByConfiguredSourceAndOpensItsPoster() {
        val source = SavedSource("https://publisher.example/catalog", enabled = true)
        val film = SearchResult("Video del catalogo", "https://cdn.example/video.mp4".toHttpUrl(), directVideo = true)
        val offline = SavedSource("https://offline.example/catalog", enabled = true)
        var browsed: SavedSource? = null
        var selected: SearchResult? = null
        compose.setContent {
            MaterialTheme {
                LazyColumn(Modifier.testTag("home-test-list")) {
                    homeCatalogItems(
                        HomeCatalogState(
                            activeSources = listOf(source, offline),
                            results = listOf(film),
                            sourceReports = listOf(SearchSourceReport(offline, SearchSourceStatus.NetworkError)),
                            titlesBySource = mapOf(source to listOf(film)),
                        ),
                        artworkClient = null,
                        onRetry = {},
                        onManageSources = {},
                        onBrowseSource = { browsed = it },
                        onSelect = { selected = it },
                    )
                    item { Text("Fine del catalogo") }
                }
            }
        }
        val shelf = hasTestTag("home-source-shelf:${source.url}")
        compose.onNodeWithText("Dal catalogo di publisher.example").assertIsDisplayed()
        compose.onNode(hasAnyAncestor(shelf) and hasText("Vedi tutto")).performClick()
        compose.onNodeWithTag("home-poster:${film.pageUrl}").assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertEquals(source, browsed)
            assertEquals(film, selected)
        }
        compose.onNodeWithTag("home-test-list").performScrollToNode(hasText("Fine del catalogo"))
        compose.onNodeWithText("offline.example", substring = true).assertDoesNotExist()
    }

    @Test fun filtersToOneSourceAt320DpAndLargerText() {
        val first = SavedSource("https://publisher.example/")
        val second = SavedSource("https://cinema.example/")
        val film = SearchResult(
            title = "Un titolo particolarmente lungo per un film di prova",
            pageUrl = "https://publisher.example/video".toHttpUrl(),
            webPage = true,
        )
        val other = film.copy(title = "Secondo film", pageUrl = "https://cinema.example/video".toHttpUrl())
        val state = HomeCatalogState(
            activeSources = listOf(first, second),
            results = listOf(film, other),
            titlesBySource = mapOf(first to listOf(film), second to listOf(other)),
        )
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 1.35f)) {
                MaterialTheme {
                    var source by remember { mutableStateOf<String?>(null) }
                    Box(Modifier.width(320.dp)) {
                        LazyColumn {
                            item { HomeCatalogControls(state, source, { source = it }, {}) }
                            homeCatalogItems(state, null, {}, {}, {}, {}, selectedSource = source)
                        }
                    }
                }
            }
        }

        compose.onNodeWithText("2 di 2 sorgenti con titoli").assertIsDisplayed()
        val filters = compose.onNodeWithTag("home-source-filters")
        filters.performScrollToNode(hasText("cinema.example"))
        compose.onNodeWithText("cinema.example").performClick()
        compose.onNodeWithTag("home-poster:${other.pageUrl}").assertIsDisplayed()
        compose.onNodeWithTag("home-poster:${film.pageUrl}").assertDoesNotExist()
        filters.performScrollToNode(hasText("Tutte"))
        compose.onNodeWithText("Tutte").performClick()
        compose.onNodeWithTag("home-poster:${film.pageUrl}").assertIsDisplayed()
    }
}
