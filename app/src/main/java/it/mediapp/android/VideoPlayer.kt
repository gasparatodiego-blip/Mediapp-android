package it.mediapp.android

import android.os.Build
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.delay
import okhttp3.OkHttpClient

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
internal fun VideoPlayer(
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
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(15_000, 45_000, 1_500, 3_000)
            .setTargetBufferBytes(32 * 1024 * 1024)
            .setPrioritizeTimeOverSizeThresholds(false)
            .build()
        ExoPlayer.Builder(context)
            .setLoadControl(loadControl)
            .setHandleAudioBecomingNoisy(true)
            .build().apply {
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
    var tracks by remember(player) { mutableStateOf(Tracks.EMPTY) }
    var selection by remember(player) { mutableStateOf(player.trackSelectionParameters) }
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

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int,
            ) {
                if (reason == Player.DISCONTINUITY_REASON_SEEK) savePosition()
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
                tracks = player.currentTracks
                selection = player.trackSelectionParameters
                isPlaying = player.isPlaying
                isBuffering = player.playWhenReady && player.playbackState == Player.STATE_BUFFERING
            }
        }
        var resumeInForeground = !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> {
                    resumeInForeground = player.playWhenReady && !completed
                    savePosition()
                    player.pause()
                }
                Lifecycle.Event.ON_RESUME -> {
                    if (resumeInForeground) player.play()
                    resumeInForeground = false
                }
                else -> Unit
            }
        }
        player.addListener(listener)
        player.playWhenReady = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        player.prepare()
        lifecycle.addObserver(observer)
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
                setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                contentDescription = viewContext.getString(R.string.player_description)
            }
        },
        update = { it.player = player },
        onRelease = { it.player = null },
    )
    if (isBuffering && slowBuffering) Text(stringResource(R.string.slow_buffering))
    PlayerTrackControls(tracks, selection) { player.trackSelectionParameters = it }
}
