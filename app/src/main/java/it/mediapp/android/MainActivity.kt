package it.mediapp.android

import android.content.Intent
import android.os.Bundle
import android.view.Window
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.launch
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.OkHttpClient

@androidx.annotation.OptIn(UnstableApi::class)
class MainActivity : ComponentActivity() {
    private val client by lazy(::mediaClient)
    private val directResolver by lazy { DirectMediaResolver(client) }
    private val mediaResolver by lazy { HtmlMediaResolver(client, directResolver) }
    private val sourceProviders by lazy { publicSearchProviders(client) }
    private val sourceScanner by lazy { SourceScanner(mediaResolver) }
    private val model by lazy {
        val factory = viewModelFactory {
            initializer {
                LinkViewModel(
                    mediaResolver, directResolver, MediappLibrary(applicationContext),
                    CatalogMediaResolver(sourceProviders),
                )
            }
        }
        ViewModelProvider(this, factory)[LinkViewModel::class.java]
    }
    private val searchModel by lazy {
        val factory = viewModelFactory {
            initializer {
                SearchViewModel(SearchCoordinator(sourceProviders))
            }
        }
        ViewModelProvider(this, factory)[SearchViewModel::class.java]
    }
    private var shareRevision by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) applySharedLink(intent)
        setContent { MediappScreen(model, searchModel, sourceScanner, client, window, shareRevision) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        applySharedLink(intent)
    }

    private fun applySharedLink(intent: Intent) {
        val url = sharedUrlFromIntent(intent) ?: return
        model.edit(url.toString())
        shareRevision++
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
internal fun MediappScreen(
    model: LinkViewModel,
    searchModel: SearchViewModel,
    sourceScanner: SourceScanner,
    client: OkHttpClient,
    window: Window,
    shareRevision: Int = 0,
    webFixtureResponse: ((WebResourceRequest) -> WebResourceResponse?)? = null,
) {
    val library = requireNotNull(model.library)
    val sourceImporter = remember(client) { SourceListImporter(client) }
    val context = LocalContext.current.applicationContext
    val metadata = remember(context, client) { CatalogMetadataSession(context, client) }
    val refreshScope = rememberCoroutineScope()
    val sourceLists by library.sourceLists.collectAsStateWithLifecycle()
    var syncingLists by remember { mutableStateOf(false) }
    var failedLists by remember { mutableStateOf<Int?>(null) }
    val refreshSources: () -> Unit = {
        if (!syncingLists) {
            syncingLists = true
            refreshScope.launch {
                try {
                    val before = library.sources.value
                    failedLists = sourceImporter.refreshLists(library)
                    val refreshed = library.sources.value
                    if (refreshed != before) searchModel.resetResults()
                    searchModel.loadHomeCatalog(refreshed, refresh = true)
                } finally {
                    syncingLists = false
                }
            }
        }
    }
    LaunchedEffect(library) {
        if (library.sourceLists.value.isNotEmpty()) refreshSources()
    }
    MaterialTheme(
        colorScheme = MediaHubColors,
    ) {
        key(shareRevision) {
            val state by model.state.collectAsStateWithLifecycle()
            val homeState = rememberSaveableStateHolder()
            var showLink by rememberSaveable { mutableStateOf(shareRevision > 0 || state.input.isNotBlank()) }
            var directWebUrl by rememberSaveable { mutableStateOf<String?>(null) }
            val sources by library.sources.collectAsStateWithLifecycle()
            var scanRequested by remember { mutableStateOf(false) }
            var scanResults by remember(sources) { mutableStateOf(emptyList<SourceScanResult>()) }
            LaunchedEffect(scanRequested, sources) {
                if (scanRequested) {
                    scanResults = sourceScanner.scan(sources.filter(SavedSource::enabled))
                    scanRequested = false
                }
            }
            val openVideo: (String, (String) -> Unit) -> Unit = { url, open ->
                scanRequested = false
                directWebUrl = null
                open(url)
                showLink = true
            }
            val openLink: (String) -> Unit = { openVideo(it, model::openLink) }
            if (showLink) {
                val goHome = {
                    directWebUrl = null
                    model.edit("")
                    showLink = false
                }
                BackHandler(onBack = goHome)
                val entries by library.entries.collectAsStateWithLifecycle()
                LinkScreen(
                    state, model, client, window, goHome, entries,
                    library::toggleSaved, library::toggleFavorite,
                    directPage = directWebUrl?.let(MediaUrlPolicy::parse),
                    onLeaveDirectPage = { directWebUrl = null },
                    webFixtureResponse = webFixtureResponse,
                )
            } else {
                val entries by library.entries.collectAsStateWithLifecycle()
                val searchState by searchModel.state.collectAsStateWithLifecycle()
                val homeCatalog by searchModel.homeCatalog.collectAsStateWithLifecycle()
                LaunchedEffect(sources) { searchModel.loadHomeCatalog(sources) }
                homeState.SaveableStateProvider("home") {
                    HomeScreen(
                        library = entries,
                        sources = sources,
                        scanResults = scanResults,
                        scanning = scanRequested,
                        searchState = searchState,
                        homeCatalog = homeCatalog,
                        onRefreshHomeCatalog = refreshSources,
                        sourceLists = sourceLists,
                        syncingLists = syncingLists,
                        failedLists = failedLists,
                        onDetachSourceList = library::detachSourceList,
                        onSearch = { query -> searchModel.search(query, sources.filter(SavedSource::enabled)) },
                        onCancelSearch = searchModel::cancelSearch,
                        canBrowseCatalog = searchModel::canBrowse,
                        onBrowseCatalog = searchModel::browseCatalog,
                        artworkClient = client,
                        metadata = metadata,
                        onScan = { scanRequested = true },
                        onOpenScanResult = { openLink(it.source.url) },
                        onOpenLink = openLink,
                        onOpenCatalogLink = { openVideo(it, model::openCatalogLink) },
                        onOpenSavedLink = { openVideo(it, model::openSavedLink) },
                        onPlayDeclaredVideo = { result ->
                            scanRequested = false
                            directWebUrl = null
                            model.openDeclaredVideo(result.pageUrl.toString(), result.title)
                            showLink = true
                        },
                        onPlayEpisodes = { episodes ->
                            scanRequested = false
                            directWebUrl = null
                            model.openEpisodes(episodes)
                            showLink = true
                        },
                        onBrowseLink = { url ->
                            val page = MediaUrlPolicy.parse(url)
                            if (page == null) {
                                openLink(url)
                            } else {
                                scanRequested = false
                                val address = page.toString()
                                model.edit(address)
                                directWebUrl = address
                                showLink = true
                            }
                        },
                        onToggleFavorite = library::toggleFavorite,
                        onToggleSaved = library::toggleSaved,
                        onAddSource = { url ->
                            library.addSource(url).also { added ->
                                if (added) {
                                    scanRequested = false
                                    searchModel.resetResults()
                                }
                            }
                        },
                        onSubmitSource = { url ->
                            sourceImporter.addFromUrl(url, library).also { result ->
                                if (result is SourceAddResult.Saved && result.counts.added > 0) {
                                    scanRequested = false
                                    searchModel.resetResults()
                                }
                            }
                        },
                        onSetSourceEnabled = { url, enabled ->
                            scanRequested = false
                            library.setSourceEnabled(url, enabled)
                            searchModel.resetResults()
                        },
                        onRemoveSource = { url ->
                            scanRequested = false
                            library.removeSource(url)
                            searchModel.resetResults()
                        },
                    )
                }
            }
        }
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun LinkScreen(
    state: LinkState,
    model: LinkViewModel,
    client: OkHttpClient,
    window: Window,
    onHome: () -> Unit,
    entries: List<LibraryEntry>,
    onToggleSaved: (String, String?) -> Unit,
    onToggleFavorite: (String, String?) -> Unit,
    directPage: HttpUrl?,
    onLeaveDirectPage: () -> Unit,
    webFixtureResponse: ((WebResourceRequest) -> WebResourceResponse?)?,
) {
    val focusManager = LocalFocusManager.current
    var browserPage by remember(state.input) { mutableStateOf<HttpUrl?>(null) }
    var savedWebPage by remember(state.input) { mutableStateOf<Bundle?>(null) }
    var lastWebPage by remember(state.input) { mutableStateOf<HttpUrl?>(null) }
    var pendingPage by remember(state.input, directPage) { mutableStateOf(directPage) }
    var browserError by remember(state.input) { mutableStateOf<LinkError?>(null) }
    LaunchedEffect(state) {
        state.webFallbackPage?.let { pendingPage = it }
    }
    LaunchedEffect(pendingPage) {
        val pending = pendingPage ?: return@LaunchedEffect
        try {
            withContext(Dispatchers.IO) { client.dns.lookup(pending.host) }
            browserPage = pending
        } catch (_: BlockedMediaRequest) {
            browserError = LinkError.Blocked
        } catch (_: IOException) {
            browserError = LinkError.Network
        }
        pendingPage = null
    }
    var fullscreen by remember(state.video) { mutableStateOf(false) }
    val view = LocalView.current
    BackHandler(enabled = fullscreen) { fullscreen = false }
    if (fullscreen) {
        DisposableEffect(window, view) {
            val controller = WindowCompat.getInsetsController(window, view)
            val normalBehavior = controller.systemBarsBehavior
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
            onDispose {
                controller.systemBarsBehavior = normalBehavior
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }
    Scaffold { insets ->
        val screenModifier = Modifier.fillMaxSize().padding(insets).consumeWindowInsets(insets)
        val page = browserPage
        if (page != null) {
            WebSessionScreen(
                pageUrl = page,
                window = window,
                onDismiss = {
                    browserPage = null
                    if (directPage != null) onHome()
                },
                scanOnOpen = state.initialWebPage == page,
                fallbackMessage = if (state.initialWebPage == page) R.string.web_probe_limited
                    else state.error?.messageId?.takeIf { state.webFallbackPage == page },
                savedPage = savedWebPage,
                onSavePage = { savedWebPage = it },
                onCandidates = { candidates, title, sourcePage ->
                    if (candidates.isNotEmpty()) {
                        lastWebPage = sourcePage
                        onLeaveDirectPage()
                        model.acceptWebCandidates(candidates, title, sourcePage)
                        browserPage = null
                    }
                },
                modifier = screenModifier.imePadding(),
                fixtureResponse = webFixtureResponse,
            )
            return@Scaffold
        }
        if (directPage != null) {
            Column(
                modifier = screenModifier.padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                TextButton(onClick = onHome) { Text(stringResource(R.string.web_session_close)) }
                Text(directPage.host, style = MaterialTheme.typography.titleLarge)
                val error = browserError
                if (error == null) {
                    Text(stringResource(R.string.web_session_opening))
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                } else {
                    Text(stringResource(error.messageId), color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = {
                        browserError = null
                        pendingPage = directPage
                    }) { Text(stringResource(R.string.web_session_reload)) }
                }
            }
            return@Scaffold
        }

        val returnToPage = {
            val sourcePage = state.webSourcePage
            model.cancel()
            if (sourcePage != null) pendingPage = sourcePage
        }
        BackHandler(enabled = !fullscreen && pendingPage == null && state.webSourcePage != null) { returnToPage() }
        val scrollState = rememberScrollState()
        Column(
            modifier = if (fullscreen) {
                screenModifier.displayCutoutPadding()
            } else {
                screenModifier.imePadding().verticalScroll(scrollState).padding(24.dp)
            },
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (!fullscreen) {
                TextButton(onClick = onHome) { Text(stringResource(R.string.return_home)) }
                Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineLarge)
                Text(stringResource(R.string.link_instruction), style = MaterialTheme.typography.bodyLarge)
                OutlinedTextField(
                    value = state.input,
                    onValueChange = model::edit,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.video_url)) },
                    singleLine = true,
                    isError = state.error == LinkError.Invalid,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                )
                if (state.analyzing) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Text(stringResource(R.string.analyzing))
                    TextButton(onClick = returnToPage) { Text(stringResource(R.string.cancel)) }
                } else {
                    Button(onClick = {
                        focusManager.clearFocus()
                        browserError = null
                        if (state.retryUrl != null) model.retryPlayback() else model.analyze()
                    }) {
                        Text(stringResource(
                            if (state.retryUrl != null) R.string.retry_playback else R.string.analyze,
                        ))
                    }
                }
                val pageUrl = MediaUrlPolicy.parse(state.input)
                if (!state.analyzing && state.video == null && pageUrl != null) {
                    OutlinedButton(enabled = pendingPage == null, onClick = {
                        focusManager.clearFocus()
                        browserError = null
                        pendingPage = state.webSourcePage ?: lastWebPage ?: pageUrl
                    }) {
                        Text(stringResource(
                            if (state.error == LinkError.Playback || state.webFallbackPage != null) R.string.web_session_fallback
                            else R.string.open_web_session,
                        ))
                    }
                }
                state.title?.let { title -> Text(title, style = MaterialTheme.typography.titleLarge) }
                if (state.hasEmbeddedContent) Text(stringResource(R.string.detected_embed))
                if (pendingPage != null) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                (browserError ?: state.error)?.let { error ->
                    val message = if (browserError == null && state.initialWebPage != null) {
                        R.string.web_probe_limited
                    } else {
                        error.messageId
                    }
                    Text(stringResource(message), color = MaterialTheme.colorScheme.error)
                }
                if (!state.analyzing && state.video == null && state.candidates.isNotEmpty()) {
                    Text(stringResource(R.string.choose_source), style = MaterialTheme.typography.titleMedium)
                    state.candidates.forEachIndexed { index, candidate ->
                        OutlinedButton(
                            onClick = { model.selectCandidate(candidate) },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            val label = when (val quality = state.qualities[candidate]) {
                                VideoQuality.Original -> stringResource(R.string.source_quality_original)
                                is VideoQuality.Resolution -> stringResource(R.string.source_quality_light, quality.height)
                                null -> stringResource(R.string.source_option, index + 1, candidate.host)
                            }
                            Text(label)
                        }
                    }
                }
            }
            state.video?.let { video ->
                VideoPlayer(
                    video = video,
                    client = client,
                    modifier = if (fullscreen) {
                        Modifier.weight(1f).fillMaxWidth()
                    } else {
                        Modifier.fillMaxWidth().aspectRatio(16f / 9f)
                    },
                    initialPositionMs = model.resumePosition(state),
                    onPosition = { position, duration -> model.savePosition(state, position, duration) },
                    onCompleted = { model.playbackCompleted(state) },
                    onStarted = { model.playbackStarted(state) },
                    onError = { error ->
                        model.playbackFailed(video, playbackRetryDelayMs(error, 1) != null, classifyPlaybackFailure(error))
                    },
                )
                TextButton(onClick = {
                    focusManager.clearFocus()
                    fullscreen = !fullscreen
                }) {
                    Text(stringResource(
                        if (fullscreen) R.string.exit_fullscreen else R.string.enter_fullscreen,
                    ))
                }
                if (!fullscreen) {
                    MediappLibrary.storableUrl(state.libraryUrl)?.let { url ->
                        val entry = entries.firstOrNull { it.url == url }
                        TextButton(onClick = { onToggleSaved(url, state.title) }) {
                            Text(stringResource(if (entry?.saved == true) R.string.home_unsave else R.string.home_save))
                        }
                        TextButton(onClick = { onToggleFavorite(url, state.title) }) {
                            Text(stringResource(if (entry?.favorite == true) R.string.home_unfavorite else R.string.home_favorite))
                        }
                    }
                    if (state.candidates.size > 1) {
                        TextButton(onClick = model::chooseAnotherSource) {
                            Text(stringResource(R.string.choose_another_source))
                        }
                    }
                    TextButton(onClick = returnToPage) {
                        Text(stringResource(if (state.webSourcePage != null) R.string.web_session_return else R.string.close_player))
                    }
                }
            }
        }
    }
}

private val LinkError.messageId: Int
    get() = when (this) {
        LinkError.Invalid -> R.string.error_invalid
        LinkError.Blocked -> R.string.error_blocked
        LinkError.InvalidSource -> R.string.error_invalid_source
        LinkError.IncompatibleFormat -> R.string.error_incompatible_format
        LinkError.Unsupported -> R.string.error_unsupported
        LinkError.AccessDenied -> R.string.error_access
        LinkError.Network -> R.string.error_network
        LinkError.Playback -> R.string.error_playback
    }
