package it.mediapp.android

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HomeScreenTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun opensLibraryAndSourcesAndReturnsToTheLinkField() {
        linkField().assertIsDisplayed()

        section(R.string.home_tab_library).performClick()
        compose.onNode(hasSetTextAction() and hasText(label(R.string.home_search))).assertIsDisplayed()

        section(R.string.home_tab_start).performClick()
        compose.onNodeWithTag("mediapp_screen_content").performScrollToIndex(4)
        section(R.string.home_tab_sources).performClick()
        compose.onNode(hasSetTextAction() and hasText(label(R.string.home_source_url))).assertIsDisplayed()
        compose.onNodeWithText(label(R.string.home_scan_sources)).assertIsNotEnabled()
        compose.onNodeWithTag("mediapp_screen_content").performScrollToNode(hasText(label(R.string.home_no_sources)))
        compose.onNodeWithText(label(R.string.home_no_sources)).assertIsDisplayed()

        section(R.string.home_tab_start).performClick()
        linkField().assertIsDisplayed()
    }

    @Test fun bottomNavigationOpensFavoritesAndHistoryAndBackReturnsHome() {
        compose.onNodeWithTag("mediapp_bottom_navigation").assertIsDisplayed()

        section(R.string.home_tab_favorites).performClick()
        compose.onNodeWithText(label(R.string.home_no_favorites)).assertIsDisplayed()

        section(R.string.home_tab_history).performClick()
        compose.onNodeWithText(label(R.string.home_no_history)).assertIsDisplayed()

        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        linkField().assertIsDisplayed()
    }

    @Test fun analyzesAnEnteredLinkFromSources() {
        val input = "http://example.com/video.mp4"
        section(R.string.home_tab_sources).performClick()
        val sourceField = hasSetTextAction() and hasText(label(R.string.home_source_url))
        compose.onNode(sourceField)
            .performTextInput(input)
        compose.onNodeWithText(label(R.string.analyze)).performClick()
        compose.onNodeWithText(label(R.string.error_invalid)).performScrollTo().assertIsDisplayed()

        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithTag("mediapp_screen_content").performScrollToNode(sourceField)
        compose.onNode(sourceField).assertIsDisplayed()
    }

    @Test fun analyzesTheHomeLinkOnTheFirstTap() {
        val input = "http://example.com/video.mp4"
        linkField().performTextInput(input)
        compose.onNodeWithText(label(R.string.analyze)).performClick()

        compose.onNodeWithText(label(R.string.error_invalid)).assertIsDisplayed()
        compose.onNode(hasSetTextAction() and hasText(input)).assertExists()
    }

    @Test fun carriesTheRemoteSearchQueryFromHomeToSources() {
        val query = "Big Buck Bunny"
        val field = hasSetTextAction() and hasText("Cerca film, serie o video")
        compose.onNodeWithTag("mediapp_screen_content").performScrollToNode(field)
        compose.onNode(field).performTextInput(query)

        section(R.string.home_tab_sources).performClick()

        val populated = hasSetTextAction() and hasText(query)
        compose.onNodeWithTag("mediapp_screen_content").performScrollToNode(populated)
        compose.onNode(populated).assertIsDisplayed()
    }

    private fun linkField() = compose.onNode(hasSetTextAction() and hasText(label(R.string.video_url)))

    private fun section(id: Int) = compose.onNode(hasClickAction() and hasText(label(id)))

    private fun label(id: Int): String = compose.activity.getString(id)
}
