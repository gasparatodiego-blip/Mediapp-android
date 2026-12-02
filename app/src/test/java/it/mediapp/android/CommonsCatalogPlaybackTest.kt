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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CommonsCatalogPlaybackTest {
    @Test fun findsCommonsVideoAndVerifiesTheFileForTheCanonicalItem() = runBlocking {
        val requests = mutableListOf<String>()
        val client = fixtureClient(requests)
        val providers = publicSearchProviders(client)
        val result = SearchCoordinator(providers).search("Farfalla", listOf(SavedSource(ORIGIN))).results.single()
        assertEquals(PAGE.toHttpUrl(), result.pageUrl)
        assertTrue(result.catalogPlayback)

        val catalog = CatalogMediaResolver(providers).resolve(result.pageUrl) as MediaResolution.Candidates
        val video = DirectMediaResolver(client).resolve(catalog.urls.single()) as MediaResolution.Video
        assertEquals(FILE.toHttpUrl(), video.url)
        assertEquals(MediaFormat.WEBM, video.format)
        assertEquals(listOf("/w/api.php", "/w/api.php", "/wikipedia/commons/a/ab/Farfalla.webm"), requests)
    }

    @Test fun deniesRestrictedOrUnlicensedFilesAndRejectsAnUnexpectedUploadHost() = runBlocking {
        for ((item, expected) in listOf(
            payload(restrictions = "restricted") to MediaResolution.AccessDenied,
            payload(license = "Proprietary") to MediaResolution.AccessDenied,
            payload(url = "https://other.example/uploads/Farfalla.webm") to MediaResolution.Unsupported,
        )) {
            val requests = mutableListOf<String>()
            val resolver = CatalogMediaResolver(publicSearchProviders(fixtureClient(requests, item)))
            assertEquals(expected, resolver.resolve(PAGE.toHttpUrl()))
            assertEquals(listOf("/w/api.php"), requests)
        }
    }

    @Test fun offersTheLightestMatchingTranscodeAndKeepsTheOriginal() = runBlocking {
        val matching = transcode("240p")
        val item = withDerivatives(listOf(
            derivative("144p", "https://elsewhere.example/video.webm"),
            derivative("144p", transcode("144p").replace("/Farfalla.webm/", "/Altro.webm/")),
            derivative("480p", transcode("480p")),
            derivative("240p", matching),
        ).joinToString())
        val requests = mutableListOf<String>()
        val catalog = CatalogMediaResolver(publicSearchProviders(fixtureClient(requests, item)))

        val result = catalog.resolve(PAGE.toHttpUrl()) as MediaResolution.Candidates

        assertEquals(listOf(matching.toHttpUrl(), FILE.toHttpUrl()), result.urls)
        assertEquals(VideoQuality.Resolution(240), result.qualities[matching.toHttpUrl()])
        assertEquals(VideoQuality.Original, result.qualities[FILE.toHttpUrl()])
        assertEquals(listOf("/w/api.php"), requests)
    }

    @Test fun keepsSingleOriginalWhenThereIsNoMatchingTranscode() = runBlocking {
        val item = withDerivatives(derivative("480p", FILE))
        val catalog = CatalogMediaResolver(publicSearchProviders(fixtureClient(mutableListOf(), item)))

        val result = catalog.resolve(PAGE.toHttpUrl()) as MediaResolution.Candidates

        assertEquals(listOf(FILE.toHttpUrl()), result.urls)
        assertTrue(result.qualities.isEmpty())
    }

    private fun transcode(quality: String) =
        "https://upload.wikimedia.org/wikipedia/commons/transcoded/a/ab/Farfalla.webm/Farfalla.webm.$quality.vp9.webm"

    private fun derivative(quality: String, url: String) =
        """{"src":"$url","type":"video/webm","transcodekey":"$quality.vp9.webm",
           "width":136,"height":${quality.removeSuffix("p")}}"""

    private fun withDerivatives(derivatives: String) = payload().replace(
        "\"imageinfo\":",
        "\"videoinfo\":[{\"derivatives\":[$derivatives]}],\"imageinfo\":",
    )

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun reopensASavedCommonsPageThroughItsCatalogAndRestoresPosition() = runBlocking {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        try {
            val requests = mutableListOf<String>()
            val client = fixtureClient(requests)
            val direct = DirectMediaResolver(client)
            val catalog = CatalogMediaResolver(publicSearchProviders(client))
            val storage = mutableMapOf<String, String>()
            val generic = object : MediaResolver {
                override suspend fun resolve(url: okhttp3.HttpUrl) = MediaResolution.Unsupported
            }
            fun newModel() = LinkViewModel(generic, direct, MediappLibrary(storage::get) { key, value ->
                storage[key] = value
            }, catalog)

            val original = newModel()
            original.openCatalogLink(PAGE)
            val video = withTimeout(5_000) { original.state.first { !it.analyzing } }
            original.playbackStarted(video)
            original.savePosition(video, 12_000, 28_000)

            val reopened = newModel()
            reopened.openSavedLink(PAGE)
            val resumed = withTimeout(5_000) { reopened.state.first { !it.analyzing } }
            assertEquals(MediaFormat.WEBM, resumed.video?.format)
            assertEquals(PAGE, resumed.libraryUrl)
            assertEquals(12_000L, reopened.resumePosition(resumed))
            assertEquals(2, requests.count { it == "/w/api.php" })
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test fun requiresAnEbmlHeaderForAnExplicitWebmMime() {
        assertEquals(MediaFormat.WEBM, identifyFormat(EBML, "video/webm"))
        assertNull(identifyFormat(EBML, "video/x-matroska"))
        assertNull(identifyFormat("not a container".toByteArray(), "video/webm"))
    }

    @Test fun acceptsGenericWebmOnlyWhenTheEbmlHeaderDeclaresTheWebmDocType() {
        val webmHeader = EBML + byteArrayOf(0x87.toByte(), 0x42, 0x82.toByte(), 0x84.toByte()) + "webm".encodeToByteArray()
        val matroskaHeader = EBML + byteArrayOf(0x8b.toByte(), 0x42, 0x82.toByte(), 0x88.toByte()) + "matroska".encodeToByteArray()
        val misleadingBytes = webmHeader.copyOf().apply { this[6] = 0x81.toByte() }
        val paddedHeader = webmHeader.copyOf(webmHeader.size + 1).apply {
            this[4] = 0x88.toByte()
            this[7] = 0x85.toByte()
        }
        val unknownHeaderSize = webmHeader.copyOf().apply { this[4] = 0xff.toByte() }
        val wideHeaderSize = EBML + byteArrayOf(1, 0, 0, 0, 0, 0, 0, 7) + webmHeader.copyOfRange(5, webmHeader.size)

        assertEquals(MediaFormat.WEBM, identifyFormat(webmHeader, "application/octet-stream"))
        assertEquals(MediaFormat.WEBM, identifyFormat(webmHeader, null))
        assertEquals(MediaFormat.WEBM, identifyFormat(paddedHeader, "binary/octet-stream"))
        assertEquals(MediaFormat.WEBM, identifyFormat(wideHeaderSize, "application/octet-stream"))
        assertNull(identifyFormat(webmHeader, "video/x-matroska"))
        assertNull(identifyFormat(webmHeader.copyOf(webmHeader.size - 1), "application/octet-stream"))
        assertNull(identifyFormat(EBML, "application/octet-stream"))
        assertNull(identifyFormat(matroskaHeader, "application/octet-stream"))
        assertNull(identifyFormat(misleadingBytes, "application/octet-stream"))
        assertNull(identifyFormat(unknownHeaderSize, "application/octet-stream"))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun analyzesAPastedCommonsPageThroughImageinfo() = runBlocking {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        try {
            for (restricted in listOf(false, true)) {
                val requests = mutableListOf<String>()
                val client = fixtureClient(requests, payload(restrictions = if (restricted) "restricted" else ""))
                val direct = DirectMediaResolver(client)
                val catalog = CatalogMediaResolver(publicSearchProviders(client))
                var genericRequests = 0
                val generic = object : MediaResolver {
                    override suspend fun resolve(url: okhttp3.HttpUrl): MediaResolution {
                        genericRequests++
                        return MediaResolution.Unsupported
                    }
                }
                val model = LinkViewModel(generic, direct, catalogResolver = catalog)

                model.edit(PAGE)
                model.analyze()
                val state = withTimeout(5_000) { model.state.first { !it.analyzing } }

                assertEquals(PAGE, state.libraryUrl)
                assertNull(state.webFallbackPage)
                assertEquals(0, genericRequests)
                if (restricted) {
                    assertEquals(LinkError.AccessDenied, state.error)
                    assertNull(state.video)
                    assertEquals(listOf("/w/api.php"), requests)
                } else {
                    assertEquals(MediaFormat.WEBM, state.video?.format)
                    assertEquals(listOf("/w/api.php", "/wikipedia/commons/a/ab/Farfalla.webm"), requests)
                }
            }
        } finally {
            Dispatchers.resetMain()
        }
    }

    private fun fixtureClient(requests: MutableList<String>, item: String = payload()): OkHttpClient =
        OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests += request.url.encodedPath
            val body = when (request.url.host) {
                "commons.wikimedia.org" -> {
                    if (request.url.queryParameter("titles") != null) {
                        assertEquals("File:Farfalla.webm", request.url.queryParameter("titles"))
                    }
                    item.toResponseBody("application/json".toMediaType())
                }
                "upload.wikimedia.org" -> EBML.toResponseBody("video/webm".toMediaType())
                else -> error("Unexpected request URL")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("Fixture").body(body).build()
        }.build()

    private fun payload(restrictions: String = "", license: String = "CC0", url: String = FILE) = """
        {"query":{"pages":[{"ns":6,"title":"File:Farfalla.webm","canonicalurl":"$PAGE",
         "imageinfo":[{"mime":"video/webm","url":"$url",
          "extmetadata":{"LicenseShortName":{"value":"$license"},"Restrictions":{"value":"$restrictions"}}}]}]}}
    """.trimIndent()

    private companion object {
        const val ORIGIN = "https://commons.wikimedia.org/"
        const val PAGE = "${ORIGIN}wiki/File:Farfalla.webm"
        const val FILE = "https://upload.wikimedia.org/wikipedia/commons/a/ab/Farfalla.webm"
        val EBML = byteArrayOf(0x1a, 0x45, 0xdf.toByte(), 0xa3.toByte())
    }
}
