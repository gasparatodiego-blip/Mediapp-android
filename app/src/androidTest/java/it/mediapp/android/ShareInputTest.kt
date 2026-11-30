package it.mediapp.android

import android.content.Context
import android.content.Intent
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ShareInputTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun pasteFieldUsesSharedUrlOnColdAndWarmLaunch() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val first = "https://media.example.com/watch/first"
        val next = "https://media.example.com/watch/next"

        ActivityScenario.launch<MainActivity>(shareIntent(context, "  $first  ")).use { scenario ->
            assertPrefilled(context, first)
            scenario.onActivity { activity ->
                activity.startActivity(shareIntent(activity, next).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP))
            }
            assertPrefilled(context, next)
        }
    }

    private fun assertPrefilled(context: Context, url: String) {
        val field = hasSetTextAction() and hasText(url)
        compose.waitUntil(timeoutMillis = 10_000) {
            compose.onAllNodes(field).fetchSemanticsNodes().size == 1
        }
        compose.onNodeWithText(context.getString(R.string.analyze)).assertExists()
    }

    private fun shareIntent(context: Context, url: String): Intent =
        Intent(Intent.ACTION_SEND)
            .setPackage(context.packageName)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, url)
}
