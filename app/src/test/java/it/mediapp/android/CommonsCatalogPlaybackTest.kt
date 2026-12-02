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

    @Test fun requiresTheWebmMimeAndAnEbmlHeader() {
        assertEquals(MediaFormat.WEBM, identifyFormat(EBML, "video/webm"))
        assertNull(identifyFormat(EBML, "video/x-matroska"))
        assertNull(identifyFormat("not a container".toByteArray(), "video/webm"))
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
