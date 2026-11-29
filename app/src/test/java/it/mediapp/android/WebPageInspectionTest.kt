package it.mediapp.android

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Test

class WebPageInspectionTest {
    private val page = "https://media.example.com/watch/page.html".toHttpUrl()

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
