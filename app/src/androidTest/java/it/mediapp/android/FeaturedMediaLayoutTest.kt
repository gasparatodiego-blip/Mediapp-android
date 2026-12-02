package it.mediapp.android

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FeaturedMediaLayoutTest {
    @get:Rule val compose = createComposeRule()

    @Test fun filmActionsStayVisibleAt320DpAndLargerText() {
        val film = SearchResult(
            title = "Un titolo particolarmente lungo per un film in evidenza",
            pageUrl = "https://catalog.example/video".toHttpUrl(),
        )
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 1.35f)) {
                MaterialTheme {
                    Box(Modifier.width(320.dp)) {
                        CinemaFeature(film, null, onShowDetails = {}, onPlay = {})
                    }
                }
            }
        }

        compose.onNodeWithText(film.title).assertIsDisplayed()
        compose.onNodeWithTag("home_hero_details").assertIsDisplayed()
    }
}
