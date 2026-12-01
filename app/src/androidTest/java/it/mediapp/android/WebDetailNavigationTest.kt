package it.mediapp.android

import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.webkit.WebResourceResponse
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WebDetailNavigationTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun followsTheCardAndRestoresHistoryAfterSendingDetailCandidates() {
        val home = "https://media.example.com/".toHttpUrl()
        val detail = home.resolve("catalog/detail.html")!!
        val visible = mutableStateOf(true)
        var snapshot: Bundle? = null
        var result: List<HttpUrl> = emptyList()
        var sourcePage: HttpUrl? = null
        val pages = mapOf(
            home.encodedPath to """<title>Catalogo fixture</title><a id="card" href="catalog/detail.html">Apri scheda</a>""",
            detail.encodedPath to """
                <title>Scheda fixture</title>
                <video id="media" preload="none"></video>
                <script>
                  for (const url of ["clip.mp4", "clip.mp4", "stream.m3u8", "manifest.mpd"]) {
                    const source = document.createElement("source");
                    source.src = url;
                    document.querySelector("#media").append(source);
                  }
                </script>
            """.trimIndent(),
        )
        compose.setContent {
            if (visible.value) {
                WebSessionScreen(
                    pageUrl = home,
                    window = compose.activity.window,
                    onDismiss = { visible.value = false },
                    savedPage = snapshot,
                    onSavePage = { snapshot = it },
                    onCandidates = { candidates, _, page ->
                        result = candidates
                        sourcePage = page
                        visible.value = false
                    },
                    fixtureResponse = { request ->
                        pages[request.url.encodedPath]?.let {
                            WebResourceResponse("text/html", "UTF-8", it.byteInputStream())
                        } ?: WebResourceResponse("text/plain", "UTF-8", 404, "Not Found",
                            emptyMap(), "".byteInputStream())
                    },
                )
            }
        }

        waitForPage("Catalogo fixture")
        compose.runOnUiThread {
            requireNotNull(findWebView(compose.activity.window.decorView))
                .evaluateJavascript("document.querySelector('#card').click()", null)
        }
        waitForPage("Scheda fixture")
        compose.onNodeWithText(compose.activity.getString(R.string.web_session_scan)).performClick()
        compose.waitUntil(10_000) { !visible.value }
        assertEquals(detail, sourcePage)
        assertEquals(listOf("clip.mp4", "stream.m3u8", "manifest.mpd").map { detail.resolve(it) }, result)

        compose.runOnIdle { visible.value = true }
        waitForPage("Scheda fixture")
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        waitForPage("Catalogo fixture")
    }

    private fun waitForPage(title: String) {
        val scan = hasText(compose.activity.getString(R.string.web_session_scan)) and isEnabled()
        compose.waitUntil(15_000) {
            compose.onAllNodes(hasText(title)).fetchSemanticsNodes().isNotEmpty() &&
                compose.onAllNodes(scan).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun findWebView(view: View): WebView? {
        if (view is WebView) return view
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                findWebView(view.getChildAt(index))?.let { return it }
            }
        }
        return null
    }
}
