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

    @Test fun keepsPublicAlternativesWhenThePreferredArchiveFileIsUnavailable() = runBlocking {
        val paths = mutableListOf<String>()
        val client = archiveClient(paths, item(), preferredStatus = 503)
        val providers = publicSearchProviders(client)
        val direct = DirectMediaResolver(client)
        val library = MediappLibrary({ null }) { _, _ -> }
        val model = LinkViewModel(HtmlMediaResolver(client, direct), direct, library, CatalogMediaResolver(providers))
        val fallback = "https://archive.org/download/AboutBan1935/fallback.mp4".toHttpUrl()

        model.openCatalogLink(ITEM_PAGE)
        val initial = withTimeout(5_000) { model.state.first { !it.analyzing } }
        assertEquals(LinkError.Network, initial.error)
        assertEquals(listOf(DOWNLOAD.toHttpUrl(), fallback), initial.candidates)
        assertEquals(listOf("/metadata/AboutBan1935", DOWNLOAD.toHttpUrl().encodedPath), paths)

        model.selectCandidate(fallback)
        val played = withTimeout(5_000) { model.state.first { !it.analyzing } }
        assertEquals(fallback, played.video?.url)
        assertEquals(ITEM_PAGE, played.libraryUrl)
        assertEquals(fallback.encodedPath, paths.last())

        model.playbackStarted(played)
        model.savePosition(played, 12_000, 30_000)
        model.openSavedLink(ITEM_PAGE)
        val reopened = withTimeout(5_000) { model.state.first { !it.analyzing } }
        assertEquals(fallback, reopened.video?.url)
        assertEquals(12_000L, model.resumePosition(reopened))
    }

    @Test fun aSavedNonPrelingerItemCanStillUseTheGenericResolver() = runBlocking {
        val paths = mutableListOf<String>()
        val client = archiveClient(paths, item(collection = "other"))
        val providers = publicSearchProviders(client)
        val direct = DirectMediaResolver(client)
        val genericPage = object : MediaResolver {
            override suspend fun resolve(url: okhttp3.HttpUrl): MediaResolution {
                assertEquals(ITEM_PAGE.toHttpUrl(), url)
                return MediaResolution.Video(DOWNLOAD.toHttpUrl(), MediaFormat.MP4)
            }
        }
        val model = LinkViewModel(genericPage, direct, catalogResolver = CatalogMediaResolver(providers))

        model.openSavedLink(ITEM_PAGE)
        val reopened = withTimeout(5_000) { model.state.first { !it.analyzing } }

        assertEquals(DOWNLOAD.toHttpUrl(), reopened.video?.url)
        assertEquals(listOf("/metadata/AboutBan1935"), paths)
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

            for (open in listOf(model::openCatalogLink, model::openSavedLink)) {
                paths.clear()
                open(ITEM_PAGE)
                val playback = withTimeout(5_000) { model.state.first { !it.analyzing } }

                assertEquals(LinkError.AccessDenied, playback.error)
                assertNull(playback.video)
                assertNull(playback.webFallbackPage)
                assertEquals(listOf("/metadata/AboutBan1935"), paths)
            }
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

    private fun archiveClient(paths: MutableList<String>, item: String, status: Int = 200, preferredStatus: Int = 200): OkHttpClient =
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
                "/download/AboutBan1935/About%20Bananas.mp4", "/download/AboutBan1935/fallback.mp4" -> {
                    checkNotNull(request.header("Range"))
                    if (path == DOWNLOAD.toHttpUrl().encodedPath) response.code(preferredStatus)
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
