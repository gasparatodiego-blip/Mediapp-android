package it.mediapp.android

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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

    @Test fun ignoresVideoAndBaseDeclarationsInTemplates() {
        val template = """
            <template>
                <base href="/wrong/">
                <video src="prototype.mp4"><source src="prototype-alternate.mp4"></video>
            </template>
        """.trimIndent()

        assertTrue(extractVideoUrls(template, page).isEmpty())
        assertEquals(
            listOf("https://media.example.com/watch/actual.mp4".toHttpUrl()),
            extractVideoUrls("""$template<video src="actual.mp4"></video>""", page),
        )
    }

    @Test fun keepsMetadataAlternativesEvenWhenHtmlAdvertisesAValidLookingSource() {
        val html = """
            <head>
                <meta property="og:video:secure_url" content="https://media.example.net/alternate.mp4">
                <script type="application/ld+json">
                {"@type":"VideoObject","contentUrl":"https://media.example.net/final.mpd"}
                </script>
            </head>
            <video src="/expired.mp4"></video>
        """.trimIndent()
        assertEquals(
            listOf(page.resolve("/expired.mp4"), "https://media.example.net/alternate.mp4".toHttpUrl(),
                "https://media.example.net/final.mpd".toHttpUrl()),
            extractVideoUrls(html, page),
        )
    }

    @Test fun acceptsOneSecureOpenGraphVideoAfterHtmlSources() {
        val html = """
            <head>
                <meta property="og:video" content="http://media.example.net/trailer.mp4">
                <meta property="og:video:secure_url" content="https://media.example.net/trailer.mp4?quality=high">
                <meta property="og:video:type" content="video/mp4">
            </head>
        """.trimIndent()

        assertEquals(
            listOf("https://media.example.net/trailer.mp4?quality=high".toHttpUrl()),
            extractVideoUrls(html, page),
        )
        assertEquals(
            listOf("https://media.example.com/watch/actual.mp4".toHttpUrl(),
                "https://media.example.net/trailer.mp4?quality=high".toHttpUrl()),
            extractVideoUrls("""$html<body><video src="actual.mp4"></video></body>""", page),
        )
    }

    @Test fun acceptsExplicitHttpsOpenGraphVideoWithoutSeparateSecureTag() {
        for ((property, type) in listOf(
            "og:video" to "video/mp4",
            "og:video:url" to "application/vnd.apple.mpegurl",
            "og:video" to "application/dash+xml",
            "og:video" to "video/webm; codecs=vp9",
        )) {
            val html = """
                <head>
                    <meta property="$property" content="https://media.example.net/stream">
                    <meta property="og:video:type" content="$type">
                </head>
            """.trimIndent()
            assertEquals(listOf("https://media.example.net/stream".toHttpUrl()), extractVideoUrls(html, page))
            assertTrue(extractVideoUrls(html.replace(type, "text/html"), page).isEmpty())
            assertTrue(extractVideoUrls(html.replace("https:", "http:"), page).isEmpty())
        }
    }

    @Test fun rejectsOpenGraphVideoThatFailsUrlOrFormatPolicy() {
        listOf("http://media.example.net/clip.mp4", "https://127.0.0.1/clip.mp4", "clip.mp4").forEach { url ->
            val html = """<head><meta property="og:video:secure_url" content="$url"></head>"""
            assertTrue(extractVideoUrls(html, page).isEmpty())
        }
        val incompatible = """
            <head>
                <meta property="og:video:secure_url" content="https://media.example.net/clip">
                <meta property="og:video:type" content="video/quicktime">
            </head>
        """.trimIndent()
        assertTrue(extractVideoUrls(incompatible, page).isEmpty())
    }

    @Test fun rejectsAmbiguousOrInertOpenGraphVideo() {
        val tag = """<meta property="og:video:secure_url" content="https://media.example.net/clip.mp4">"""
        assertTrue(extractVideoUrls("<head>$tag$tag</head>", page).isEmpty())
        assertTrue(extractVideoUrls("<head><template>$tag</template></head>", page).isEmpty())
        assertTrue(extractVideoUrls("<body>$tag</body>", page).isEmpty())
        val multipleTypes = """
            <head>
                $tag
                <meta property="og:video:type" content="video/mp4">
                <meta property="og:video:type" content="application/dash+xml">
            </head>
        """.trimIndent()
        assertTrue(extractVideoUrls(multipleTypes, page).isEmpty())
        val multipleRoots = """
            <head>
                <meta property="og:video" content="https://media.example.net/other.mp4">
                <meta property="og:video:url" content="https://media.example.net/clip.mp4">
                $tag
            </head>
        """.trimIndent()
        assertTrue(extractVideoUrls(multipleRoots, page).isEmpty())
    }

    @Test fun acceptsSecureOpenGraphHlsAndDashUrls() {
        listOf(
            "application/vnd.apple.mpegurl; charset=utf-8" to "https://media.example.net/live",
            "application/dash+xml" to "https://media.example.net/manifest.mpd",
        ).forEach { (type, url) ->
            val html = """
                <head>
                    <meta property="og:video:secure_url" content="$url">
                    <meta property="og:video:type" content="$type">
                </head>
            """.trimIndent()
            assertEquals(listOf(url.toHttpUrl()), extractVideoUrls(html, page))
        }
    }

    @Test fun keepsDeclaredHlsDashAndWebmWhileFilteringOtherTypes() {
        val html = """
            <video>
              <source src="master" type="application/vnd.apple.mpegurl">
              <source src="manifest.mpd" type="application/dash+xml">
              <source src="clip.webm" type="video/webm; codecs=vp8">
              <source src="other.mov" type="video/quicktime">
            </video>
        """.trimIndent()

        assertEquals(
            listOf(
                "https://media.example.com/watch/master".toHttpUrl(),
                "https://media.example.com/watch/manifest.mpd".toHttpUrl(),
                "https://media.example.com/watch/clip.webm".toHttpUrl(),
            ),
            extractVideoUrls(html, page),
        )
    }

    @Test fun prefersExplicitActiveTitleAndFallsBackToDocumentTitle() {
        assertEquals("Video di prova", pageTitle("""
            <head><meta property="og:title" content=" Video di prova "><title>Pagina</title></head>
        """))
        assertEquals("Titolo", pageTitle("<title>Titolo</title>"))
        assertEquals(null, pageTitle("<p>no title</p>"))
    }

    @Test fun keepsVideoTitlesValidAtTheDisplayLimit() {
        val prefix = "a".repeat(139)
        assertEquals(prefix, pageTitle("<title>${prefix}🎬</title>"))
        assertEquals("Titolo", pageTitle("<meta property='og:title' content='   '><title>Titolo</title>"))
    }

    @Test fun ignoresInertAndAmbiguousTitles() {
        assertEquals(null, pageTitle("<head><template><title>Inerte</title></template></head>"))
        assertEquals("Pagina", pageTitle("""
            <head>
                <meta property="og:title" content="Primo">
                <meta property="og:title" content="Secondo">
                <title>Pagina</title>
            </head>
        """))
    }
}
