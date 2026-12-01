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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ArchiveCatalogPlaybackTest {
    @Before fun setup() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun cleanup() = Dispatchers.resetMain()

    @Test fun browsesDetailsAndProbesThePublicFileUsingTheCanonicalLibraryUrl() = runBlocking {
        val paths = mutableListOf<String>()
        val client = archiveClient(paths, item())
        val providers = publicSearchProviders(client)
        val catalog = SearchCoordinator(providers).browse(SavedSource("https://archive.org/details/prelinger"))
        val selected = catalog.results.single()
        val probe = DirectMediaResolver(client)
        val store = MediappLibrary({ null }) { _, _ -> }
        val model = LinkViewModel(HtmlMediaResolver(client, probe), probe, store, CatalogMediaResolver(providers))

        model.openCatalogLink(selected.pageUrl.toString())
        val playback = withTimeout(5_000) { model.state.first { !it.analyzing } }

        assertEquals("About Bananas", playback.title)
        assertEquals(MediaFormat.MP4, playback.video?.format)
        assertEquals(DOWNLOAD.toHttpUrl(), playback.video?.url)
        model.playbackStarted(playback)
        assertEquals("About Bananas", store.entry(ITEM_PAGE)?.title)
        assertNull(store.entry(DOWNLOAD))
        assertEquals(listOf("/advancedsearch.php", "/metadata/AboutBan1935", "/download/AboutBan1935/About Bananas.mp4")
            .map { it.replace(" ", "%20") }, paths)
    }

    @Test fun restrictedOrUnlicensedItemsNeverTriggerTheProbeOrOpenAWebPage() = runBlocking {
        for ((body, status) in listOf(
            item(extra = ""","access-restricted-item":"true"""") to 200,
            item(license = "https://example.com/rights") to 200,
            "{}" to 403,
        )) {
            val paths = mutableListOf<String>()
            val client = archiveClient(paths, body, status)
            val probe = DirectMediaResolver(client)
            val model = LinkViewModel(HtmlMediaResolver(client, probe), probe, catalogResolver =
                CatalogMediaResolver(publicSearchProviders(client)))

            model.openCatalogLink(ITEM_PAGE)
            val playback = withTimeout(5_000) { model.state.first { !it.analyzing } }

            assertEquals(LinkError.AccessDenied, playback.error)
            assertNull(playback.video)
            assertNull(playback.webFallbackPage)
            assertEquals(listOf("/metadata/AboutBan1935"), paths)
        }
    }

    @Test fun rejectsOtherCollectionsAndUnsafeFileNames() = runBlocking {
        val unexpected = item(collection = "other")
        val invalidFiles = item(files = """{"name":"folder/clip.mp4","format":"h.264"},
            {"name":"private.mp4","format":"h.264","private":true}""")
        for ((payload, expected) in listOf(
            unexpected to MediaResolution.Unsupported,
            invalidFiles to MediaResolution.IncompatibleFormat,
        )) {
            val paths = mutableListOf<String>()
            val resolver = CatalogMediaResolver(publicSearchProviders(archiveClient(paths, payload)))
            assertEquals(expected, resolver.resolve(ITEM_PAGE.toHttpUrl()))
            assertEquals(listOf("/metadata/AboutBan1935"), paths)
            assertFalse(paths.any { it.startsWith("/download/") })
        }
    }

    private fun archiveClient(paths: MutableList<String>, item: String, status: Int = 200): OkHttpClient =
        OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val path = request.url.encodedPath
            paths += path
            assertNull(request.header("Cookie"))
            assertNull(request.header("Authorization"))
            val response = Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("Fixture")
            val body = when (path) {
                "/advancedsearch.php" -> ARCHIVE_LIST.toResponseBody("application/json".toMediaType())
                "/metadata/AboutBan1935" -> {
                    response.code(status)
                    item.toResponseBody("application/json".toMediaType())
                }
                "/download/AboutBan1935/About%20Bananas.mp4" -> {
                    checkNotNull(request.header("Range"))
                    byteArrayOf(0, 0, 0, 16, 102, 116, 121, 112, 105, 115, 111, 109, 0, 0, 0, 0)
                        .toResponseBody("video/mp4".toMediaType())
                }
                else -> error("Unexpected catalog request: $path")
            }
            response.body(body).build()
        }.build()

    private fun item(
        license: String = "http://creativecommons.org/licenses/publicdomain/",
        collection: String = "prelinger",
        extra: String = "",
        files: String = """{"name":"a.mp4","format":"h.264","private":"true"},
            {"name":"fallback.mp4","format":"512Kb MPEG4"},
            {"name":"About Bananas.mp4","format":"h.264"}""",
    ) = """{"metadata":{"identifier":"AboutBan1935","mediatype":"movies","title":"About Bananas",
        "collection":["$collection"],"licenseurl":"$license"$extra},"files":[$files]}"""

    private companion object {
        const val ITEM_PAGE = "https://archive.org/details/AboutBan1935"
        const val DOWNLOAD = "https://archive.org/download/AboutBan1935/About%20Bananas.mp4"
        const val ARCHIVE_LIST = """{"responseHeader":{"status":0},"response":{"docs":[
            {"identifier":"AboutBan1935","title":"About Bananas","year":1935,
             "licenseurl":"http://creativecommons.org/licenses/publicdomain/"}]}}"""
    }
}
