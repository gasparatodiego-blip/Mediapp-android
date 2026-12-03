package it.mediapp.android

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HttpsPlaybackResolutionTest {
    @Before fun setup() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun cleanup() = Dispatchers.resetMain()

    @Test fun resolvesPublicMediaUrlsThroughTheRealResolverChain() = runBlocking {
        assertPlayback(analyze(MP4), MP4, MediaFormat.MP4)
        assertPlayback(analyze(HLS), HLS, MediaFormat.HLS)
        assertPlayback(analyze(DASH), DASH, MediaFormat.DASH)
    }

    @Test fun treatsM4vAsMp4OnlyWithItsContainerSignature() = runBlocking {
        assertPlayback(analyze(M4V), M4V, MediaFormat.MP4)
        assertPlayback(analyze(PAGE, """<video><source src="$M4V" type="video/x-m4v"></video>"""), M4V, MediaFormat.MP4)
        assertPlayback(analyze(PAGE, """<meta property="og:video" content="$M4V">"""), M4V, MediaFormat.MP4)
        assertNull(identifyFormat("not a media file".toByteArray(), "video/x-m4v"))
    }

    @Test fun resolvesHtmlVideoSourceAndOpenGraphThroughTheRealResolverChain() = runBlocking {
        for (markup in listOf(
            """<video src="$MP4"></video>""",
            """<video><source src="$MP4" type="video/mp4"></video>""",
            """<head><meta property="og:video" content="$MP4">
                <meta property="og:video:type" content="video/mp4"></head>""",
            """<head><meta property="og:video:url" content="$MP4">
                <meta property="og:video:type" content="video/mp4"></head>""",
        )) {
            assertPlayback(analyze(PAGE, markup), MP4, MediaFormat.MP4)
        }
    }

    @Test fun resolvesVideoObjectWithAnExtensionlessContentUrl() = runBlocking {
        val markup = """
            <script type="application/ld+json">
            {"@context":"https://schema.org","@graph":[
              {"@type":"WebPage","contentUrl":"https://example.com/decoy.mp4"},
              {"@type":["MediaObject","VideoObject"],"contentUrl":"$STREAM","embedUrl":"https://example.com/player"}
            ]}
            </script>
        """.trimIndent()
        assertPlayback(analyze(PAGE, markup), STREAM, MediaFormat.MP4)
    }

    @Test fun resolvesOpenGraphMediaWithoutMimeWhenTheUrlHasAKnownExtension() = runBlocking {
        val markup = """<meta property="og:video:url" content="$HLS">"""
        assertPlayback(analyze(PAGE, markup), HLS, MediaFormat.HLS)
    }

    @Test fun ignoresNonVideoJsonLdAndVideoObjectsWithoutAnAllowedContentUrl() = runBlocking {
        val markup = """
            <script type="application/ld+json">
            [{"@type":"WebPage","contentUrl":"$MP4"},
             {"@type":"VideoObject","embedUrl":"$MP4","contentUrl":"https://127.0.0.1/clip.mp4"},
             {"@type":"VideoObject","contentUrl":"http://example.com/stream"}]
            </script>
            <template><script type="application/ld+json">
            {"@type":"VideoObject","contentUrl":"$MP4"}
            </script></template>
        """.trimIndent()
        assertEquals(LinkError.Unsupported, analyze(PAGE, markup).error)
    }

    @Test fun reportsUnsupportedPageAndInvalidUrlWithoutOpeningPlayback() = runBlocking {
        val emptyPage = analyze(PAGE, "<html><title>Pagina senza video</title></html>")
        assertEquals(LinkError.Unsupported, emptyPage.error)
        assertNull(emptyPage.video)

        val invalid = analyze("http://example.com/unsafe")
        assertEquals(LinkError.Invalid, invalid.error)
        assertNull(invalid.video)
    }

    @Test fun distinguishesDeniedMp4OggAndHtmlResponsesWhenReturningToWebPlayer() = runBlocking {
        val page = "https://www.w3schools.com/html/html5_video.asp".toHttpUrl()
        val mp4 = checkNotNull(page.resolve("mov_bbb.mp4"))
        val ogg = checkNotNull(page.resolve("mov_bbb.ogg"))
        val invalid = checkNotNull(page.resolve("not-a-video"))
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertNull(request.header("Cookie"))
            assertNull(request.header("Referer"))
            assertNull(request.header("Authorization"))
            val (code, mime, body) = when (request.url) {
                mp4 -> Triple(403, "text/html", "<html>Denied</html>")
                ogg -> Triple(200, "video/ogg", "OggS")
                invalid -> Triple(200, "text/html", "<html>No video</html>")
                else -> error("Unexpected fixture request")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(code).message("Fixture").body(body.toResponseBody(mime.toMediaType())).build()
        }.build()
        val direct = DirectMediaResolver(client)
        val model = LinkViewModel(HtmlMediaResolver(client, direct), direct)
        try {
            model.edit(page.toString())
            model.acceptWebCandidates(listOf(mp4, ogg, invalid), sourcePage = page)
            for ((source, error) in listOf(
                mp4 to LinkError.AccessDenied,
                ogg to LinkError.IncompatibleFormat,
                invalid to LinkError.InvalidSource,
            )) {
                model.selectCandidate(source)
                val result = withTimeout(5_000) { model.state.first { !it.analyzing } }
                assertEquals(error, result.error)
                assertEquals(page, result.webFallbackPage)
                assertNull(result.video)
            }
        } finally {
            model.cancel()
            client.dispatcher.executorService.shutdown()
        }
    }

    @Test fun opensTheOriginalWebPageAfterAnInitialW3SchoolsProbeDenial() = runBlocking {
        val page = "https://www.w3schools.com/html/html5_video.asp"
        for (status in listOf(401, 403)) {
            val result = analyze(page, "<html>Request denied</html>", status)
            assertEquals(page.toHttpUrl(), result.webFallbackPage)
            assertNull(result.video)
        }
    }

    @Test fun doesNotAutomaticallyOpenADeniedMediaFileOrLegallyRestrictedPage() = runBlocking {
        for ((url, status) in listOf(MP4 to 403, PAGE to 451)) {
            val result = analyze(url, "<html>Request denied</html>", status)
            assertEquals(LinkError.AccessDenied, result.error)
            assertNull(result.webFallbackPage)
        }
    }

    // Public sample URLs are stable identifiers. The HTTPS responses are supplied in-process.
    private suspend fun analyze(input: String, markup: String = "", status: Int = 200): LinkState {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val (type, body) = if (status != 200) {
                "text/html" to markup
            } else when (request.url.toString()) {
                MP4, STREAM -> "video/mp4" to "0000ftypisom"
                M4V -> "video/x-m4v" to "0000ftypM4V "
                HLS -> "application/vnd.apple.mpegurl" to "#EXTM3U\n#EXT-X-ENDLIST"
                DASH -> "application/dash+xml" to "<MPD type=\"static\"></MPD>"
                PAGE -> "text/html" to markup
                else -> error("Unexpected fixture URL: ${request.url}")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(status).message("Fixture").body(body.toResponseBody(type.toMediaType())).build()
        }.build()
        val direct = DirectMediaResolver(client)
        val model = LinkViewModel(HtmlMediaResolver(client, direct), direct)
        return try {
            model.edit(input)
            model.analyze()
            withTimeout(5_000) { model.state.first { !it.analyzing } }
        } finally {
            model.cancel()
            client.dispatcher.executorService.shutdown()
        }
    }

    private fun assertPlayback(state: LinkState, url: String, format: MediaFormat) {
        assertNull(state.error)
        assertEquals(url, state.video?.url?.toString())
        assertEquals(format, state.video?.format)
    }

    private companion object {
        const val STREAM = "https://example.com/opaque-playback"
        const val PAGE = "https://example.com/"
        const val MP4 = "https://interactive-examples.mdn.mozilla.net/media/cc0-videos/flower.mp4"
        const val M4V = "https://example.com/clip.m4v"
        const val HLS = "https://test-streams.mux.dev/x36xhzz/x36xhzz.m3u8"
        const val DASH = "https://dash.akamaized.net/akamai/bbb_30fps/bbb_30fps.mpd"
    }
}
