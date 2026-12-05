package it.mediapp.android

import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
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
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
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

    @Test fun initialProbeFallbackScansLoadedPageWithoutTouchingTheScanButton() {
        val page = "https://media.example.com/html/video.asp".toHttpUrl()
        val result = mutableStateOf<Pair<List<HttpUrl>, HttpUrl>?>(null)
        val html = """<title>Pagina fixture</title>
            <video preload="none"><source src="clip.mp4" type="video/mp4"></video>""".trimIndent()
        compose.setContent {
            WebSessionScreen(
                pageUrl = page,
                window = compose.activity.window,
                onDismiss = {},
                scanOnOpen = true,
                onCandidates = { candidates, _, sourcePage ->
                    result.value = candidates to sourcePage
                },
                fixtureResponse = { request ->
                    if (request.url.toString() == page.toString()) {
                        WebResourceResponse("text/html", "UTF-8", html.byteInputStream())
                    } else WebResourceResponse(
                        "text/plain", "UTF-8", 404, "Not Found", emptyMap(), "".byteInputStream(),
                    )
                },
            )
        }

        compose.waitUntil(15_000) { result.value != null }
        assertEquals(listOf(page.resolve("clip.mp4")) to page, result.value)
    }

    @Test fun reloadAfterRendererExitRestoresTheVideoPageAndItsScan() {
        val home = "https://media.example.com/".toHttpUrl()
        val detail = home.resolve("catalog/detail.html")!!
        val result = mutableStateOf<Pair<List<HttpUrl>, HttpUrl>?>(null)
        compose.setContent {
            WebSessionScreen(
                pageUrl = home,
                window = compose.activity.window,
                onDismiss = {},
                onCandidates = { candidates, _, page -> result.value = candidates to page },
                fixtureResponse = { request ->
                    val html = if (request.url.encodedPath == detail.encodedPath) {
                        """<title>Scheda fixture</title><video preload="none" src="clip.mp4"></video>"""
                    } else {
                        """<title>Catalogo fixture</title><a id="card" href="catalog/detail.html#clip">Apri scheda</a>"""
                    }
                    WebResourceResponse("text/html", "UTF-8", html.byteInputStream())
                },
            )
        }

        waitForPage("Catalogo fixture")
        val originalView = compose.runOnIdle {
            requireNotNull(findWebView(compose.activity.window.decorView)).also {
                it.evaluateJavascript("document.querySelector('#card').click()", null)
            }
        }
        waitForPage("Scheda fixture")
        compose.runOnIdle {
            val exit = object : RenderProcessGoneDetail() {
                override fun didCrash() = true
                override fun rendererPriorityAtExit() = WebView.RENDERER_PRIORITY_BOUND
            }
            assertTrue(originalView.webViewClient.onRenderProcessGone(originalView, exit))
        }
        compose.onNodeWithText(compose.activity.getString(R.string.web_session_reload)).performClick()
        waitForPage("Scheda fixture")
        compose.runOnIdle {
            val recoveredView = requireNotNull(findWebView(compose.activity.window.decorView))
            assertNotSame(originalView, recoveredView)
            assertEquals("$detail#clip", recoveredView.url)
        }
        compose.onNodeWithText(compose.activity.getString(R.string.web_session_scan)).performClick()
        compose.waitUntil(10_000) { result.value != null }
        assertEquals(listOf(detail.resolve("clip.mp4")) to detail, result.value)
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
