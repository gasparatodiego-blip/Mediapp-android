package it.mediapp.android

import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AdaptiveMediaTest {
    @Test fun identifiesDirectMediaFromMimeAndPrefix() {
        assertEquals(
            MediaFormat.MP4,
            identifyFormat(byteArrayOf(0, 0, 0, 24) + "ftypmp42".toByteArray(), "video/mp4"),
        )
        assertEquals(MediaFormat.HLS, identifyFormat("\uFEFF#EXTM3U\n".toByteArray(), "audio/mpegurl"))
        assertEquals(MediaFormat.DASH, identifyFormat("<MPD type=\"s".toByteArray(), "application/xml"))
        assertNull(identifyFormat("<html><body>".toByteArray(), "application/dash+xml"))
        assertNull(identifyFormat("#EXTM3U\n#EXT".toByteArray(), "text/html"))
    }

    @Test fun requiresTheHlsMarkerOnItsOwnLine() {
        assertEquals(MediaFormat.HLS, identifyFormat("#EXTM3U \r\n#EXT-X-VERSION:3".toByteArray(), null))
        assertNull(identifyFormat("#EXTM3U_BACKUP\n".toByteArray(), "text/plain"))
        assertNull(identifyFormat("#EXTM3U <html>\n".toByteArray(), "application/vnd.apple.mpegurl"))
    }

    @Test fun recognizesMpegUrlMimeInADeclaredHtmlSourceAndTheMediaProbe() {
        val page = "https://example.com/watch".toHttpUrl()
        val html = """<video><source src="/playlist" type="application/mpegurl"></video>"""
        assertEquals(listOf("https://example.com/playlist".toHttpUrl()), extractVideoUrls(html, page))
        assertEquals(MediaFormat.HLS, identifyFormat("#EXTM3U\n".toByteArray(), "application/mpegurl"))
        assertNull(identifyFormat("<html>".toByteArray(), "application/mpegurl"))
    }

    @Test fun identifiesDashRootAfterXmlDeclarationAndComments() {
        val manifest = "\uFEFF<?xml version=\"1.0\"?>\n<!-- generated -->\n<!-- example -->\n<MPD type=\"static\">"
        for (mime in listOf("application/dash+xml", "application/xml", "text/xml", "application/octet-stream", null)) {
            assertEquals(MediaFormat.DASH, identifyFormat(manifest.toByteArray(), mime))
        }
    }

    @Test fun rejectsOtherXmlEvenWhenAdvertisedAsDash() {
        for (xml in listOf("<?xml versio", "<?xml version=\"1.0\"?><Error/>", "<MPD-like/>", "<!-- <MPD>")) {
            assertNull(identifyFormat(xml.toByteArray(), "application/dash+xml"))
        }
    }

    @Test fun probesPartialDashResponseAndKeepsItsFinalUrl() = runBlocking {
        val entry = "https://example.com/watch".toHttpUrl()
        val destination = "https://example.org/asset".toHttpUrl()
        val manifest = """<?xml version="1.0"?><MPD type="static"><Period /></MPD>"""
        val observedRange = AtomicReference<String>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            observedRange.set(request.header("Range"))
            Response.Builder()
                .request(request.newBuilder().url(destination).build())
                .protocol(Protocol.HTTP_1_1)
                .code(206)
                .message("Partial Content")
                .header("Content-Range", "bytes 0-${manifest.length - 1}/${manifest.length}")
                .body(manifest.toResponseBody("application/xml".toMediaType()))
                .build()
        }.build()

        val result = DirectMediaResolver(client).resolve(entry) as MediaResolution.Video
        assertEquals("bytes=0-2047", observedRange.get())
        assertEquals(MediaFormat.DASH, result.format)
        assertEquals(destination, result.url)
    }

    @Test fun acceptsOnlyConsistentPartialResponsesBeginningAtByteZero() {
        assertTrue(startsAtFirstByte("bytes 0-31/64"))
        assertTrue(startsAtFirstByte("Bytes 0-31/*"))
        assertTrue(startsAtFirstByte("bytes 00-31/64"))
        assertFalse(startsAtFirstByte("bytes 32-63/64"))
        assertFalse(startsAtFirstByte("bytes 0-64/64"))
        assertFalse(startsAtFirstByte("bytes 0-"))
        assertFalse(startsAtFirstByte(null))
    }

    @Test fun htmlResponseSkipsTheProbeBodyAndUsesThePageResolver() = runBlocking {
        val mediaReads = AtomicInteger()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val contentType = "text/html".toMediaType()
            val body = if (request.header("Range") != null) {
                object : okhttp3.ResponseBody() {
                    private val stream = okio.Buffer()
                    override fun contentType() = contentType
                    override fun contentLength() = 0L
                    override fun source(): okio.BufferedSource {
                        mediaReads.incrementAndGet()
                        return stream
                    }
                    override fun close() = Unit
                }
            } else {
                """<video src="/film.mp4"></video>""".toResponseBody(contentType)
            }
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(body)
                .build()
        }.build()

        val resolver = HtmlMediaResolver(client, DirectMediaResolver(client))
        val result = resolver.resolve("https://example.com/watch".toHttpUrl()) as MediaResolution.Candidates
        assertEquals(listOf("https://example.com/film.mp4".toHttpUrl()), result.urls)
        assertEquals(0, mediaReads.get())
    }

    @Test fun rateLimitedMediaProbeDoesNotImmediatelyFetchThePageAgain() = runBlocking {
        val requests = AtomicInteger()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            requests.incrementAndGet()
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(429)
                .message("Too Many Requests")
                .header("Retry-After", "60")
                .body("".toResponseBody())
                .build()
        }.build()

        val resolver = HtmlMediaResolver(client, DirectMediaResolver(client))
        assertEquals(MediaResolution.NetworkError, resolver.resolve("https://example.com/watch".toHttpUrl()))
        assertEquals(1, requests.get())
    }

    @Test fun blocksProtectedHlsIncludingProtectionOnChildPlaylists() {
        assertTrue(isClearHls("#EXTM3U\n#EXT-X-KEY:METHOD=NONE\n#EXT-X-ENDLIST"))
        assertFalse(isClearHls("#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI=\"key.bin\"\n"))
        assertFalse(isClearHls("#EXTM3U\n#EXT-X-SESSION-KEY:METHOD=SAMPLE-AES,URI=\"key\"\n"))
    }

    @Test fun blocksDashProtectionAtAnyLevelAndRejectsDtd() {
        assertTrue(isClearDash("""<MPD type="static"><Period /></MPD>"""))
        assertFalse(isClearDash("""<MPD><Period><AdaptationSet><ContentProtection/></AdaptationSet></Period></MPD>"""))
        assertFalse(isClearDash("""<MPD xmlns:d="urn:mpeg:dash:schema:mpd:2011"><d:ContentProtection /></MPD>"""))
        assertFalse(isClearDash("""<!DOCTYPE MPD><MPD><Period /></MPD>"""))
    }
}
