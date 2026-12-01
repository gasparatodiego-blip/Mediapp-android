package it.mediapp.android

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HomeScreenTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun opensTheMediaHubAndNavigatesToLibraryAndSources() {
        compose.onNodeWithText(label(R.string.hub_welcome)).assertExists()
        compose.onNode(hasSetTextAction() and hasText(label(R.string.search_query))).assertIsDisplayed()

        section(R.string.home_tab_library).performClick()
        compose.onNode(hasSetTextAction() and hasText(label(R.string.home_search))).assertIsDisplayed()

        section(R.string.home_tab_sources).performClick()
        linkField().assertIsDisplayed()
        val content = compose.onNodeWithTag("mediapp_screen_content")
        content.performScrollToNode(hasText(label(R.string.home_scan_sources)))
        compose.onNodeWithText(label(R.string.home_scan_sources)).assertIsNotEnabled()
        content.performScrollToNode(hasText(label(R.string.home_no_sources)))
        compose.onNodeWithText(label(R.string.home_no_sources)).assertIsDisplayed()
    }

    @Test fun opensFavoritesAndHistoryAndBackReturnsHome() {
        section(R.string.home_tab_favorites).performClick()
        compose.onNodeWithText(label(R.string.home_no_favorites)).assertExists()

        section(R.string.home_tab_library).performClick()
        compose.onNodeWithText(label(R.string.home_tab_history)).performClick()
        compose.onNodeWithText(label(R.string.home_no_history)).assertExists()

        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNode(hasSetTextAction() and hasText(label(R.string.search_query))).assertIsDisplayed()
    }

    @Test fun analyzesAnEnteredLinkFromSourcesAndKeepsTheDraftOnBack() {
        val input = "http://example.com/video.mp4"
        section(R.string.home_tab_sources).performClick()
        linkField().performTextInput(input)
        val analyze = hasText(label(R.string.analyze))
        compose.onNodeWithTag("mediapp_screen_content").performScrollToNode(analyze)
        compose.onNode(analyze).performClick()
        compose.onNodeWithText(label(R.string.error_invalid)).performScrollTo().assertIsDisplayed()

        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNode(hasSetTextAction() and hasText(input)).assertExists()
    }

    @Test fun carriesTheRemoteSearchQueryFromHomeToDedicatedSearch() {
        val query = "Big Buck Bunny"
        val field = hasSetTextAction() and hasText(label(R.string.search_query))
        compose.onNode(field).performTextInput(query)
        section(R.string.home_tab_search).performClick()
        compose.onNode(hasSetTextAction() and hasText(query)).assertIsDisplayed()
    }

    private fun linkField() = compose.onNode(hasSetTextAction() and hasText(label(R.string.video_url)))

    private fun section(id: Int) = compose.onNode(
        hasAnyAncestor(hasTestTag("mediapp_bottom_navigation")) and hasText(label(id)),
    )

    private fun label(id: Int): String = compose.activity.getString(id)
}
