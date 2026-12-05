package it.mediapp.android

import android.os.ParcelFileDescriptor
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MediaHubScreenshotsTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun capturesTheFourMediaHubDestinations() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val automation = instrumentation.uiAutomation
        val directory = "/data/local/tmp/media-hub-screenshots"
        ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand("mkdir -p $directory"))
            .use { it.readBytes() }
        val destinations = listOf(
            R.string.home_tab_start to "01-home",
            R.string.home_tab_search to "02-cerca",
            R.string.home_tab_sources to "03-sorgenti",
            R.string.home_tab_library to "04-libreria",
        )
        for ((label, filename) in destinations) {
            compose.onNode(hasAnyAncestor(hasTestTag("mediapp_bottom_navigation")) and
                hasText(compose.activity.getString(label))).performClick()
            compose.waitForIdle()
            val output = automation.executeShellCommand("screencap -p $directory/$filename.png")
            ParcelFileDescriptor.AutoCloseInputStream(output).use { it.readBytes() }
        }
    }
}
