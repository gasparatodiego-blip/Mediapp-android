package it.mediapp.android

import android.annotation.SuppressLint
import android.os.Message
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WebSessionDomTest {
    private val page = "https://media.example.com/watch/page.html"

    @Test fun htmlFullscreenAttachesAndReleasesTheCustomView() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val host = WebFullscreenHost(activity.window)
                val client = WebSessionChromeClient(fullscreen = host)
                val view = View(activity)
                var exits = 0

                client.onShowCustomView(view, WebChromeClient.CustomViewCallback { exits++ })
                assertTrue(host.active)
                assertTrue(view.isAttachedToWindow)
                client.onHideCustomView()
                client.onHideCustomView()
                assertFalse(host.active)
                assertNull(view.parent)
                assertEquals(1, exits)
            }
        }
    }

    @Test fun decodesOnlyDistinctPublicHttpsCandidates() {
        val raw = """
            [
                "https://media.example.com/main.mp4",
                "http://media.example.com/cleartext.mp4",
                "https://127.0.0.1/private.mp4",
                "blob:https://media.example.com/non-transferable",
                null,
                25,
                {"src": "https://media.example.com/not-an-entry.mp4"},
                "https://media.example.com/main.mp4",
                "https://stream.example.net/manifest.mpd"
            ]
        """.trimIndent()

        assertEquals(
            listOf(
                "https://media.example.com/main.mp4".toHttpUrl(),
                "https://stream.example.net/manifest.mpd".toHttpUrl(),
            ),
            decodeWebSessionCandidates(raw),
        )
        assertTrue(decodeWebSessionCandidates(null).isEmpty())
        assertTrue(decodeWebSessionCandidates("{\"src\":").isEmpty())
    }

    @Test fun findsVideoDeclaredByFixtureJavascript() {
        val fixture = """
            <!doctype html>
            <meta charset="utf-8">
            <template><video preload="none" src="unused.mp4"></video></template>
            <video id="video" preload="none"></video>
            <script>
                function attachFixtureVideo() {
                    const source = document.createElement("source");
                    source.src = "rendered.mp4";
                    document.getElementById("video").appendChild(source);
                }
            </script>
        """.trimIndent()

        assertEquals(
            listOf("https://media.example.com/watch/rendered.mp4".toHttpUrl()),
            sampleFixture(mapOf(page to fixture), "attachFixtureVideo()"),
        )
    }

    @Test fun samplesDistinctRelativeMp4AndOggSourcesFromW3SchoolsStylePage() {
        val fixture = """
            <!doctype html>
            <video preload="none" controls>
                <source src="mov_bbb.mp4" type="video/mp4">
                <source src="mov_bbb.ogg" type="video/ogg">
            </video>
            <video preload="none">
                <source src="mov_bbb.mp4" type="video/mp4">
                <source src="mov_bbb.ogg" type="video/ogg">
            </video>
        """.trimIndent()

        assertEquals(
            listOf(
                "https://media.example.com/watch/mov_bbb.mp4".toHttpUrl(),
                "https://media.example.com/watch/mov_bbb.ogg".toHttpUrl(),
            ),
            sampleFixture(mapOf(page to fixture)),
        )
    }

    @Test fun samplesSameOriginFrameButNotCrossOriginFrame() {
        val sameOriginFrame = "https://media.example.com/watch/embedded.html"
        val crossOriginFrame = "https://other.example.net/embedded.html"
        val fixtures = mapOf(
            page to """
                <!doctype html>
                <iframe src="embedded.html"></iframe>
                <iframe src="$crossOriginFrame"></iframe>
            """.trimIndent(),
            sameOriginFrame to """<video preload="none" src="same-origin.mp4"></video>""",
            crossOriginFrame to """<video preload="none" src="cross-origin.mp4"></video>""",
        )

        assertEquals(
            listOf("https://media.example.com/watch/same-origin.mp4".toHttpUrl()),
            sampleFixture(fixtures),
        )
    }

    @Test fun samplesUnsandboxedSrcdocAndIgnoresExplicitWebm() {
        val fixture = """
            <!doctype html>
            <iframe srcdoc='<video preload="none">
                <source src="example.webm" type="video/webm; codecs=vp9">
                <source src="example.mp4" type="video/mp4">
            </video>'></iframe>
            <iframe sandbox="allow-same-origin" srcdoc='<video preload="none" src="sandboxed.mp4"></video>'></iframe>
        """.trimIndent()

        assertEquals(
            listOf("https://media.example.com/watch/example.mp4".toHttpUrl()),
            sampleFixture(mapOf(page to fixture)),
        )
    }

    @Test fun usesSecureVideoMetadataOnlyWhenTheDomHasNoCandidate() {
        val head = """
            <!doctype html>
            <head>
                <meta property="og:video:secure_url" content="https://stream.example.net/trailer.m3u8">
                <meta property="og:video:type" content="application/vnd.apple.mpegurl">
            </head>
        """.trimIndent()

        assertEquals(
            listOf("https://stream.example.net/trailer.m3u8".toHttpUrl()),
            sampleFixture(mapOf(page to head)),
        )
        assertEquals(
            listOf("https://media.example.com/watch/actual.mp4".toHttpUrl()),
            sampleFixture(mapOf(page to """$head<body><video preload="none" src="actual.mp4"></video></body>""")),
        )
    }

    @Test fun findsTypedHttpsVideoMetadataWithoutSeparateSecureTag() {
        val html = """
            <head>
                <meta property="og:video" content="https://stream.example.net/stream">
                <meta property="og:video:type" content="video/mp4">
            </head>
        """.trimIndent()
        assertEquals(
            listOf("https://stream.example.net/stream".toHttpUrl()),
            sampleFixture(mapOf(page to html)),
        )
    }

    @Test fun findsM4vVideoMetadataByMimeTypeOrExtension() {
        val typed = """
            <meta property="og:video" content="https://stream.example.net/stream">
            <meta property="og:video:type" content="video/x-m4v">
        """.trimIndent()
        val byExtension = """<meta property="og:video" content="https://stream.example.net/clip.m4v">"""

        assertEquals(
            listOf("https://stream.example.net/stream".toHttpUrl()),
            sampleFixture(mapOf(page to typed)),
        )
        assertEquals(
            listOf("https://stream.example.net/clip.m4v".toHttpUrl()),
            sampleFixture(mapOf(page to byExtension)),
        )
    }

    @Test fun findsVideoObjectAddedByJavascript() {
        val html = """
            <script>
                function addMetadata() {
                    const metadata = document.createElement('script');
                    metadata.type = 'application/ld+json';
                    metadata.textContent = JSON.stringify({
                        '@type': 'VideoObject',
                        contentUrl: 'https://stream.example.net/stream',
                        embedUrl: 'https://stream.example.net/embed'
                    });
                    document.head.append(metadata);
                }
            </script>
        """.trimIndent()
        assertEquals(
            listOf("https://stream.example.net/stream".toHttpUrl()),
            sampleFixture(mapOf(page to html), "addMetadata()"),
        )
    }

    @Test fun samplesAtMostTenDistinctDeclaredCandidatesInOrder() {
        val fixture = (1..12).joinToString(
            separator = "\n",
            prefix = "<!doctype html><video preload=\"none\">",
            postfix = "</video>",
        ) { index ->
            """<source src="clip-$index.mp4"><source src="clip-$index.mp4">"""
        }

        assertEquals(
            (1..10).map { "https://media.example.com/watch/clip-$it.mp4".toHttpUrl() },
            sampleFixture(mapOf(page to fixture)),
        )
    }

    @Test fun sanitizesPageTitleWithoutSplittingUnicodeCharacters() {
        assertNull(sanitizeWebPageTitle(null))
        assertNull(sanitizeWebPageTitle(" \u202E\u0000 "))
        assertEquals("Clip 01", sanitizeWebPageTitle("  Clip\u0000 \u202E01  "))
        val prefix = "a".repeat(139)
        assertEquals(prefix, sanitizeWebPageTitle(prefix + "\uD83D\uDE00"))
    }

    @Test fun configuresPerViewCookiePolicyToRejectThirdParties() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val view = WebView(activity)
                try {
                    val cookies = CookieManager.getInstance()
                    cookies.setAcceptThirdPartyCookies(view, true)
                    configureWebSessionSettings(view)

                    // Exercises the per-WebView policy, without touching the application-wide cookie store.
                    assertFalse(cookies.acceptThirdPartyCookies(view))
                } finally {
                    view.destroy()
                }
            }
        }
    }

    @Test fun rejectsPopupCallbacksWithAndWithoutUserGesture() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val view = WebView(activity)
                try {
                    val client = WebSessionChromeClient()
                    listOf(false, true).forEach { userGesture ->
                        val result = Message.obtain()
                        try {
                            // This fixture covers the callback contract without opening a real popup window.
                            assertFalse(client.onCreateWindow(view, false, userGesture, result))
                        } finally {
                            result.recycle()
                        }
                    }
                } finally {
                    view.destroy()
                }
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun sampleFixture(fixtures: Map<String, String>, setupScript: String? = null): List<HttpUrl> {
        val sampled = CountDownLatch(1)
        val candidates = AtomicReference<List<HttpUrl>>()

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            var webView: WebView? = null
            try {
                scenario.onActivity { activity ->
                    val view = WebView(activity)
                    webView = view
                    view.settings.javaScriptEnabled = true
                    view.webViewClient = object : WebViewClient() {
                        private var sampledPage = false

                        override fun shouldInterceptRequest(
                            view: WebView,
                            request: WebResourceRequest,
                        ): WebResourceResponse {
                            // Serve each test document at its HTTPS origin without opening a socket.
                            val fixture = fixtures[request.url.toString()]
                            return if (fixture != null) {
                                WebResourceResponse("text/html", "UTF-8", fixture.byteInputStream())
                            } else {
                                WebResourceResponse("text/plain", "UTF-8", "".byteInputStream())
                            }
                        }

                        override fun onPageFinished(view: WebView, url: String) {
                            if (sampledPage || url != page) return
                            sampledPage = true
                            fun sample() {
                                view.evaluateJavascript(WEB_SESSION_VIDEO_SAMPLER) { result ->
                                    candidates.set(decodeWebSessionCandidates(result))
                                    sampled.countDown()
                                }
                            }
                            if (setupScript == null) sample() else view.evaluateJavascript(setupScript) { sample() }
                        }
                    }
                    activity.setContentView(view)
                    view.loadUrl(page)
                }

                assertTrue("WebView did not return the fixture result", sampled.await(15, TimeUnit.SECONDS))
                return requireNotNull(candidates.get())
            } finally {
                scenario.onActivity { activity ->
                    activity.setContentView(View(activity))
                    webView?.destroy()
                }
            }
        }
    }
}
