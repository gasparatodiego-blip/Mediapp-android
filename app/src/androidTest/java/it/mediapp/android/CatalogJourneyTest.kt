package it.mediapp.android

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Process
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceResponse
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.printToString
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetAddress
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@androidx.annotation.OptIn(UnstableApi::class)
class CatalogJourneyTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun addsAListAndASingleSourceThenPlaysFromTheImportedCatalog() {
        val window = compose.activity.window
        val library = MediappLibrary({ null }) { _, _ -> }
        val client = fixtureClient()
        val direct = DirectMediaResolver(client)
        val resolver = HtmlMediaResolver(client, direct)
        val providers = publicSearchProviders(client)
        val search = SearchViewModel(SearchCoordinator(providers))
        val link = LinkViewModel(resolver, direct, library, CatalogMediaResolver(providers))
        compose.setContent { MediappScreen(link, search, SourceScanner(resolver), client, window) }

        val sourcesTab = hasAnyAncestor(hasTestTag("mediapp_bottom_navigation")) and hasText(label(R.string.home_tab_sources))
        compose.onNode(sourcesTab).performClick()
        val content = compose.onNodeWithTag("mediapp_screen_content")
        val sourceField = hasSetTextAction() and hasText(label(R.string.home_source_url))
        content.performScrollToNode(sourceField)
        compose.onNode(sourceField).performTextInput("https://lists.example/raw/example")
        val addButton = label(R.string.home_submit_source)
        content.performScrollToNode(hasText(addButton))
        compose.onNodeWithText(addButton).performClick()
        compose.waitUntil(20_000) { library.sources.value.size == 2 }
        assertEquals(
            listOf("https://archive.org/details/prelinger", "https://commons.wikimedia.org/"),
            library.sources.value.map(SavedSource::url),
        )
        val summary = compose.activity.getString(R.string.home_import_sources_result, 2, 1, 0, 0)
        content.performScrollToNode(hasText(summary))
        compose.onNodeWithText(summary).assertExists()
        compose.onNodeWithText("Importa lista da URL").assertDoesNotExist()

        content.performScrollToNode(sourceField)
        compose.onNode(sourceField).performTextInput("https://publisher.example/serie.json")
        content.performScrollToNode(hasText(addButton))
        compose.onNodeWithText(addButton).performClick()
        compose.waitUntil(20_000) { library.sources.value.size == 3 }
        assertEquals("https://publisher.example/serie.json", library.sources.value.last().url)
        content.performScrollToNode(hasText(label(R.string.home_source_added)))
        compose.onNodeWithText(label(R.string.home_source_added)).assertExists()

        val homeTab = hasAnyAncestor(hasTestTag("mediapp_bottom_navigation")) and hasText(label(R.string.home_tab_start))
        compose.onNode(homeTab).performClick()
        val homeSource = hasAnyAncestor(hasTestTag("home_saved_sources")) and hasText("archive.org")
        content.performScrollToNode(homeSource)
        compose.onNode(homeSource).assertIsDisplayed().performClick()
        awaitCatalog(search, TITLE)
        val card = hasTestTag("remote-search-result:$PAGE")
        content.performScrollToNode(card)
        compose.onNode(hasAnyAncestor(card) and hasText(TITLE)).performClick()
        compose.onNodeWithText(label(R.string.search_catalog_play)).performClick()
        awaitPlayback(link, TITLE)
        assertEquals(PAGE, link.state.value.libraryUrl)
    }

    @Test fun homeUsesOnlyEnabledSavedSources() {
        val window = compose.activity.window
        val library = MediappLibrary({ null }) { _, _ -> }
        val unsupported = "https://unsupported.example/"
        val disabled = "https://archive.org/details/prelinger"
        val empty = "https://catalog.example/empty.json"
        val offline = "https://catalog.example/offline.json"
        check(library.addSource(unsupported))
        check(library.addSource(disabled))
        check(library.addSource(empty))
        check(library.addSource(offline))
        library.setSourceEnabled(disabled, false)
        val oldTitle = "Video già visto da una fonte disattivata"
        library.record(PAGE, oldTitle, "media")
        library.updateResume(PAGE, "media", 12_000, 30_000)

        val requests = ConcurrentLinkedQueue<String>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests.add(request.url.toString())
            val body = when (request.url.toString()) {
                empty -> """{"version":"https://jsonfeed.org/version/1.1","items":[]}"""
                    .toResponseBody("application/feed+json".toMediaType())
                unsupported -> "<html><title>Sito senza feed</title></html>".toResponseBody("text/html".toMediaType())
                else -> throw IOException("Fixture unavailable")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("Fixture")
                .body(body).build()
        }.build()
        val direct = DirectMediaResolver(client)
        val resolver = HtmlMediaResolver(client, direct)
        val providers = publicSearchProviders(client)
        val search = SearchViewModel(SearchCoordinator(providers))
        val link = LinkViewModel(resolver, direct, library, CatalogMediaResolver(providers))
        compose.setContent { MediappScreen(link, search, SourceScanner(resolver), client, window) }

        compose.waitUntil(MILESTONE_TIMEOUT_MS) { search.homeCatalog.value.sourceReports.size == 3 }
        val state = search.homeCatalog.value
        assertEquals(
            mapOf(unsupported to SearchSourceStatus.Unsupported, empty to SearchSourceStatus.Empty,
                offline to SearchSourceStatus.NetworkError),
            state.sourceReports.associate { it.source.url to it.status },
        )
        assertTrue(state.results.isEmpty())
        assertEquals(setOf(empty, offline, unsupported), requests.toSet())
        compose.onNodeWithTag("home_hero").assertDoesNotExist()
        compose.onNodeWithText(oldTitle).assertDoesNotExist()
        assertEquals(12_000L, library.entry(PAGE)?.positionMs)
        val content = compose.onNodeWithTag("mediapp_screen_content")
        val missingAdapter = hasText(label(R.string.home_catalog_source_unsupported))
        compose.onNode(missingAdapter).assertDoesNotExist()
        val sourcesTab = hasAnyAncestor(hasTestTag("mediapp_bottom_navigation")) and hasText(label(R.string.home_tab_sources))
        compose.onNode(sourcesTab).performClick()
        content.performScrollToNode(missingAdapter)
        compose.onNode(missingAdapter).assertIsDisplayed()
    }

    @Test fun discoversRssFromASavedWebsiteAndPlaysItsEnclosure() =
        playVideoFromDeclaredFeed("rss-demo", "Video RSS di collaudo")

    @Test fun discoversAtomFromASavedWebsiteAndPlaysItsSecondEnclosure() =
        playVideoFromDeclaredFeed("atom-demo", "Video Atom di collaudo · Clip completa", "Video Atom di collaudo · Anteprima")

    private fun playVideoFromDeclaredFeed(path: String, title: String, otherClip: String? = null) {
        val window = compose.activity.window
        val library = MediappLibrary({ null }) { _, _ -> }
        val source = "https://publisher.example/$path"
        val client = fixtureClient()
        // Load the XML parser on slow emulators before measuring the catalog through Compose.
        val feed = runBlocking {
            withTimeout(MILESTONE_TIMEOUT_MS) { RssCatalogProvider(client).browse(source.toHttpUrl()) }
        }
        val expectedTitles = listOfNotNull(otherClip, title, "Episodio sul sito")
        assertEquals(expectedTitles, feed.map { it.title })
        val direct = DirectMediaResolver(client)
        val resolver = HtmlMediaResolver(client, direct)
        val providers = publicSearchProviders(client)
        val search = SearchViewModel(SearchCoordinator(providers))
        val link = LinkViewModel(resolver, direct, library, CatalogMediaResolver(providers))
        compose.setContent { MediappScreen(link, search, SourceScanner(resolver), client, window) }
        // Add the source after the first composition so a cold emulator isn't loading both at once.
        compose.runOnIdle { check(library.addSource(source)) }
        compose.waitUntil(MILESTONE_TIMEOUT_MS) {
            search.homeCatalog.value.run { sourceReports.isNotEmpty() && !loading }
        }
        val catalog = search.homeCatalog.value
        assertEquals(catalog.sourceReports.toString(), expectedTitles, catalog.results.map { it.title })
        assertTrue(catalog.results.any { it.webPage })
        assertTrue(catalog.results.any { it.directVideo })
        assertTrue(search.canBrowse(library.sources.value.single()))

        val content = compose.onNodeWithTag("mediapp_screen_content")
        val shelf = hasTestTag("home-source-shelf:$source")
        content.performScrollToNode(shelf)
        compose.onNode(hasAnyAncestor(shelf) and hasText(label(R.string.home_see_all))).assertIsDisplayed()
        if (otherClip != null) {
            val clip = hasTestTag("home-poster:https://publisher.example/fixture.mp4")
            compose.onNode(clip).performClick()
            compose.onNode(hasAnyAncestor(isDialog()) and hasText(label(R.string.search_catalog_play))).performClick()
        } else {
            val page = hasTestTag("home-poster:https://publisher.example/episodes/42")
            content.performScrollToNode(page)
            compose.onNode(page).performClick()
            compose.onNode(hasAnyAncestor(isDialog()) and hasText(label(R.string.web_session_watch_in_app))).assertIsDisplayed()
            compose.onNodeWithText(label(R.string.search_catalog_close)).performClick()
            content.performScrollToNode(hasTestTag("home_hero"))
            compose.onNode(hasAnyAncestor(hasTestTag("home_hero")) and hasText(label(R.string.search_catalog_play)))
                .performClick()
        }
        awaitPlayback(link, title)
        assertEquals("https://publisher.example/fixture.mp4", link.state.value.libraryUrl)
    }

    @Test fun enrichesASourceTitleWithoutChangingPlayback() {
        val window = compose.activity.window
        val library = MediappLibrary({ null }) { _, _ -> }
        check(library.addSource("https://archive.org/details/prelinger"))
        val client = fixtureClient()
        val settings = CatalogMetadataSession(compose.activity, client)
        check(settings.saveToken(TMDB_FIXTURE_TOKEN))
        try {
            val direct = DirectMediaResolver(client)
            val resolver = HtmlMediaResolver(client, direct)
            val providers = publicSearchProviders(client)
            val search = SearchViewModel(SearchCoordinator(providers))
            val link = LinkViewModel(resolver, direct, library, CatalogMediaResolver(providers))
            compose.setContent { MediappScreen(link, search, SourceScanner(resolver), client, window) }
            compose.waitUntil(MILESTONE_TIMEOUT_MS) { search.homeCatalog.value.results.isNotEmpty() }
            val poster = hasTestTag("home-poster:$PAGE")
            compose.onNodeWithTag("mediapp_screen_content").performScrollToNode(poster)
            compose.onNode(poster).performClick()
            val overview = compose.onNodeWithText("Trama arricchita da TMDB")
            compose.waitUntil(MILESTONE_TIMEOUT_MS) { runCatching { overview.fetchSemanticsNode() }.isSuccess }
            overview.performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("Attrice di prova · Personaggio").performScrollTo().assertIsDisplayed()
            compose.onNode(hasAnyAncestor(isDialog()) and hasText(label(R.string.search_catalog_play))).performClick()
            awaitPlayback(link, TITLE)
            assertEquals(PAGE, link.state.value.libraryUrl)
        } finally {
            settings.clearToken()
        }
    }

    @Test fun opensTmdbTrailerInMediappBrowser() {
        val window = compose.activity.window
        val library = MediappLibrary({ null }) { _, _ -> }
        check(library.addSource("https://archive.org/details/prelinger"))
        val client = fixtureClient().newBuilder()
            .dns(object : Dns {
                override fun lookup(hostname: String): List<InetAddress> =
                    listOf(InetAddress.getByAddress(byteArrayOf(93, 1, 1, 1)))
            })
            .build()
        val settings = CatalogMetadataSession(compose.activity, client)
        check(settings.saveToken(TMDB_FIXTURE_TOKEN))
        try {
            val direct = DirectMediaResolver(client)
            val resolver = HtmlMediaResolver(client, direct)
            val providers = publicSearchProviders(client)
            val search = SearchViewModel(SearchCoordinator(providers))
            val link = LinkViewModel(resolver, direct, library, CatalogMediaResolver(providers))
            compose.setContent { MediappScreen(link, search, SourceScanner(resolver), client, window) }
            compose.waitUntil(MILESTONE_TIMEOUT_MS) { search.homeCatalog.value.results.isNotEmpty() }
            val poster = hasTestTag("home-poster:$PAGE")
            compose.onNodeWithTag("mediapp_screen_content").performScrollToNode(poster)
            compose.onNode(poster).performClick()
            val trailer = compose.onNodeWithText("Trailer di collaudo")
            compose.waitUntil(MILESTONE_TIMEOUT_MS) { runCatching { trailer.fetchSemanticsNode() }.isSuccess }
            trailer.performScrollTo().performClick()
            val close = compose.onNodeWithText(label(R.string.web_session_close))
            compose.waitUntil(MILESTONE_TIMEOUT_MS) { runCatching { close.fetchSemanticsNode() }.isSuccess }
            close.assertIsDisplayed()
            compose.onNodeWithText("www.youtube.com").assertIsDisplayed()
            assertEquals("https://www.youtube.com/watch?v=abcdefghi_1", link.state.value.input)
        } finally {
            settings.clearToken()
        }
    }

    @Test fun distinguishesHtmlVideoFormatsAndRetriesTheSelectedWebm() {
        val url = "https://publisher.example/formats-demo.html"
        val title = "Video WebM autorizzato"
        val window = compose.activity.window
        val library = MediappLibrary({ null }) { _, _ -> }
        val client = fixtureClient(failFirstGenericWebm = true)
        val direct = DirectMediaResolver(client)
        val resolver = HtmlMediaResolver(client, direct)
        val providers = publicSearchProviders(client)
        val search = SearchViewModel(SearchCoordinator(providers))
        val link = LinkViewModel(resolver, direct, library, CatalogMediaResolver(providers))
        link.edit(url)
        compose.setContent { MediappScreen(link, search, SourceScanner(resolver), client, window) }

        compose.onNodeWithText(label(R.string.analyze)).performScrollTo().performClick()
        val host = "publisher.example"
        val webm = compose.activity.getString(R.string.source_option_with_format, 2, "WebM", host)
        val mp4 = compose.activity.getString(R.string.source_option_with_format, 1, "MP4", host)
        val unknown = compose.activity.getString(R.string.source_option, 3, host)
        val webmButton = compose.onNodeWithText(webm)
        compose.waitUntil(MILESTONE_TIMEOUT_MS) { runCatching { webmButton.fetchSemanticsNode() }.isSuccess }
        compose.onNodeWithText(mp4).assertExists()
        compose.onNodeWithText(unknown).assertExists()
        webmButton.performScrollTo().performClick()
        val retry = compose.onNodeWithText(label(R.string.retry_playback))
        compose.waitUntil(MILESTONE_TIMEOUT_MS) { runCatching { retry.fetchSemanticsNode() }.isSuccess }
        compose.onNodeWithText(label(R.string.error_network)).assertExists()
        compose.onNodeWithText(mp4).assertExists()
        retry.performScrollTo().performClick()
        awaitPlayback(link, title)
        assertEquals(MediaFormat.WEBM, link.state.value.video?.format)
        assertEquals("https://publisher.example/generic.webm", link.state.value.video?.url.toString())
        assertEquals(url, link.state.value.libraryUrl)
    }

    @Test fun recoversNativePlaybackAfterTheWebPageTimesOut() {
        val url = "https://publisher.example/webm-demo.html"
        val window = compose.activity.window
        val library = MediappLibrary({ null }) { _, _ -> }
        val client = fixtureClient().newBuilder()
            .dns(object : Dns {
                override fun lookup(hostname: String): List<InetAddress> =
                    listOf(InetAddress.getByAddress(byteArrayOf(93, 1, 1, 1)))
            }).build()
        val direct = DirectMediaResolver(client)
        val resolver = HtmlMediaResolver(client, direct)
        val search = SearchViewModel(SearchCoordinator(publicSearchProviders(client)))
        val link = LinkViewModel(resolver, direct, library)
        val releasePage = CountDownLatch(1)
        link.edit(url)
        compose.setContent {
            MediappScreen(link, search, SourceScanner(resolver), client, window, webFixtureResponse = { request ->
                if (request.isForMainFrame && request.url.toString() == url) {
                    releasePage.await(90, TimeUnit.SECONDS)
                    WebResourceResponse("text/html", "UTF-8", "<title>Pagina fixture</title>".byteInputStream())
                } else null
            })
        }
        try {
            compose.onNodeWithText(label(R.string.open_web_session)).performScrollTo().performClick()
            val scan = compose.onNodeWithText(label(R.string.web_session_scan))
            compose.waitUntil(MILESTONE_TIMEOUT_MS) { runCatching { scan.fetchSemanticsNode() }.isSuccess }
            compose.mainClock.advanceTimeBy(26_000)
            val timedOut = compose.onNodeWithText(label(R.string.web_session_page_timeout))
            try {
                compose.waitUntil(MILESTONE_TIMEOUT_MS) { runCatching { timedOut.fetchSemanticsNode() }.isSuccess }
            } catch (timeout: ComposeTimeoutException) {
                throw AssertionError(compose.onRoot().printToString(), timeout)
            }
            timedOut.assertIsDisplayed()
            compose.onNodeWithText(label(R.string.web_session_reload)).assertIsDisplayed()
            compose.onNodeWithText(label(R.string.web_session_analyze_without_browser)).assertIsDisplayed().performClick()
            awaitPlayback(link, "Video WebM autorizzato")
            assertEquals(MediaFormat.WEBM, link.state.value.video?.format)
            assertEquals(url, link.state.value.libraryUrl)
        } finally {
            releasePage.countDown()
        }
    }

    @Test fun opensCatalogEpisodeAndRecoversPlaybackAfterRendererExit() {
        val window = compose.activity.window
        val library = MediappLibrary({ null }) { _, _ -> }
        val catalogUrl = "https://publisher.example/catalog".toHttpUrl()
        check(library.addSource(catalogUrl.toString()))
        val client = fixtureClient().newBuilder()
            .dns(object : Dns {
                override fun lookup(hostname: String): List<InetAddress> =
                    listOf(InetAddress.getByAddress(byteArrayOf(93, 1, 1, 1)))
            }).build()
        val direct = DirectMediaResolver(client)
        val resolver = HtmlMediaResolver(client, direct)
        val episode = "https://publisher.example/episodes/42".toHttpUrl()
        val providers = listOf(object : CatalogProvider {
            override fun supports(source: HttpUrl) = supportsCatalog(source)
            override fun supportsCatalog(source: HttpUrl) = source == catalogUrl
            override suspend fun search(source: HttpUrl, query: String) = browse(source)
            override suspend fun browse(source: HttpUrl) =
                listOf(SearchResult("Episodio sul sito", episode, webPage = true))
        })
        val search = SearchViewModel(SearchCoordinator(providers))
        val link = LinkViewModel(resolver, direct, library, CatalogMediaResolver(providers))
        val url = episode.toString()
        val title = "Pagina episodio di collaudo"
        compose.setContent {
            MediappScreen(link, search, SourceScanner(resolver), client, window, webFixtureResponse = { request ->
                if (request.url.toString() == url && request.isForMainFrame) {
                    val html = "<html><head><title>$title</title></head><body>Episodio</body></html>"
                    WebResourceResponse("text/html", "UTF-8", ByteArrayInputStream(html.toByteArray()))
                } else null
            })
        }
        compose.waitUntil(MILESTONE_TIMEOUT_MS) { search.homeCatalog.value.sourceReports.isNotEmpty() }
        val catalog = search.homeCatalog.value
        assertEquals("Esito catalogo: ${catalog.sourceReports}", url, catalog.results.singleOrNull()?.pageUrl.toString())
        assertTrue(catalog.results.single().webPage)
        compose.onNodeWithTag("mediapp_screen_content").performScrollToNode(hasTestTag("home_hero"))
        val watch = compose.onNodeWithText(label(R.string.web_session_watch_in_app))
        watch.assertIsDisplayed().performClick()
        val scan = compose.onNodeWithText(label(R.string.web_session_scan))
        compose.waitUntil(MILESTONE_TIMEOUT_MS) { runCatching { scan.fetchSemanticsNode() }.isSuccess }
        compose.onNodeWithText(episode.host).assertIsDisplayed()
        scan.assertIsDisplayed()
        assertEquals(url, link.state.value.input)
        compose.onNodeWithText(label(R.string.video_url)).assertDoesNotExist()

        compose.onNodeWithText(label(R.string.web_session_close)).performClick()
        watch.assertIsDisplayed()
        scan.assertDoesNotExist()
        compose.onNodeWithText(label(R.string.video_url)).assertDoesNotExist()

        watch.performClick()
        compose.waitUntil(MILESTONE_TIMEOUT_MS) { runCatching { scan.fetchSemanticsNode() }.isSuccess }
        val fallback = compose.onNodeWithText(label(R.string.web_session_analyze_without_browser))
        fallback.assertDoesNotExist()
        compose.runOnIdle {
            val webView = requireNotNull(findWebView(window.decorView))
            val exit = object : RenderProcessGoneDetail() {
                override fun didCrash() = true
                override fun rendererPriorityAtExit() = WebView.RENDERER_PRIORITY_BOUND
            }
            assertTrue(webView.webViewClient.onRenderProcessGone(webView, exit))
        }
        compose.onNodeWithText(label(R.string.web_session_reload)).assertIsDisplayed()
        fallback.assertIsDisplayed().performClick()
        awaitPlayback(link, "Video WebM autorizzato")
        assertEquals(MediaFormat.WEBM, link.state.value.video?.format)
        assertEquals(url, link.state.value.libraryUrl)
    }

    @Test fun showsSavedCatalogArtworkAndPlaysFromHome() {
        val window = compose.activity.window
        val library = MediappLibrary({ null }) { _, _ -> }
        check(library.addSource("https://archive.org/details/prelinger"))
        val client = fixtureClient()
        val direct = DirectMediaResolver(client)
        val resolver = HtmlMediaResolver(client, direct)
        val providers = publicSearchProviders(client)
        val search = SearchViewModel(SearchCoordinator(providers))
        val link = LinkViewModel(resolver, direct, library, CatalogMediaResolver(providers))
        compose.setContent { MediappScreen(link, search, SourceScanner(resolver), client, window) }

        compose.waitUntil(MILESTONE_TIMEOUT_MS) { search.homeCatalog.value.results.any { it.pageUrl.toString() == PAGE } }
        val card = hasTestTag("home-poster:$PAGE")
        compose.onNodeWithTag("mediapp_screen_content").performScrollToNode(card)
        val poster = compose.onNode(
            hasAnyAncestor(card) and hasTestTag("catalog_poster_image"), useUnmergedTree = true,
        )
        compose.waitUntil(MILESTONE_TIMEOUT_MS) { runCatching { poster.fetchSemanticsNode() }.isSuccess }
        poster.assertIsDisplayed()
        compose.onNode(card).assertIsDisplayed().performClick()
        compose.onNodeWithText("Trama di collaudo").assertExists()
        compose.onNode(hasAnyAncestor(isDialog()) and hasText(label(R.string.search_catalog_play))).performClick()
        awaitPlayback(link, TITLE)
        assertEquals(listOf("https://archive.org/details/prelinger"), library.sources.value.map(SavedSource::url))
    }

    @Test fun playsAnArchiveAlternativeAfterThePreferredFileFails() {
        val window = compose.activity.window
        val library = MediappLibrary({ null }) { _, _ -> }
        check(library.addSource("https://archive.org/details/prelinger"))
        val client = fixtureClient().newBuilder().apply {
            interceptors().add(0, Interceptor { chain ->
                val request = chain.request()
                val response = Response.Builder().request(request).protocol(Protocol.HTTP_1_1).message("Fixture")
                when (request.url.encodedPath) {
                    "/metadata/phase6-film" -> {
                        val item = ARCHIVE_ITEM.replace("\"files\":[", "\"files\":[{\"name\":\"fallback.mp4\",\"format\":\"512Kb MPEG4\"},")
                        response.code(200).body(item.toResponseBody("application/json".toMediaType())).build()
                    }
                    "/download/phase6-film/fixture.mp4" -> response.code(503).body(ByteArray(0).toResponseBody()).build()
                    else -> chain.proceed(request)
                }
            })
        }.build()
        val direct = DirectMediaResolver(client)
        val resolver = HtmlMediaResolver(client, direct)
        val providers = publicSearchProviders(client)
        val search = SearchViewModel(SearchCoordinator(providers))
        val link = LinkViewModel(resolver, direct, library, CatalogMediaResolver(providers))
        compose.setContent { MediappScreen(link, search, SourceScanner(resolver), client, window) }

        compose.waitUntil(MILESTONE_TIMEOUT_MS) { search.homeCatalog.value.results.isNotEmpty() }
        val poster = hasTestTag("home-poster:$PAGE")
        compose.onNodeWithTag("mediapp_screen_content").performScrollToNode(poster)
        compose.onNode(poster).performClick()
        compose.onNode(hasAnyAncestor(isDialog()) and hasText(label(R.string.search_catalog_play))).performClick()

        val fallback = compose.onNodeWithText(compose.activity.getString(R.string.source_option_with_format, 2, "MP4", "archive.org"))
        compose.waitUntil(MILESTONE_TIMEOUT_MS) { runCatching { fallback.fetchSemanticsNode() }.isSuccess }
        compose.onNodeWithText(label(R.string.error_network)).assertExists()
        fallback.performScrollTo().performClick()
        awaitPlayback(link, TITLE)
        assertEquals("https://archive.org/download/phase6-film/fallback.mp4", link.state.value.video?.url.toString())
        assertEquals(PAGE, link.state.value.libraryUrl)
    }

    @Test fun playsAndResumesAnArchiveFilmFromTheSecondPage() {
        val window = compose.activity.window
        val library = MediappLibrary({ null }) { _, _ -> }
        val archive = "https://archive.org/details/prelinger"
        val archivePages = ConcurrentLinkedQueue<String>()
        val client = fixtureClient().newBuilder().apply {
            interceptors().add(0, Interceptor { chain ->
                val request = chain.request()
                if (request.url.encodedPath != "/advancedsearch.php") return@Interceptor chain.proceed(request)
                val page = checkNotNull(request.url.queryParameter("page"))
                archivePages.add(page)
                val payload = if (page == "1") {
                    val excluded = List(12) { """{"identifier":"excluded-$it","title":"Escluso"}""" }.joinToString(",")
                    """{"responseHeader":{"status":0},"response":{"start":0,"numFound":13,"docs":[$excluded]}}"""
                } else {
                    ARCHIVE_JSON.replace("\"docs\":[", "\"start\":12,\"numFound\":13,\"docs\":[")
                }
                Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("Fixture")
                    .body(payload.toResponseBody("application/json".toMediaType())).build()
            })
        }.build()
        val direct = DirectMediaResolver(client)
        val resolver = HtmlMediaResolver(client, direct)
        val providers = publicSearchProviders(client)
        val search = SearchViewModel(SearchCoordinator(providers))
        val link = LinkViewModel(resolver, direct, library, CatalogMediaResolver(providers))
        compose.setContent { MediappScreen(link, search, SourceScanner(resolver), client, window) }

        compose.runOnIdle { check(library.addSource(archive)) }
        compose.waitUntil(MILESTONE_TIMEOUT_MS) { search.homeCatalog.value.results.isNotEmpty() }
        assertEquals(listOf("1", "2"), archivePages.toList())
        val poster = hasTestTag("home-poster:$PAGE")
        compose.onNodeWithTag("mediapp_screen_content").performScrollToNode(poster)
        val picture = compose.onNode(hasAnyAncestor(poster) and hasTestTag("catalog_poster_image"), useUnmergedTree = true)
        compose.waitUntil(MILESTONE_TIMEOUT_MS) { runCatching { picture.fetchSemanticsNode() }.isSuccess }
        compose.onNode(poster).performClick()
        compose.onNodeWithText("Trama di collaudo").assertExists()
        compose.onNode(hasAnyAncestor(isDialog()) and hasText(label(R.string.search_catalog_play))).performClick()
        awaitPlayback(link, TITLE)
        val page = PAGE
        assertEquals(page, link.state.value.libraryUrl)
        compose.runOnUiThread {
            requireNotNull(playerView(window.decorView)?.player).apply {
                seekTo(8_000)
                pause()
            }
        }
        compose.waitUntil(MILESTONE_TIMEOUT_MS) { (library.entry(page)?.positionMs ?: 0) >= 8_000 }
        compose.onNodeWithText(label(R.string.return_home)).performScrollTo().performClick()
        val resume = hasTestTag("home-library:$page")
        compose.onNodeWithTag("mediapp_screen_content").performScrollToNode(resume)
        compose.onNode(resume).assertIsDisplayed().performClick()
        awaitPlayback(link, TITLE, fromPosition = 8_000)
    }

    @Test fun addsCatalogThenChoosesAndPlaysAFilm() {
        val window = compose.activity.window
        val library = MediappLibrary({ null }) { _, _ -> }
        val client = fixtureClient()
        val direct = DirectMediaResolver(client)
        val resolver = HtmlMediaResolver(client, direct)
        val providers = publicSearchProviders(client)
        val search = SearchViewModel(SearchCoordinator(providers))
        val link = LinkViewModel(resolver, direct, library, CatalogMediaResolver(providers))
        compose.setContent {
            MediappScreen(link, search, SourceScanner(resolver), client, window)
        }

        browseSource("https://archive.org/details/prelinger")
        awaitCatalog(search, TITLE)
        val card = hasTestTag("remote-search-result:$PAGE")
        compose.onNodeWithTag("mediapp_screen_content").performScrollToNode(card)
        compose.onNode(hasAnyAncestor(card) and hasText(TITLE)).performClick()
        compose.onNodeWithText("Trama di collaudo").assertExists()
        compose.onNodeWithText(label(R.string.search_catalog_play)).performClick()
        awaitPlayback(link, TITLE)
    }

    @Test fun searchesCommonsAndPlaysItsVerifiedWebm() {
        val window = compose.activity.window
        val library = MediappLibrary({ null }) { _, _ -> }
        check(library.addSource("https://commons.wikimedia.org/"))
        val client = fixtureClient()
        val direct = DirectMediaResolver(client)
        val resolver = HtmlMediaResolver(client, direct)
        val providers = publicSearchProviders(client)
        val search = SearchViewModel(SearchCoordinator(providers))
        val link = LinkViewModel(resolver, direct, library, CatalogMediaResolver(providers))
        compose.setContent { MediappScreen(link, search, SourceScanner(resolver), client, window) }

        val content = compose.onNodeWithTag("mediapp_screen_content")
        val field = hasSetTextAction() and hasText(label(R.string.search_query))
        content.performScrollToNode(field)
        compose.onNode(field).performTextInput("ripresa")
        val searchTab = hasAnyAncestor(hasTestTag("mediapp_bottom_navigation")) and hasText(label(R.string.home_tab_search))
        compose.onNode(searchTab).performClick()
        content.performScrollToNode(hasText(label(R.string.search_submit)))
        compose.onNodeWithText(label(R.string.search_submit)).performClick()
        awaitCatalog(search, COMMONS_TITLE)
        val card = hasTestTag("remote-search-result:$COMMONS_PAGE")
        content.performScrollToNode(card)
        compose.onNode(hasAnyAncestor(card) and hasText(COMMONS_TITLE)).performClick()
        compose.onNodeWithText(label(R.string.search_catalog_play)).performClick()
        awaitPlayback(link, COMMONS_TITLE)
        assertEquals(COMMONS_PAGE, link.state.value.libraryUrl)
    }

    @Test fun switchesCommonsQualityAndContinuesFromTheSavedPosition() {
        val window = compose.activity.window
        val library = MediappLibrary({ null }) { _, _ -> }
        val client = fixtureClient(includeCommonsVariant = true)
        val direct = DirectMediaResolver(client)
        val resolver = HtmlMediaResolver(client, direct)
        val providers = publicSearchProviders(client)
        val search = SearchViewModel(SearchCoordinator(providers))
        val link = LinkViewModel(resolver, direct, library, CatalogMediaResolver(providers))
        compose.setContent { MediappScreen(link, search, SourceScanner(resolver), client, window) }

        val sourcesTab = hasAnyAncestor(hasTestTag("mediapp_bottom_navigation")) and hasText(label(R.string.home_tab_sources))
        compose.onNode(sourcesTab).performClick()
        val content = compose.onNodeWithTag("mediapp_screen_content")
        val field = hasSetTextAction() and hasText(label(R.string.video_url))
        content.performScrollToNode(field)
        compose.onNode(field).performTextInput(COMMONS_PAGE)
        content.performScrollToNode(hasText(label(R.string.analyze)))
        compose.onNodeWithText(label(R.string.analyze)).performClick()
        val original = compose.onNodeWithText(label(R.string.source_quality_original))
        val lightLabel = compose.activity.getString(R.string.source_quality_light, 240)
        val light = compose.onNodeWithText(lightLabel)
        // The resolver updates LinkState asynchronously; wait for both quality choices
        // rather than asserting before the catalog result has reached Compose.
        compose.waitUntil(MILESTONE_TIMEOUT_MS) {
            runCatching { original.fetchSemanticsNode(); light.fetchSemanticsNode() }.isSuccess
        }
        original.assertExists()
        light.performScrollTo().performClick()
        awaitPlayback(link, COMMONS_TITLE)
        assertEquals(COMMONS_PAGE, link.state.value.libraryUrl)
        assertEquals(COMMONS_VARIANT_PATH, link.state.value.playbackSource?.encodedPath)
        compose.runOnUiThread {
            requireNotNull(playerView(window.decorView)?.player).apply {
                seekTo(8_000L)
                pause()
            }
        }
        compose.waitUntil(MILESTONE_TIMEOUT_MS) {
            library.entry(COMMONS_PAGE)?.positionMs?.let { it >= 8_000L } == true
        }
        compose.onNodeWithText(label(R.string.choose_another_source)).performScrollTo().performClick()
        compose.onNodeWithText(label(R.string.source_quality_original)).performScrollTo().performClick()
        compose.waitUntil(MILESTONE_TIMEOUT_MS) { link.state.value.playbackSource?.encodedPath == COMMONS_UPLOAD_PATH }
        assertTrue(link.resumePosition(link.state.value) >= 8_000L)
        awaitPlayback(link, COMMONS_TITLE, fromPosition = 8_000L)
        assertEquals(COMMONS_PAGE, link.state.value.libraryUrl)
    }

    @Test fun playsALoadedEpisodeAndReportsFailedContinuationForAMissingTitle() {
        val window = compose.activity.window
        val library = MediappLibrary({ null }) { _, _ -> }
        val source = SavedSource("https://publisher.example/partial-series")
        val client = fixtureClient().newBuilder().apply {
            interceptors().add(0, Interceptor { chain ->
                val request = chain.request()
                if (request.url.encodedPath == "/partial-series-end.json") {
                    Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(503).message("Fixture")
                        .body(ByteArray(0).toResponseBody()).build()
                } else {
                    chain.proceed(request)
                }
            })
        }.build()
        val direct = DirectMediaResolver(client)
        val resolver = HtmlMediaResolver(client, direct)
        val coordinator = SearchCoordinator(publicSearchProviders(client))
        val search = SearchViewModel(coordinator)
        val link = LinkViewModel(resolver, direct, library)
        compose.setContent { MediappScreen(link, search, SourceScanner(resolver), client, window) }

        val missing = runBlocking {
            withTimeout(MILESTONE_TIMEOUT_MS) { coordinator.search("Titolo assente", listOf(source)) }
        }
        assertEquals(SearchSourceStatus.NetworkError, missing.sources.single().status)
        compose.runOnIdle { check(library.addSource(source.url)) }
        compose.waitUntil(MILESTONE_TIMEOUT_MS) { search.homeCatalog.value.results.any { it.title == SERIES } }
        val card = hasTestTag("home-poster:https://publisher.example/serie")
        compose.onNodeWithTag("mediapp_screen_content").performScrollToNode(card)
        compose.onNode(card).performClick()
        compose.onNodeWithText(compose.activity.getString(R.string.search_catalog_episode, 1, "Prima"))
            .performClick()
        awaitPlayback(link, "Prima")
        assertEquals(MediaFormat.WEBM, link.state.value.video?.format)
    }

    @Test fun playsASecondVideoAttachmentFromTheNextJsonFeedPage() {
        val window = compose.activity.window
        val library = MediappLibrary({ null }) { _, _ -> }
        val client = fixtureClient()
        val direct = DirectMediaResolver(client)
        val resolver = HtmlMediaResolver(client, direct)
        val search = SearchViewModel(SearchCoordinator(publicSearchProviders(client)))
        val link = LinkViewModel(resolver, direct, library)
        val mediaUrl = "https://publisher.example/fixture.m4v"
        compose.setContent { MediappScreen(link, search, SourceScanner(resolver), client, window) }

        compose.runOnIdle { check(library.addSource("https://publisher.example/m4v-catalog.json")) }
        compose.waitUntil(MILESTONE_TIMEOUT_MS) { search.homeCatalog.value.results.any { it.pageUrl.toString() == mediaUrl } }
        assertEquals(
            listOf("https://publisher.example/fixture-unavailable.mp4", mediaUrl),
            search.homeCatalog.value.results.map { it.pageUrl.toString() },
        )
        val card = hasTestTag("home-poster:$mediaUrl")
        compose.onNodeWithTag("mediapp_screen_content").performScrollToNode(card)
        compose.onNode(card).performClick()
        compose.onNode(hasAnyAncestor(isDialog()) and hasText(label(R.string.search_catalog_play))).performClick()

        awaitPlayback(link, "Film M4V · Copia M4V")
        assertEquals(MediaFormat.MP4, link.state.value.video?.format)
        assertEquals(mediaUrl, link.state.value.video?.url.toString())
    }

    @Test fun retriesTheSelectedEpisodeAfterDecoderInitializationFails() {
        val window = compose.activity.window
        val library = MediappLibrary({ null }) { _, _ -> }
        val client = fixtureClient()
        val direct = DirectMediaResolver(client)
        val resolver = HtmlMediaResolver(client, direct)
        val search = SearchViewModel(SearchCoordinator(publicSearchProviders(client)))
        val link = LinkViewModel(resolver, direct, library)
        val primary = "https://publisher.example/fixture-unavailable.mp4"
        val alternative = "https://publisher.example/prima.webm".toHttpUrl()
        compose.setContent { MediappScreen(link, search, SourceScanner(resolver), client, window) }

        compose.runOnIdle { check(library.addSource("https://publisher.example/serie-varianti.json")) }
        compose.waitUntil(MILESTONE_TIMEOUT_MS) { search.homeCatalog.value.results.any { it.title == SERIES } }
        val card = hasTestTag("home-poster:https://publisher.example/serie")
        compose.onNodeWithTag("mediapp_screen_content").performScrollToNode(card)
        compose.onNode(card).performClick()
        compose.onNodeWithText(compose.activity.getString(R.string.search_catalog_episode, 1, "Prima")).performClick()
        compose.onNodeWithText(
            compose.activity.getString(R.string.source_option_with_format, 2, "WebM", alternative.host),
        ).performScrollTo().performClick()
        awaitPlayback(link, "Prima")

        val bookmark = 12_000L
        val originalPlayer = compose.runOnUiThread {
            (playerView(window.decorView)?.player as ExoPlayer).apply {
                seekTo(bookmark)
                pause()
            }
        }
        compose.waitUntil(MILESTONE_TIMEOUT_MS) { library.entry(primary)?.positionMs == bookmark }
        compose.runOnUiThread {
            originalPlayer.createMessage { _, _ ->
                throw ExoPlaybackException.createForRenderer(
                    IllegalStateException("Fixture decoder initialization failure"),
                    "Fixture decoder", 0, null, C.FORMAT_HANDLED, false,
                    PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
                )
            }.send()
        }
        compose.waitUntil(MILESTONE_TIMEOUT_MS) { link.state.value.error == LinkError.Playback }
        assertEquals(alternative, link.state.value.retryUrl)
        compose.onNodeWithText(label(R.string.retry_playback)).performScrollTo().performClick()
        compose.waitUntil(MILESTONE_TIMEOUT_MS) { link.state.value.video != null }
        val resumed = link.state.value
        assertEquals(alternative, resumed.video?.url)
        assertEquals(bookmark, link.resumePosition(resumed))
        awaitPlayback(link, "Prima", fromPosition = bookmark)
        assertTrue(compose.runOnUiThread { playerView(window.decorView)?.player !== originalPlayer })
        assertEquals(listOf("Prima", "Seconda"), library.episodeQueueFor(primary).map(CatalogEpisode::title))
    }

    @Test fun resumesAnEpisodeAlternativeFromHistory() {
        val scenario = compose.activityRule.scenario
        val phase = InstrumentationRegistry.getArguments().getString("episodeResumePhase")
        require(phase == null || phase == "save" || phase == "resume") { "Unknown episodeResumePhase: $phase" }
        val preferencesName = if (phase == null) "episode_alternative_reopen_test" else "episode_alternative_restart_test"
        val storage = compose.activity.getSharedPreferences(preferencesName, Context.MODE_PRIVATE)
        if (phase != "resume") check(storage.edit().clear().commit())
        val client = fixtureClient()
        val direct = DirectMediaResolver(client)
        val resolver = HtmlMediaResolver(client, direct)
        lateinit var search: SearchViewModel
        lateinit var library: MediappLibrary
        lateinit var link: LinkViewModel
        val primary = "https://publisher.example/fixture-unavailable.mp4"
        val alternate = "https://publisher.example/prima.webm"

        fun mountCatalog() = scenario.onActivity { activity ->
            val store = MediappLibrary({ name -> storage.getString(name, null) }) { name, value ->
                storage.edit().putString(name, value).apply()
            }
            val model = LinkViewModel(resolver, direct, store)
            val catalog = SearchViewModel(SearchCoordinator(publicSearchProviders(client)))
            library = store
            link = model
            search = catalog
            activity.setContent { MediappScreen(model, catalog, SourceScanner(resolver), client, activity.window) }
        }
        mountCatalog()

        val content = compose.onNodeWithTag("mediapp_screen_content")
        val savedPosition = if (phase == "resume") {
            val savedPid = storage.getInt("fixture_pid", 0)
            val currentPid = Process.myPid()
            assertTrue("Processo precedente: $savedPid, attuale: $currentPid", savedPid > 0 && savedPid != currentPid)
            Log.i(QA_TAG, "Ripresa in un nuovo processo: $savedPid → $currentPid")
            storage.getLong("fixture_bookmark", 0).also { assertTrue("Segnalibro assente", it >= 12_000L) }
        } else {
            compose.runOnIdle { check(library.addSource("https://publisher.example/serie-varianti.json")) }
            compose.waitUntil(MILESTONE_TIMEOUT_MS) { search.homeCatalog.value.results.any { it.title == SERIES } }
            val card = hasTestTag("home-poster:https://publisher.example/serie")
            content.performScrollToNode(card)
            compose.onNode(card).performClick()
            compose.onNodeWithText(compose.activity.getString(R.string.search_catalog_episode, 1, "Prima")).performClick()

            fun source(index: Int, format: String) = compose.onNodeWithText(
                compose.activity.getString(R.string.source_option_with_format, index, format, "publisher.example"),
            )
            source(1, "MP4").performScrollTo().performClick()
            compose.waitUntil(MILESTONE_TIMEOUT_MS) { link.state.value.error == LinkError.InvalidSource }
            source(2, "WebM").performScrollTo().performClick()
            awaitPlayback(link, "Prima")
            assertEquals(alternate, link.state.value.video?.url.toString())
            assertEquals(primary, link.state.value.libraryUrl)

            val bookmark = 12_000L
            val firstActivity = compose.activity
            compose.runOnUiThread {
                requireNotNull(playerView(firstActivity.window.decorView)?.player).apply {
                    seekTo(bookmark)
                    pause()
                }
            }
            compose.waitUntil(MILESTONE_TIMEOUT_MS) { library.entry(primary)?.positionMs?.let { it >= bookmark } == true }
            val position = requireNotNull(library.entry(primary)).positionMs
            if (phase == "save") {
                val pid = Process.myPid()
                check(storage.edit().putInt("fixture_pid", pid).putLong("fixture_bookmark", position).commit())
                Log.i(QA_TAG, "Segnalibro salvato nel processo $pid a ${position} ms")
                return
            }
            scenario.recreate()
            assertTrue(firstActivity !== compose.activity)
            mountCatalog()
            position
        }
        assertEquals(savedPosition, library.entry(primary)?.positionMs)
        assertEquals(alternate, library.episodeQueueFor(primary).first().alternatives.single().toString())

        val libraryTab = hasAnyAncestor(hasTestTag("mediapp_bottom_navigation")) and hasText(label(R.string.home_tab_library))
        compose.onNode(libraryTab).performClick()
        content.performScrollToNode(hasText(label(R.string.home_tab_history)))
        compose.onNodeWithText(label(R.string.home_tab_history)).performClick()
        content.performScrollToNode(hasText(label(R.string.home_resume)))
        compose.onNodeWithText(label(R.string.home_resume)).performClick()
        compose.waitUntil(MILESTONE_TIMEOUT_MS) { link.state.value.video != null }
        val resumed = link.state.value
        assertEquals(alternate, resumed.video?.url.toString())
        assertEquals(primary, resumed.libraryUrl)
        assertEquals(savedPosition, link.resumePosition(resumed))
        val resumedWindow = compose.activity.window
        compose.waitUntil(MILESTONE_TIMEOUT_MS) {
            compose.runOnUiThread {
                val player = playerView(resumedWindow.decorView)?.player ?: return@runOnUiThread false
                val start = player.currentPosition
                assertTrue("Posizione al collegamento del player: $start", start >= savedPosition)
                true
            }
        }
        awaitPlayback(link, "Prima", fromPosition = savedPosition)

        compose.runOnUiThread {
            requireNotNull(playerView(resumedWindow.decorView)?.player).apply { seekTo(duration - 150) }
        }
        compose.waitUntil(MILESTONE_TIMEOUT_MS) { link.state.value.title == "Seconda" }
        awaitPlayback(link, "Seconda")
        assertEquals(MediaFormat.MP4, link.state.value.video?.format)
        if (phase == "resume") check(storage.edit().remove("fixture_pid").remove("fixture_bookmark").commit())
    }

    @Test fun resumesAWebmEpisodeAndRetriesTheNextEpisodeInItsQueue() {
        val window = compose.activity.window
        val storage = compose.activity.getSharedPreferences("catalog_queue_test", Context.MODE_PRIVATE)
        storage.edit().clear().commit()
        fun library() = MediappLibrary({ name -> storage.getString(name, null) }) { name, value ->
            storage.edit().putString(name, value).apply()
        }
        val failNextEpisode = AtomicBoolean(true)
        val client = fixtureClient().newBuilder().apply {
            interceptors().add(0, Interceptor { chain ->
                val request = chain.request()
                if (request.url.encodedPath == "/seconda.mp4" && failNextEpisode.compareAndSet(true, false)) {
                    Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(503).message("Fixture")
                        .body(ByteArray(0).toResponseBody()).build()
                } else {
                    chain.proceed(request)
                }
            })
        }.build()
        val direct = DirectMediaResolver(client)
        val resolver = HtmlMediaResolver(client, direct)
        val search = SearchViewModel(SearchCoordinator(publicSearchProviders(client)))
        val originalLibrary = library()
        var revision by mutableIntStateOf(0)
        lateinit var link: LinkViewModel
        compose.setContent {
            key(revision) {
                val model = remember {
                    LinkViewModel(resolver, direct, if (revision == 0) originalLibrary else library())
                }
                link = model
                MediappScreen(model, search, SourceScanner(resolver), client, window)
            }
        }

        browseSource("https://publisher.example/serie.json")
        awaitCatalog(search, SERIES)
        val homeTab = hasAnyAncestor(hasTestTag("mediapp_bottom_navigation")) and hasText(label(R.string.home_tab_start))
        compose.onNode(homeTab).performClick()
        val card = hasTestTag("home-poster:https://publisher.example/serie")
        compose.waitUntil(MILESTONE_TIMEOUT_MS) {
            search.homeCatalog.value.results.any { it.title == SERIES }
        }
        compose.onNodeWithTag("mediapp_screen_content").performScrollToNode(card)
        compose.onNode(card).assertIsDisplayed().performClick()
        compose.onNodeWithText(compose.activity.getString(R.string.search_catalog_season, 1)).assertExists()
        compose.onNodeWithText(compose.activity.getString(R.string.search_catalog_episode, 1, "Prima"))
            .performClick()
        awaitPlayback(link, "Prima")
        assertEquals(MediaFormat.WEBM, link.state.value.video?.format)
        compose.runOnUiThread {
            requireNotNull(playerView(window.decorView)?.player).apply {
                seekTo(12_000)
                pause()
            }
        }
        compose.waitUntil(MILESTONE_TIMEOUT_MS) {
            originalLibrary.entry("https://publisher.example/prima.webm")?.positionMs?.let { it >= 12_000 } == true
        }
        compose.onNodeWithText(label(R.string.return_home)).performScrollTo().performClick()
        compose.runOnIdle {
            originalLibrary.saveEpisodeQueue(
                listOf(CatalogEpisode(1, 1, "Un’altra serie", "https://publisher.example/fixture.mp4".toHttpUrl())),
            )
            revision++
        }
        val navigation = hasAnyAncestor(hasTestTag("mediapp_bottom_navigation"))
        compose.onNode(navigation and hasText(label(R.string.home_tab_library))).performClick()
        val content = compose.onNodeWithTag("mediapp_screen_content")
        content.performScrollToNode(hasText(label(R.string.home_tab_history)))
        compose.onNodeWithText(label(R.string.home_tab_history)).performClick()
        content.performScrollToNode(hasText(label(R.string.home_resume)))
        compose.onNodeWithText(label(R.string.home_resume)).performClick()
        val resumePosition = awaitPlayback(link, "Prima")
        assertTrue("Posizione alla ripresa: $resumePosition", resumePosition >= 12_000)
        compose.runOnUiThread {
            requireNotNull(playerView(window.decorView)?.player).apply { seekTo(duration - 150) }
        }
        val retry = compose.onNodeWithText(label(R.string.retry_playback))
        compose.waitUntil(MILESTONE_TIMEOUT_MS) { runCatching { retry.fetchSemanticsNode() }.isSuccess }
        compose.onNodeWithText(label(R.string.error_network)).assertExists()
        compose.onNodeWithText("Seconda").assertExists()
        retry.performScrollTo().performClick()
        awaitPlayback(link, "Seconda")
        assertEquals(MediaFormat.MP4, link.state.value.video?.format)
    }

    @Test fun opensTheNextEpisodeFromHistoryAfterAnUnstorableQueueUpdate() {
        val window = compose.activity.window
        val storage = compose.activity.getSharedPreferences("catalog_transition_test", Context.MODE_PRIVATE)
        storage.edit().clear().commit()
        fun library() = MediappLibrary({ name -> storage.getString(name, null) }) { name, value ->
            storage.edit().putString(name, value).apply()
        }
        val previous = "https://publisher.example/prima.webm"
        val next = CatalogEpisode(1, 2, "Seconda", "https://publisher.example/seconda.mp4".toHttpUrl())
        val temporary = CatalogEpisode(1, 3, "Terza", "https://publisher.example/terza.mp4?fixture=temporary".toHttpUrl())
        library().apply {
            record(previous, "Prima")
            saveEpisodeQueue(listOf(next), previous)
            saveEpisodeQueue(listOf(next, temporary))
        }
        val client = fixtureClient()
        val direct = DirectMediaResolver(client)
        val resolver = HtmlMediaResolver(client, direct)
        val search = SearchViewModel(SearchCoordinator(publicSearchProviders(client)))
        val link = LinkViewModel(resolver, direct, library())
        compose.setContent { MediappScreen(link, search, SourceScanner(resolver), client, window) }

        val navigation = hasAnyAncestor(hasTestTag("mediapp_bottom_navigation"))
        compose.onNode(navigation and hasText(label(R.string.home_tab_library))).performClick()
        val content = compose.onNodeWithTag("mediapp_screen_content")
        content.performScrollToNode(hasText(label(R.string.home_tab_history)))
        compose.onNodeWithText(label(R.string.home_tab_history)).performClick()
        content.performScrollToNode(hasText(label(R.string.home_open_saved)))
        compose.onNodeWithText(label(R.string.home_open_saved)).performClick()

        awaitPlayback(link, "Seconda")
        assertEquals(next.videoUrl, link.state.value.video?.url)
        assertTrue(storage.all.values.none { it.toString().contains("fixture=temporary") })
    }

    @Test fun reopensTheRemainingQueueAfterCompletingAnEpisodeWithTemporarySuccessor() {
        val window = compose.activity.window
        val storage = compose.activity.getSharedPreferences("catalog_complete_transition_test", Context.MODE_PRIVATE)
        storage.edit().clear().commit()
        fun library() = MediappLibrary({ name -> storage.getString(name, null) }) { name, value ->
            storage.edit().putString(name, value).apply()
        }
        val previous = "https://publisher.example/prima.webm"
        val second = CatalogEpisode(1, 2, "Seconda", "https://publisher.example/seconda.mp4".toHttpUrl())
        val third = CatalogEpisode(1, 3, "Terza", "https://publisher.example/fixture.mp4".toHttpUrl())
        val temporary = third.copy(videoUrl = "https://publisher.example/fixture.mp4?fixture=temporary".toHttpUrl())
        val initialLibrary = library()
        initialLibrary.saveEpisodeQueue(listOf(second, third), previous)
        val client = fixtureClient()
        val direct = DirectMediaResolver(client)
        val resolver = HtmlMediaResolver(client, direct)
        val search = SearchViewModel(SearchCoordinator(publicSearchProviders(client)))
        val initial = LinkViewModel(resolver, direct, initialLibrary)
        var model by mutableStateOf(initial)
        compose.runOnUiThread { initial.openEpisodes(listOf(second, temporary)) }
        compose.setContent {
            key(model) { MediappScreen(model, search, SourceScanner(resolver), client, window) }
        }

        awaitPlayback(initial, "Seconda")
        compose.runOnUiThread { requireNotNull(playerView(window.decorView)?.player).apply { seekTo(duration - 150) } }
        compose.waitUntil(MILESTONE_TIMEOUT_MS) { initial.state.value.input == temporary.videoUrl.toString() }

        val reopened = LinkViewModel(resolver, direct, library())
        compose.runOnIdle {
            reopened.openSavedLink(previous)
            model = reopened
        }
        awaitPlayback(reopened, "Terza")
        assertEquals(third.videoUrl, reopened.state.value.video?.url)
        assertTrue(storage.all.values.none { it.toString().contains("fixture=temporary") })
    }

    private fun awaitCatalog(search: SearchViewModel, title: String) {
        try {
            compose.waitUntil(MILESTONE_TIMEOUT_MS) { search.state.value.report != null }
        } catch (timeout: ComposeTimeoutException) {
            throw AssertionError("Catalogo senza risposta. running=${search.state.value.running}", timeout)
        }
        val report = requireNotNull(search.state.value.report)
        assertTrue("Titolo assente. Stati dei provider: ${report.sources.map { it.status }}",
            report.results.any { it.title == title })
        Log.i(QA_TAG, "Catalogo disponibile: $title")
    }

    private fun awaitPlayback(link: LinkViewModel, title: String, fromPosition: Long = 250): Long {
        var position = 0L
        var diagnostic = "PlayerView assente"
        try {
            compose.waitUntil(MILESTONE_TIMEOUT_MS) {
                compose.runOnUiThread {
                    val state = link.state.value
                    check(state.error == null) { "Apertura di $title fallita: ${state.error}" }
                    val player = playerView(compose.activity.window.decorView)?.player ?: return@runOnUiThread false
                    check(player.playerError == null) { "Media3: ${player.playerError?.errorCodeName}" }
                    position = player.currentPosition
                    diagnostic = "state=${player.playbackState}, playWhenReady=${player.playWhenReady}, position=$position"
                    state.title == title && player.isPlaying && position > fromPosition
                }
            }
        } catch (timeout: ComposeTimeoutException) {
            throw AssertionError("Riproduzione di $title non avanzata. $diagnostic", timeout)
        }
        Log.i(QA_TAG, "Riproduzione avanzata: $title ($diagnostic)")
        return position
    }

    private fun browseSource(url: String) {
        compose.onNode(hasAnyAncestor(hasTestTag("mediapp_bottom_navigation")) and hasText(label(R.string.home_tab_sources)))
            .performClick()
        val content = compose.onNodeWithTag("mediapp_screen_content")
        val sourceField = hasSetTextAction() and hasText(label(R.string.home_source_url))
        content.performScrollToNode(sourceField)
        compose.onNode(sourceField).performTextInput(url)
        content.performScrollToNode(hasText(label(R.string.home_submit_source)))
        compose.onNodeWithText(label(R.string.home_submit_source)).performClick()
        content.performScrollToNode(hasText(label(R.string.search_catalog_browse)))
        compose.onNodeWithText(label(R.string.search_catalog_browse)).performClick()
    }

    @Test fun searchesTwoCatalogsAndRestoresAPlayedFavoriteFromDisk() {
        val window = compose.activity.window
        val storage = compose.activity.getSharedPreferences("catalog_journey_test", Context.MODE_PRIVATE)
        fun library() = MediappLibrary({ name -> storage.getString(name, null) }) { name, value ->
            storage.edit().putString(name, value).apply()
        }
        storage.edit().clear().commit()
        val client = fixtureClient()
        val direct = DirectMediaResolver(client)
        val resolver = HtmlMediaResolver(client, direct)
        val scanner = SourceScanner(resolver)
        val initialStore = library().apply {
            check(addSource("https://archive.org/"))
            check(addSource("https://commons.wikimedia.org/"))
        }
        val originalSearch = SearchViewModel(SearchCoordinator(publicSearchProviders(client)))
        var revision by mutableIntStateOf(0)
        compose.setContent {
            key(revision) {
                val reopened = revision != 0
                val model = remember {
                    LinkViewModel(resolver, direct, if (reopened) library() else initialStore)
                }
                val search = remember {
                    if (reopened) SearchViewModel(SearchCoordinator(publicSearchProviders(client))) else originalSearch
                }
                MediappScreen(model, search, scanner, client, window)
            }
        }

        val content = compose.onNodeWithTag("mediapp_screen_content")
        val field = hasSetTextAction() and hasText(label(R.string.search_query))
        content.performScrollToNode(field)
        compose.onNode(field).performTextInput("film")
        compose.onNode(hasAnyAncestor(hasTestTag("mediapp_bottom_navigation")) and hasText(label(R.string.home_tab_search))).performClick()
        content.performScrollToNode(hasText(label(R.string.search_submit)))
        compose.onNodeWithText(label(R.string.search_submit)).performClick()
        compose.waitUntil(10_000) {
            originalSearch.state.value.report?.sources?.count { it.status == SearchSourceStatus.Found } == 2 &&
                !originalSearch.state.value.running
        }
        assertEquals(listOf("archive.org", "commons.wikimedia.org"),
            originalSearch.state.value.report?.results?.map { it.pageUrl.host })
        assertTrue(initialStore.entries.value.isEmpty())

        val card = hasTestTag("remote-search-result:$PAGE")
        content.performScrollToNode(card)
        compose.onNode(hasAnyAncestor(card) and hasText(TITLE)).performClick()
        compose.waitUntil(15_000) {
            compose.runOnUiThread { playerView(window.decorView)?.player?.currentPosition?.let { it > 250 } == true }
        }
        compose.onNodeWithText(label(R.string.home_save)).performScrollTo().performClick()
        compose.onNodeWithText(label(R.string.home_favorite)).performScrollTo().performClick()
        compose.runOnUiThread {
            requireNotNull(playerView(window.decorView)?.player).apply {
                seekTo(12_000)
                pause()
            }
        }
        compose.waitUntil(5_000) { initialStore.entry(PAGE)?.positionMs?.let { it >= 12_000 } == true }
        compose.onNodeWithText(label(R.string.return_home)).performScrollTo().performClick()

        compose.runOnIdle { revision++ }
        for (section in listOf(R.string.home_tab_favorites, R.string.home_tab_library)) {
            compose.onNode(hasAnyAncestor(hasTestTag("mediapp_bottom_navigation")) and hasText(label(section)))
                .performClick()
            content.performScrollToNode(hasText(TITLE))
            compose.onNodeWithText(TITLE).assertExists()
        }
        content.performScrollToNode(hasText(label(R.string.home_tab_history)))
        compose.onNodeWithText(label(R.string.home_tab_history)).performClick()
        content.performScrollToNode(hasText(label(R.string.home_resume)))
        compose.onNodeWithText(label(R.string.home_resume)).performClick()
        compose.waitUntil(8_000) {
            compose.runOnUiThread {
                playerView(window.decorView)?.player?.let { it.isPlaying && it.currentPosition in 12_000L..19_999L } == true
            }
        }
        assertTrue(requireNotNull(library().entry(PAGE)).let { it.saved && it.favorite && it.watched })
    }

    private fun findWebView(view: View): WebView? {
        if (view is WebView) return view
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                findWebView(view.getChildAt(index))?.let { return it }
            }
        }
        return null
    }

    private fun playerView(view: View): PlayerView? {
        if (view is PlayerView) return view
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) playerView(view.getChildAt(index))?.let { return it }
        }
        return null
    }

    private fun label(id: Int) = compose.activity.getString(id)

    internal companion object {
        private const val QA_TAG = "MediappCatalogQA"
        private const val MILESTONE_TIMEOUT_MS = 45_000L

        fun fixtureClient(includeCommonsVariant: Boolean = false, failFirstGenericWebm: Boolean = false): OkHttpClient {
            val failWebm = AtomicBoolean(failFirstGenericWebm)
            val assets = InstrumentationRegistry.getInstrumentation().context.assets
            val media = assets.open("player-tracks.mp4").use { it.readBytes() }
            val webm = assets.open("commons-test-pattern.webm").use { it.readBytes() }
            val poster = ByteArrayOutputStream().use { output ->
                val bitmap = Bitmap.createBitmap(20, 30, Bitmap.Config.ARGB_8888)
                bitmap.eraseColor(Color.BLUE)
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)
                bitmap.recycle()
                output.toByteArray()
            }
            val commons = if (includeCommonsVariant) {
                COMMONS_JSON.replace("\"imageinfo\":", "\"videoinfo\":$COMMONS_VIDEO_INFO,\"imageinfo\":")
            } else {
                COMMONS_JSON
            }
            return OkHttpClient.Builder().addInterceptor { chain ->
                val request = chain.request()
                val url = request.url
                val response = Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("Fixture")
                if (url.encodedPath == "/generic.webm" && failWebm.compareAndSet(true, false)) {
                    return@addInterceptor response.code(503).body(ByteArray(0).toResponseBody()).build()
                }
                if (url.encodedPath == "/fixture-unavailable.mp4") {
                    return@addInterceptor response.code(404).body(ByteArray(0).toResponseBody()).build()
                }
                if (url.host == "archive.org" && url.encodedPath == "/details/prelinger" && url.query == null) {
                    return@addInterceptor response
                        .body("<title>Prelinger Archives</title>".toResponseBody("text/html".toMediaType()))
                        .build()
                }
                val body = when (url.encodedPath) {
                    "/raw/example" -> ("https://archive.org/details/prelinger\nhttps://commons.wikimedia.org/\n" +
                        "https://commons.wikimedia.org").toResponseBody("text/plain".toMediaType())
                    "/advancedsearch.php" -> ARCHIVE_JSON.toResponseBody("application/json".toMediaType())
                    "/w/api.php" -> commons.toResponseBody("application/json".toMediaType())
                    "/services/img/phase6-film" -> poster.toResponseBody("image/png".toMediaType())
                    "/details/phase6-film" -> """<title>$TITLE</title><video src="/fixture.mp4"></video>"""
                        .toResponseBody("text/html".toMediaType())
                    "/metadata/phase6-film" -> ARCHIVE_ITEM.toResponseBody("application/json".toMediaType())
                    "/formats-demo.html" -> """<title>Video WebM autorizzato</title>
                        <video preload="none">
                            <source src="/fixture.mp4" type="video/mp4">
                            <source src="/generic.webm" type="video/webm">
                            <source src="/video">
                        </video>""".toResponseBody("text/html".toMediaType())
                    "/webm-demo.html", "/episodes/42" -> """<title>Video WebM autorizzato</title>
                        <video preload="none"><source src="/prima.webm" type="video/webm; codecs=vp8"></video>"""
                        .toResponseBody("text/html".toMediaType())
                    "/atom-demo" -> """<html><head><link rel="alternate" type="application/atom+xml" href="/episodes.atom"></head></html>"""
                        .toResponseBody("text/html".toMediaType())
                    "/episodes.atom" -> {
                        val entries = if (url.queryParameter("page") == "2") """
                            <entry><title>Video Atom di collaudo</title>
                                <link rel="enclosure" type="video/webm" href="/prima.webm" title="Anteprima"/>
                                <link rel="enclosure" type="video/mp4" href="/fixture.mp4" title="Clip completa"/>
                            </entry>"""
                        else """
                            <link rel="next" href="?page=2"/>
                            <entry><title>Episodio sul sito</title><link href="/episodes/42"/></entry>"""
                        """<feed xmlns="http://www.w3.org/2005/Atom">$entries</feed>"""
                            .toResponseBody("application/atom+xml".toMediaType())
                    }
                    "/rss-demo" -> """<html><head><link rel="alternate" type="application/rss+xml" href="/episodes.rss"></head></html>"""
                        .toResponseBody("text/html".toMediaType())
                    "/episodes.rss" -> """<rss version="2.0"><channel>
                        <item><title>Video RSS di collaudo</title><enclosure type="video/mp4" url="/fixture.mp4"/></item>
                        <item><title>Episodio sul sito</title><link>/episodes/42</link>
                            <enclosure type="image/png" url="/artwork.png"/></item>
                        </channel></rss>""".toResponseBody("application/rss+xml".toMediaType())
                    "/artwork.png" -> poster.toResponseBody("image/png".toMediaType())
                    "/3/search/multi" -> {
                        check(request.header("Authorization") == "Bearer $TMDB_FIXTURE_TOKEN")
                        """{"results":[{"id":77,"media_type":"movie","title":"$TITLE","release_date":"1935-03-01"}]}"""
                            .toResponseBody("application/json".toMediaType())
                    }
                    "/3/movie/77" -> """{"id":77,"title":"$TITLE","overview":"Trama arricchita da TMDB",
                        "credits":{"cast":[{"name":"Attrice di prova","character":"Personaggio"}]},
                        "videos":{"results":[{"name":"Trailer di collaudo","type":"Trailer","site":"YouTube","key":"abcdefghi_1"}]}}"""
                        .toResponseBody("application/json".toMediaType())
                    "/partial-series" -> """<head>
                        <link rel="alternate" type="application/rss+xml" href="/partial-series-articles">
                        <link rel="alternate" type="application/feed+json" href="/partial-series-feed">
                        </head>"""
                        .toResponseBody("text/html".toMediaType())
                    "/partial-series-articles" -> """<rss><channel><item><title>Articolo</title>
                        <link>/articolo</link></item></channel></rss>""".toResponseBody("application/rss+xml".toMediaType())
                    "/partial-series-feed" -> SERIES_SECOND_PAGE.replace("serie-3.json", "partial-series-end.json")
                        .toResponseBody("application/feed+json".toMediaType())
                    "/serie.json" -> SERIES_FEED.toResponseBody("application/feed+json".toMediaType())
                    "/serie-varianti.json" -> SERIES_SECOND_PAGE.replace(
                        "\"attachments\":[",
                        "\"attachments\":[{\"url\":\"https://publisher.example/fixture-unavailable.mp4\",\"mime_type\":\"video/mp4\"},",
                    ).toResponseBody("application/feed+json".toMediaType())
                    "/serie-2.json" -> SERIES_SECOND_PAGE.toResponseBody("application/feed+json".toMediaType())
                    "/serie-3.json" -> SERIES_THIRD_PAGE.toResponseBody("application/feed+json".toMediaType())
                    "/m4v-catalog.json" -> """{"version":"https://jsonfeed.org/version/1.1","items":[],"next_url":"m4v-catalog-2.json"}"""
                        .toResponseBody("application/feed+json".toMediaType())
                    "/m4v-catalog-2.json" -> """{"version":"https://jsonfeed.org/version/1.1","items":[
                        {"id":"1","title":"Film M4V","attachments":[
                            {"url":"https://publisher.example/fixture-unavailable.mp4","mime_type":"video/mp4"},
                            {"url":"https://publisher.example/fixture.m4v","mime_type":"video/x-m4v","title":"Copia M4V"}]}
                        ]}""".toResponseBody("application/feed+json".toMediaType())
                    "/fixture.mp4", "/download/phase6-film/fixture.mp4", "/download/phase6-film/fallback.mp4",
                    "/fixture.m4v", "/prima.webm", "/generic.webm", "/seconda.mp4",
                    COMMONS_UPLOAD_PATH, COMMONS_VARIANT_PATH -> {
                        val isWebm = url.encodedPath in setOf("/prima.webm", "/generic.webm", COMMONS_UPLOAD_PATH, COMMONS_VARIANT_PATH)
                        val bytes = if (isWebm) webm else media
                        val first = request.header("Range")?.substringAfter("bytes=")?.substringBefore('-')?.toIntOrNull()
                        if (first != null) {
                            response.code(206)
                            response.header("Content-Range", "bytes $first-${bytes.lastIndex}/${bytes.size}")
                        }
                        val mime = when {
                            url.encodedPath == "/fixture.m4v" -> "video/x-m4v"
                            url.encodedPath == "/generic.webm" -> "application/octet-stream"
                            isWebm -> "video/webm"
                            else -> "video/mp4"
                        }
                        bytes.copyOfRange(first ?: 0, bytes.size).toResponseBody(mime.toMediaType())
                    }
                    else -> error("Unexpected fixture request: ${url.host}${url.encodedPath}")
                }
                response.body(body).build()
            }.build()
        }

        private const val TMDB_FIXTURE_TOKEN = "tokentest_local_fixture_only"
        const val PAGE = "https://archive.org/details/phase6-film"
        const val TITLE = "Film di collaudo"
        const val SERIES = "Serie di collaudo"
        const val SERIES_FEED = """
          {"version":"https://jsonfeed.org/version/1.1","next_url":"serie-2.json","items":[]}
        """
        private const val SERIES_SECOND_PAGE = """
          {"version":"https://jsonfeed.org/version/1.1","next_url":"serie-3.json","items":[
            {"id":"1","title":"Prima","attachments":[{"url":"https://publisher.example/prima.webm","mime_type":"video/webm; codecs=vp8"}],
             "_mediapp":{"series":{"title":"Serie di collaudo","url":"https://publisher.example/serie","season":1,"episode":1}}}
          ]}
        """
        private const val SERIES_THIRD_PAGE = """
          {"version":"https://jsonfeed.org/version/1.1","items":[
            {"id":"2","title":"Seconda","attachments":[{"url":"https://publisher.example/seconda.mp4","mime_type":"video/mp4"}],
             "_mediapp":{"series":{"title":"Serie di collaudo","url":"https://publisher.example/serie","season":2,"episode":1}}}
          ]}
        """
        const val ARCHIVE_ITEM = """
          {"metadata":{"identifier":"phase6-film","title":"Film di collaudo","mediatype":"movies",
           "collection":"prelinger","licenseurl":"https://creativecommons.org/publicdomain/zero/1.0/"},
           "files":[{"name":"fixture.mp4","format":"h.264"}]}
        """
        const val ARCHIVE_JSON = """
          {"responseHeader":{"status":0},"response":{"docs":[
            {"identifier":"phase6-film","title":"Film di collaudo","description":"<b>Trama di collaudo</b>","year":1935,
             "licenseurl":"https://creativecommons.org/publicdomain/zero/1.0/"}]}}
        """
        private const val COMMONS_TITLE = "Altra ripresa.webm"
        private const val COMMONS_PAGE = "https://commons.wikimedia.org/wiki/File:Altra_ripresa.webm"
        private const val COMMONS_UPLOAD_PATH = "/wikipedia/commons/a/ab/Altra_ripresa.webm"
        private const val COMMONS_VARIANT_PATH =
            "/wikipedia/commons/transcoded/a/ab/Altra_ripresa.webm/Altra_ripresa.webm.240p.vp9.webm"
        private const val COMMONS_VIDEO_INFO = """[{"derivatives":[{
            "src":"https://upload.wikimedia.org$COMMONS_VARIANT_PATH","type":"video/webm",
            "transcodekey":"240p.vp9.webm","height":240,"width":136
        }]}]"""
        const val COMMONS_JSON = """
          {"query":{"pages":[{"ns":6,"index":1,"title":"File:$COMMONS_TITLE",
            "canonicalurl":"$COMMONS_PAGE",
            "imageinfo":[{"mime":"video/webm","url":"https://upload.wikimedia.org$COMMONS_UPLOAD_PATH","extmetadata":{
              "Restrictions":{"value":""},"LicenseShortName":{"value":"CC0"}}}]}]}}
        """
    }
}
