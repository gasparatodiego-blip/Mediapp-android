package it.mediapp.android

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.Window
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
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Tracks
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.OkHttpClient

@androidx.annotation.OptIn(UnstableApi::class)
class MainActivity : ComponentActivity() {
    private val client by lazy(::mediaClient)
    private val directResolver by lazy { DirectMediaResolver(client) }
    private val mediaResolver by lazy { HtmlMediaResolver(client, directResolver) }
    private val sourceScanner by lazy { SourceScanner(mediaResolver) }
    private val model by lazy {
        val factory = viewModelFactory {
            initializer {
                LinkViewModel(mediaResolver, directResolver, MediappLibrary(applicationContext))
            }
        }
        ViewModelProvider(this, factory)[LinkViewModel::class.java]
    }
    private val searchModel by lazy {
        val factory = viewModelFactory {
            initializer {
                SearchViewModel(SearchCoordinator(publicSearchProviders(client)))
            }
        }
        ViewModelProvider(this, factory)[SearchViewModel::class.java]
    }
    private val library get() = requireNotNull(model.library)
    private var shareRevision by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) applySharedLink(intent)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Color(0xFFCAB3FF),
                    onPrimary = Color(0xFF28124B),
                    primaryContainer = Color(0xFF49306F),
                    onPrimaryContainer = Color(0xFFF0E6FF),
                    background = Color(0xFF100D17),
                    surface = Color(0xFF1C1728),
                    onSurface = Color(0xFFF3EDF9),
                    surfaceVariant = Color(0xFF2C233C),
                    onSurfaceVariant = Color(0xFFCBC0D9),
                ),
            ) {
                key(shareRevision) {
                    val state by model.state.collectAsStateWithLifecycle()
                    val homeState = rememberSaveableStateHolder()
                    var showLink by rememberSaveable { mutableStateOf(shareRevision > 0 || state.input.isNotBlank()) }
                    val sources by library.sources.collectAsStateWithLifecycle()
                    var scanRequested by remember { mutableStateOf(false) }
                    var scanResults by remember(sources) { mutableStateOf(emptyList<SourceScanResult>()) }
                    LaunchedEffect(scanRequested, sources) {
                        if (scanRequested) {
                            scanResults = sourceScanner.scan(sources)
                            scanRequested = false
                        }
                    }
                    val openLink: (String) -> Unit = { url ->
                        scanRequested = false
                        model.openLink(url)
                        showLink = true
                    }
                    if (showLink) {
                        val goHome = {
                            model.edit("")
                            showLink = false
                        }
                        BackHandler(onBack = goHome)
                        val entries by library.entries.collectAsStateWithLifecycle()
                        LinkScreen(
                            state, model, client, window, goHome, entries,
                            library::toggleSaved, library::toggleFavorite,
                        )
                    } else {
                        val entries by library.entries.collectAsStateWithLifecycle()
                        val searchState by searchModel.state.collectAsStateWithLifecycle()
                        homeState.SaveableStateProvider("home") {
                            HomeScreen(
                                library = entries,
                                sources = sources,
                                scanResults = scanResults,
                                scanning = scanRequested,
                                searchState = searchState,
                                onSearch = { query -> searchModel.search(query, sources) },
                                onScan = { scanRequested = true },
                                onOpenScanResult = { openLink(it.source.url) },
                                onOpenLink = openLink,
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
private fun LinkScreen(
    state: LinkState,
    model: LinkViewModel,
    client: OkHttpClient,
    window: Window,
    onHome: () -> Unit,
    entries: List<LibraryEntry>,
    onToggleSaved: (String, String?) -> Unit,
    onToggleFavorite: (String, String?) -> Unit,
) {
    val focusManager = LocalFocusManager.current
    var browserPage by remember { mutableStateOf<HttpUrl?>(null) }
    var pendingPage by remember(state.input) { mutableStateOf<HttpUrl?>(null) }
    var browserError by remember(state.input) { mutableStateOf<LinkError?>(null) }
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
        val page = browserPage
        if (page != null) {
            WebSessionScreen(
                pageUrl = page,
                onDismiss = { browserPage = null },
                onCandidates = { candidates, title ->
                    if (candidates.isNotEmpty()) {
                        model.acceptWebCandidates(candidates, title)
                        browserPage = null
                    }
                },
                modifier = Modifier.fillMaxSize().padding(insets).consumeWindowInsets(insets).imePadding(),
            )
            return@Scaffold
        }
        val scrollState = rememberScrollState()
        val screenModifier = Modifier.fillMaxSize().padding(insets).consumeWindowInsets(insets)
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
                    TextButton(onClick = model::cancel) { Text(stringResource(R.string.cancel)) }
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
                        pendingPage = pageUrl
                    }) {
                        Text(stringResource(R.string.open_web_session))
                    }
                }
                state.title?.let { title -> Text(title, style = MaterialTheme.typography.titleLarge) }
                if (state.hasEmbeddedContent) Text(stringResource(R.string.detected_embed))
                if (pendingPage != null) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                (browserError ?: state.error)?.let { error ->
                    Text(stringResource(error.messageId), color = MaterialTheme.colorScheme.error)
                }
                if (!state.analyzing && state.video == null && state.candidates.isNotEmpty()) {
                    Text(stringResource(R.string.choose_source), style = MaterialTheme.typography.titleMedium)
                    state.candidates.forEachIndexed { index, candidate ->
                        OutlinedButton(
                            onClick = { model.selectCandidate(candidate) },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(stringResource(R.string.source_option, index + 1, candidate.host))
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
                    onError = { error -> model.playbackFailed(video, playbackRetryDelayMs(error, 1) != null) },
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
                    MediappLibrary.storableUrl(state.input)?.let { url ->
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
                    TextButton(onClick = model::cancel) { Text(stringResource(R.string.close_player)) }
                }
            }
        }
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun VideoPlayer(
    video: MediaResolution.Video,
    client: OkHttpClient,
    modifier: Modifier,
    initialPositionMs: Long,
    onPosition: (Long, Long) -> Unit,
    onCompleted: () -> Unit,
    onStarted: () -> Unit,
    onError: (PlaybackException) -> Unit,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val player = remember(video, client) {
        ExoPlayer.Builder(context).setHandleAudioBecomingNoisy(true).build().apply {
            setMediaSource(createMediaSource(video, client))
            setAudioAttributes(androidx.media3.common.AudioAttributes.DEFAULT, true)
            if (initialPositionMs > 0) seekTo(initialPositionMs)
        }
    }
    var started by remember(player) { mutableStateOf(false) }
    var completed by remember(player) { mutableStateOf(false) }
    fun savePosition() {
        if (started && !completed && player.playbackState != Player.STATE_ENDED) {
            onPosition(player.currentPosition, player.duration)
        }
    }
    var qualityLevels by remember(player) { mutableStateOf(emptyList<Int>()) }
    var isPlaying by remember(player) { mutableStateOf(false) }
    var isBuffering by remember(player) { mutableStateOf(false) }
    var slowBuffering by remember(player) { mutableStateOf(false) }
    LaunchedEffect(player, isPlaying) {
        if (!isPlaying) return@LaunchedEffect
        while (true) {
            delay(2_000)
            savePosition()
        }
    }
    LaunchedEffect(player, isBuffering) {
        slowBuffering = false
        if (isBuffering) {
            delay(8_000)
            slowBuffering = true
        }
    }
    DisposableEffect(player, lifecycle) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying && (!started || completed)) {
                    completed = false
                    started = true
                    onStarted()
                }
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (!playWhenReady) savePosition()
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED && started) {
                    completed = true
                    onCompleted()
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                savePosition()
                onError(error)
            }

            override fun onEvents(player: Player, events: Player.Events) {
                isPlaying = player.isPlaying
                isBuffering = player.playWhenReady && player.playbackState == Player.STATE_BUFFERING
            }

            override fun onTracksChanged(tracks: Tracks) {
                qualityLevels = tracks.groups.asSequence()
                    .filter { it.type == C.TRACK_TYPE_VIDEO }
                    .flatMap { group ->
                        (0 until group.length).asSequence()
                            .filter { group.isTrackSupported(it) }
                            .map { group.getTrackFormat(it).height }
                    }
                    .filter { it > 0 }.distinct().sorted().toList()
            }
        }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) {
                savePosition()
                player.pause()
            }
        }
        lifecycle.addObserver(observer)
        player.addListener(listener)
        player.playWhenReady = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        player.prepare()
        onDispose {
            lifecycle.removeObserver(observer)
            player.removeListener(listener)
            savePosition()
            player.release()
        }
    }
    AndroidView(
        modifier = modifier,
        factory = { viewContext ->
            PlayerView(viewContext).apply {
                layoutParams = android.view.ViewGroup.LayoutParams(MATCH_PARENT, MATCH_PARENT)
                if (Build.VERSION.SDK_INT == Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    setEnableComposeSurfaceSyncWorkaround(true)
                }
                this.player = player
                setShowSubtitleButton(true)
                setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                contentDescription = viewContext.getString(R.string.player_description)
            }
        },
        update = { it.player = player },
        onRelease = { it.player = null },
    )
    if (isBuffering && slowBuffering) Text(stringResource(R.string.slow_buffering))
    if (qualityLevels.size > 1) QualityPicker(player, qualityLevels)
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun QualityPicker(player: Player, levels: List<Int>) {
    var expanded by remember(player) { mutableStateOf(false) }
    var maximum by remember(player) { mutableStateOf(Int.MAX_VALUE) }
    val choose = { height: Int ->
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setMaxVideoSize(Int.MAX_VALUE, height)
            .build()
        maximum = height
        expanded = false
    }
    androidx.compose.foundation.layout.Box {
        TextButton(onClick = { expanded = true }) {
            Text(stringResource(
                R.string.quality_picker,
                if (maximum == Int.MAX_VALUE) stringResource(R.string.quality_auto)
                else stringResource(R.string.quality_max, maximum),
            ))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(text = { Text(stringResource(R.string.quality_auto)) },
                onClick = { choose(Int.MAX_VALUE) })
            levels.forEach { height ->
                DropdownMenuItem(text = { Text(stringResource(R.string.quality_max, height)) },
                    onClick = { choose(height) })
            }
        }
    }
}

private val LinkError.messageId: Int
    get() = when (this) {
        LinkError.Invalid -> R.string.error_invalid
        LinkError.Blocked -> R.string.error_blocked
        LinkError.Unsupported -> R.string.error_unsupported
        LinkError.AccessDenied -> R.string.error_access
        LinkError.Network -> R.string.error_network
        LinkError.Playback -> R.string.error_playback
    }
