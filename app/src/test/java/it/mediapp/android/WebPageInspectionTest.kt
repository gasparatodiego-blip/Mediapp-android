package it.mediapp.android

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebPageInspectionTest {
    private val page = "https://media.example.com/watch/page.html".toHttpUrl()

    @Test fun suggestsInteractiveScanForInlineFramesWithoutTreatingEditorTextAsMedia() {
        val html = """
            <pre><code>&lt;video src="/example.mp4"&gt;&lt;/video&gt;</code></pre>
            <iframe id="output"></iframe>
        """.trimIndent()

        assertTrue(extractVideoUrls(html, page).isEmpty())
        assertTrue(hasInteractiveFrame(Jsoup.parse(html), page))
        assertTrue(hasInteractiveFrame(Jsoup.parse("<iframe srcdoc='inline'></iframe>"), page))
        assertFalse(hasInteractiveFrame(Jsoup.parse("<iframe sandbox srcdoc='isolated'></iframe>"), page))
        assertFalse(hasInteractiveFrame(Jsoup.parse("<template><iframe></iframe></template>"), page))
    }

    @Test fun suggestsWebFallbackForADeclaredCrossOriginPlayer() {
        val embedded = """<iframe src="https://player.example.net/embed/clip" allow="autoplay; fullscreen"></iframe>"""
        assertTrue(hasInteractiveFrame(Jsoup.parse(embedded), page))
        assertTrue(hasInteractiveFrame(Jsoup.parse(embedded.replace("allow=\"autoplay; fullscreen\"", "allowfullscreen")), page))
        assertFalse(hasInteractiveFrame(Jsoup.parse(embedded.replace("autoplay; fullscreen", "payment")), page))
        assertFalse(hasInteractiveFrame(Jsoup.parse(embedded.replace("https:", "http:")), page))
        assertTrue(extractIframeUrls(embedded, page).isEmpty())
    }

    @Test fun resolvesSameOriginFramesAgainstActiveBaseInDocumentOrder() {
        val html = """
            <head><base href="/library/"></head>
            <body>
                <iframe src="first.html?episode=1"></iframe>
                <iframe src="https://media.example.com/library/first.html?episode=1"></iframe>
                <iframe src="/one/second.html"></iframe>
            </body>
        """.trimIndent()

        assertEquals(
            listOf(
                "https://media.example.com/library/first.html?episode=1".toHttpUrl(),
                "https://media.example.com/one/second.html".toHttpUrl(),
            ),
            extractIframeUrls(html, page),
        )
    }

    @Test fun ignoresFramesOutsideThePageOriginOrRestrictedByTheirMarkup() {
        val html = """
            <template>
                <base href="/inactive/">
                <iframe src="inactive.html"></iframe>
            </template>
            <iframe src="page.html"></iframe>
            <iframe src="https://other.example.com/foreign.html"></iframe>
            <iframe src="https://127.0.0.1/local.html"></iframe>
            <iframe src="http://media.example.com/plain.html"></iframe>
            <iframe src="sandboxed.html" sandbox="allow-same-origin"></iframe>
            <iframe src="overridden.html" srcdoc="local document"></iframe>
            <iframe src="allowed.html"></iframe>
        """.trimIndent()

        assertEquals(
            listOf("https://media.example.com/watch/allowed.html".toHttpUrl()),
            extractIframeUrls(html, page),
        )
    }

    @Test fun foreignBaseDoesNotAuthorizeForeignFrames() {
        val html = """
            <head><base href="https://other.example.com/"></head>
            <body>
                <iframe src="relative.html"></iframe>
                <iframe src="https://media.example.com/explicit.html"></iframe>
            </body>
        """.trimIndent()

        assertEquals(
            listOf("https://media.example.com/explicit.html".toHttpUrl()),
            extractIframeUrls(html, page),
        )
    }

    @Test fun aRejectedBaseDoesNotAuthorizeRelativeVideoOrIframeReferences() {
        val html = """
            <head><base href="http://media.example.com/blocked/"></head>
            <body>
                <video src="relative.mp4"></video>
                <video src="https://media.example.com/public.mp4"></video>
                <iframe src="relative.html"></iframe>
                <iframe src="https://media.example.com/public.html"></iframe>
            </body>
        """.trimIndent()

        assertEquals(listOf("https://media.example.com/public.mp4".toHttpUrl()), extractVideoUrls(html, page))
        assertEquals(listOf("https://media.example.com/public.html".toHttpUrl()), extractIframeUrls(html, page))
    }

    @Test fun limitsUniqueFrameCandidatesAfterFilteringAndDeduplication() {
        val html = (1..8).joinToString("\n") { index ->
            """
                <iframe src="https://other.example.com/foreign-$index.html"></iframe>
                <iframe src="frame-$index.html"></iframe>
                <iframe src="frame-$index.html"></iframe>
            """.trimIndent()
        }

        assertEquals(
            (1..5).map { "https://media.example.com/watch/frame-$it.html".toHttpUrl() },
            extractIframeUrls(html, page),
        )
    }
}
