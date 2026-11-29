package it.mediapp.android

import android.os.Build
import android.os.Bundle
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.consumeWindowInsets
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
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.PlayerView
import okhttp3.OkHttpClient

@androidx.annotation.OptIn(UnstableApi::class)
class MainActivity : ComponentActivity() {
    private val client by lazy(::mediaClient)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val factory = viewModelFactory {
            initializer {
                val direct = DirectMp4Resolver(client)
                LinkViewModel(HtmlMediaResolver(client, direct), direct)
            }
        }
        val model = ViewModelProvider(this, factory)[LinkViewModel::class.java]
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Color(0xFF88DDD0),
                    background = Color(0xFF12171D),
                    surface = Color(0xFF171F27),
                ),
            ) {
                val state by model.state.collectAsStateWithLifecycle()
                LinkScreen(state, model, client)
            }
        }
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun LinkScreen(state: LinkState, model: LinkViewModel, client: OkHttpClient) {
    val focusManager = LocalFocusManager.current
    Scaffold { insets ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(insets)
                .consumeWindowInsets(insets)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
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
                    model.analyze()
                }) {
                    Text(stringResource(R.string.analyze))
                }
            }
            state.error?.let { error ->
                Text(stringResource(error.messageId), color = MaterialTheme.colorScheme.error)
            }
            if (!state.analyzing && state.candidates.isNotEmpty()) {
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
            state.video?.let { video ->
                VideoPlayer(video, client) { model.playbackFailed(video) }
                TextButton(onClick = model::cancel) { Text(stringResource(R.string.close_player)) }
            }
        }
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun VideoPlayer(video: MediaResolution.Mp4, client: OkHttpClient, onError: () -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val player = remember(video, client) {
        ExoPlayer.Builder(context).build().apply {
            val item = MediaItem.Builder().setUri(video.url.toString()).setMimeType(MimeTypes.VIDEO_MP4).build()
            val dataSource = OkHttpDataSource.Factory(client)
            setMediaSource(ProgressiveMediaSource.Factory(dataSource).createMediaSource(item))
            setAudioAttributes(androidx.media3.common.AudioAttributes.DEFAULT, true)
        }
    }
    DisposableEffect(player, lifecycle) {
        val listener = object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) = onError()
        }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) player.pause()
        }
        lifecycle.addObserver(observer)
        player.addListener(listener)
        player.playWhenReady = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        player.prepare()
        onDispose {
            lifecycle.removeObserver(observer)
            player.removeListener(listener)
            player.release()
        }
    }
    AndroidView(
        modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f),
        factory = { viewContext ->
            PlayerView(viewContext).apply {
                layoutParams = android.view.ViewGroup.LayoutParams(MATCH_PARENT, MATCH_PARENT)
                if (Build.VERSION.SDK_INT == Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    setEnableComposeSurfaceSyncWorkaround(true)
                }
                this.player = player
                contentDescription = viewContext.getString(R.string.player_description)
            }
        },
        update = { it.player = player },
        onRelease = { it.player = null },
    )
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
