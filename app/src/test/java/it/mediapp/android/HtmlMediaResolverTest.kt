package it.mediapp.android

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Test

class HtmlMediaResolverTest {
    private val page = "https://media.example.com/watch/page.html".toHttpUrl()

    @Test fun resolvesRelativeUrlsAgainstPageOrDocumentBase() {
        assertEquals(
            listOf("https://media.example.com/watch/clip.mp4".toHttpUrl()),
            extractVideoUrls("""<video src="clip.mp4"></video>""", page),
        )

        val html = """
            <head><base href="/library/"></head>
            <body><video><source src="clip.mp4?quality=high" type="video/mp4"></video></body>
        """.trimIndent()
        assertEquals(
            listOf("https://media.example.com/library/clip.mp4?quality=high".toHttpUrl()),
            extractVideoUrls(html, page),
        )
    }

    @Test fun deduplicatesEquivalentRelativeAndAbsoluteUrls() {
        val html = """
            <video src="clip.mp4">
                <source src="https://media.example.com/watch/clip.mp4">
                <source src="alternate.mp4">
            </video>
        """.trimIndent()

        assertEquals(
            listOf(
                "https://media.example.com/watch/clip.mp4".toHttpUrl(),
                "https://media.example.com/watch/alternate.mp4".toHttpUrl(),
            ),
            extractVideoUrls(html, page),
        )
    }

    @Test fun ignoresInsecureLocalAndEmbeddedUrls() {
        val html = """
            <video src="http://media.example.com/cleartext.mp4">
                <source src="https://127.0.0.1/local.mp4">
                <source src="allowed.mp4">
            </video>
            <iframe src="https://media.example.com/embedded.mp4"></iframe>
        """.trimIndent()

        assertEquals(
            listOf("https://media.example.com/watch/allowed.mp4".toHttpUrl()),
            extractVideoUrls(html, page),
        )
    }

    @Test fun keepsDeclaredHlsAndDashWhileFilteringOtherTypes() {
        val html = """
            <video>
              <source src="master" type="application/vnd.apple.mpegurl">
              <source src="manifest.mpd" type="application/dash+xml">
              <source src="other.webm" type="video/webm">
            </video>
        """.trimIndent()

        assertEquals(
            listOf(
                "https://media.example.com/watch/master".toHttpUrl(),
                "https://media.example.com/watch/manifest.mpd".toHttpUrl(),
            ),
            extractVideoUrls(html, page),
        )
    }
}
