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
)

internal class LinkViewModel(
    private val resolver: MediaResolver,
    private val directResolver: MediaResolver = resolver,
) : ViewModel() {
    private val mutableState = MutableStateFlow(LinkState())
    val state = mutableState.asStateFlow()
    private var analysis: Job? = null

    fun edit(input: String) {
        analysis?.cancel()
        mutableState.value = LinkState(input)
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
            val result = resolver.resolve(url)
            val singleSource = (result as? MediaResolution.Candidates)?.urls?.singleOrNull()
            mutableState.value = if (singleSource == null) {
                result.toState(input)
            } else {
                directResolver.resolve(singleSource).toState(input)
            }
        }
    }

    fun selectCandidate(url: HttpUrl) {
        val state = mutableState.value
        if (state.analyzing || url !in state.candidates) return

        mutableState.value = LinkState(state.input, analyzing = true)
        analysis = viewModelScope.launch {
            val result = directResolver.resolve(url).toState(state.input)
            mutableState.value = if (result.error == null) {
                result
            } else {
                LinkState(state.input, error = result.error, candidates = state.candidates)
            }
        }
    }

    fun cancel() = edit(mutableState.value.input)

    fun playbackFailed(video: MediaResolution.Video) {
        mutableState.update { state ->
            if (state.video === video) LinkState(state.input, error = LinkError.Playback) else state
        }
    }

    private fun MediaResolution.toState(input: String): LinkState = when (this) {
        is MediaResolution.Video -> LinkState(input, video = this)
        is MediaResolution.Candidates -> LinkState(input, candidates = urls)
        MediaResolution.AccessDenied -> LinkState(input, error = LinkError.AccessDenied)
        MediaResolution.Unsupported -> LinkState(input, error = LinkError.Unsupported)
        MediaResolution.NetworkError -> LinkState(input, error = LinkError.Network)
        MediaResolution.Blocked -> LinkState(input, error = LinkError.Blocked)
    }
}
