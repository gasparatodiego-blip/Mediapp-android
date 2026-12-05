package it.mediapp.android

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebSessionNavigationTest {
    private val page = "https://media.example.com/watch/page.html".toHttpUrl()

    @Test fun offersNativeAnalysisAfterBrowserScanTimesOut() {
        assertTrue(webSessionCanAnalyzeWithoutBrowser(false, R.string.web_session_scan_timeout))
    }

    @Test fun keepsNativeAnalysisAvailableAfterPageTimeoutOrRendererExit() {
        assertTrue(webSessionCanAnalyzeWithoutBrowser(false, R.string.web_session_page_timeout))
        assertTrue(webSessionCanAnalyzeWithoutBrowser(true, R.string.web_session_renderer_exited))
    }

    @Test fun doesNotOfferNativeAnalysisAfterAccessIsDenied() {
        assertFalse(webSessionCanAnalyzeWithoutBrowser(false, R.string.web_session_access_denied))
        assertFalse(webSessionCanAnalyzeWithoutBrowser(false, R.string.web_session_navigation_blocked))
        assertFalse(webSessionCanAnalyzeWithoutBrowser(false, R.string.web_session_no_candidates))
        assertFalse(webSessionCanAnalyzeWithoutBrowser(false, null))
    }

    @Test fun permitsHttpsNavigationOnTheOriginalOrigin() {
        assertTrue(allowsWebSessionNavigation(page, "https://media.example.com/login"))
        assertTrue(allowsWebSessionNavigation(page, "https://media.example.com:443/watch/next?part=2"))
    }

    @Test fun permitsInlineFrameAsASubresourceOnly() {
        assertTrue(allowsWebResource("about:srcdoc"))
        assertFalse(allowsWebSessionNavigation(page, "about:srcdoc"))
        assertFalse(allowsWebResource("about:blank"))
        assertFalse(allowsWebResource("file:///sdcard/watch.html"))
    }

    @Test fun declinesCrossOriginAndUnsafeNavigation() {
        val destinations = listOf(
            "https://different.example.com/watch",
            "https://media.example.com.different.example.net/watch",
            "https://media.example.com:8443/watch",
            "http://media.example.com/watch",
            "https://127.0.0.1/watch",
            "https://name:pass@media.example.com/watch",
            "file:///sdcard/watch.html",
            "javascript:void(0)",
            "intent://media.example.com/watch",
        )

        destinations.forEach { destination ->
            assertFalse(destination, allowsWebSessionNavigation(page, destination))
        }
    }
}
