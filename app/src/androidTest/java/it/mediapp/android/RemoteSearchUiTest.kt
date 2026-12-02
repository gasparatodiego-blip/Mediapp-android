package it.mediapp.android

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RemoteSearchUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun opensTheResultPageWhenAnotherSourceTimesOut() {
        val archive = SavedSource("https://archive.org/")
        val commons = SavedSource("https://commons.wikimedia.org/")
        val page = "https://archive.org/details/example-film"
        val title = "Esempio di film"
        var opened: String? = null
        val preferences = mutableMapOf<String, String>()
        val store = MediappLibrary(preferences::get) { key, value -> preferences[key] = value }
        compose.setContent {
            val library by store.entries.collectAsState()
            HomeScreen(
                library = library,
                sources = listOf(archive, commons),
                onOpenLink = { opened = it },
                onToggleFavorite = store::toggleFavorite,
                onAddSource = { false },
                onSubmitSource = { SourceAddResult.InvalidUrl },
                onRemoveSource = {},
                scanResults = emptyList(),
                scanning = false,
                onScan = {},
                onOpenScanResult = {},
                searchState = SearchScreenState(
                    query = "esempio",
                    report = SearchReport(
                        results = listOf(SearchResult(title, page.toHttpUrl())),
                        sources = listOf(
                            SearchSourceReport(archive, SearchSourceStatus.Found, 1),
                            SearchSourceReport(commons, SearchSourceStatus.Timeout),
                        ),
                    ),
                ),
                onSearch = {},
                onToggleSaved = store::toggleSaved,
            )
        }

        compose.onNode(hasAnyAncestor(hasTestTag("mediapp_bottom_navigation")) and hasText("Cerca")).performClick()
        val content = compose.onNodeWithTag("mediapp_screen_content")
        content.performScrollToNode(hasText("Tempo di attesa scaduto"))
        compose.onNodeWithText("Tempo di attesa scaduto").assertIsDisplayed()
        val card = hasTestTag("remote-search-result:$page")
        content.performScrollToNode(card)
        compose.onNode(hasAnyAncestor(card) and hasText("Salva in libreria")).performClick()
        compose.onNode(hasAnyAncestor(card) and hasText("Rimuovi dalla libreria")).assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(LibraryEntry(page, title, saved = true), store.entries.value.single())
        }
        compose.onNode(hasAnyAncestor(card) and hasText(title)).performClick()

        compose.runOnIdle { assertEquals(page, opened) }
    }
}
