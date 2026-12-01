package it.mediapp.android

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.HttpUrl

internal enum class LinkError {
    Invalid, Blocked, Unsupported, AccessDenied, Network, Playback
}

internal class LinkState(
    val input: String = "",
    val analyzing: Boolean = false,
    val video: MediaResolution.Video? = null,
    val error: LinkError? = null,
    val candidates: List<HttpUrl> = emptyList(),
    val title: String? = null,
    val hasEmbeddedContent: Boolean = false,
    val retryUrl: HttpUrl? = null,
    val playbackSource: HttpUrl? = null,
)

internal class LinkViewModel(
    private val resolver: MediaResolver,
    private val directResolver: MediaResolver = resolver,
) : ViewModel() {
    private val mutableState = MutableStateFlow(LinkState())
    val state = mutableState.asStateFlow()
    private var analysis: Job? = null
    private data class PlaybackBookmarkKey(
        val source: HttpUrl,
        val format: MediaFormat,
    )

    private val resumePositions = linkedMapOf<PlaybackBookmarkKey, Long>()

    fun edit(input: String) {
        analysis?.cancel()
        mutableState.value = LinkState(input)
    }

    fun openLink(input: String) {
        edit(input)
        analyze()
    }

    fun analyze() {
        if (mutableState.value.analyzing) return
        val input = mutableState.value.input
        val url = MediaUrlPolicy.parse(input)
        if (url == null) {
            mutableState.value = LinkState(input, error = LinkError.Invalid)
            return
        }
        mutableState.value = LinkState(input, analyzing = true)
        analysis = viewModelScope.launch {
            val discovery = resolver.resolve(url).toState(input, url)
            mutableState.value = discovery.candidates.singleOrNull()?.let {
                resolveCandidate(it, discovery)
            } ?: discovery
        }
    }

    fun selectCandidate(url: HttpUrl) {
        val state = mutableState.value
        if (state.analyzing || url !in state.candidates) return

        verifyCandidate(url, state)
    }

    fun retryPlayback() {
        val state = mutableState.value
        val url = state.retryUrl ?: return
        if (!state.analyzing) verifyCandidate(url, state)
    }

    private fun verifyCandidate(url: HttpUrl, state: LinkState) {
        mutableState.value = LinkState(state.input, analyzing = true, title = state.title)
        analysis = viewModelScope.launch {
            mutableState.value = resolveCandidate(url, state)
        }
    }

    private suspend fun resolveCandidate(url: HttpUrl, state: LinkState): LinkState {
        val result = directResolver.resolve(url).toState(state.input, url)
        return LinkState(
            state.input,
            video = result.video,
            error = result.error,
            candidates = state.candidates,
            title = state.title,
            playbackSource = result.playbackSource,
            retryUrl = state.retryUrl?.takeIf { it == url && result.error == LinkError.Network },
        )
    }

    fun acceptWebCandidates(urls: List<HttpUrl>, pageTitle: String? = null) {
        val state = mutableState.value
        if (state.analyzing) return
        val candidates = urls.asSequence().filter(MediaUrlPolicy::allows).distinct().take(10).toList()
        if (candidates.isEmpty()) return

        val discovery = LinkState(state.input, candidates = candidates, title = pageTitle ?: state.title)
        val candidate = candidates.singleOrNull()
        if (candidate == null) {
            mutableState.value = discovery
        } else {
            verifyCandidate(candidate, discovery)
        }
    }

    fun resumePosition(playback: LinkState): Long {
        val video = playback.video ?: return 0L
        val source = playback.playbackSource ?: return 0L
        return resumePositions[PlaybackBookmarkKey(source, video.format)] ?: 0L
    }

    fun savePosition(playback: LinkState, positionMs: Long, durationMs: Long) {
        val video = playback.video ?: return
        val source = playback.playbackSource ?: return
        val current = mutableState.value
        if (durationMs <= 0 || current.analyzing || current.error == LinkError.Playback || current.retryUrl != null) return
        if (current.video != null && current.video !== video) return
        val position = positionMs.takeIf { it >= 5_000 && it < durationMs - 5_000 } ?: 0L
        val key = PlaybackBookmarkKey(source, video.format)
        resumePositions.remove(key)
        if (position > 0L) resumePositions[key] = position
        if (resumePositions.size > MAX_RESUME_POSITIONS) {
            resumePositions.remove(resumePositions.keys.first())
        }
    }

    fun playbackCompleted(playback: LinkState) {
        val video = playback.video ?: return
        val source = playback.playbackSource ?: return
        if (mutableState.value.video === video) {
            resumePositions.remove(PlaybackBookmarkKey(source, video.format))
        }
    }

    fun cancel() = edit(mutableState.value.input)

    fun playbackFailed(video: MediaResolution.Video, retryAvailable: Boolean) {
        mutableState.update { state ->
            if (state.video !== video) return@update state
            LinkState(
                state.input,
                error = LinkError.Playback,
                candidates = state.candidates,
                title = state.title,
                retryUrl = state.playbackSource.takeIf { retryAvailable },
            )
        }
    }

    private fun MediaResolution.toState(input: String, sourceUrl: HttpUrl): LinkState = when (this) {
        is MediaResolution.Video -> LinkState(input, video = this, playbackSource = sourceUrl)
        is MediaResolution.Candidates -> LinkState(input, candidates = urls, title = this.title)
        is MediaResolution.Page -> LinkState(
            input,
            error = LinkError.Unsupported.takeUnless { hasEmbeddedContent },
            title = this.title,
            hasEmbeddedContent = hasEmbeddedContent,
        )
        MediaResolution.AccessDenied -> LinkState(input, error = LinkError.AccessDenied)
        MediaResolution.Unsupported -> LinkState(input, error = LinkError.Unsupported)
        MediaResolution.NetworkError -> LinkState(input, error = LinkError.Network)
        MediaResolution.Blocked -> LinkState(input, error = LinkError.Blocked)
    }
}

private const val MAX_RESUME_POSITIONS = 8
