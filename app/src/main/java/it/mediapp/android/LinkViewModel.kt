package it.mediapp.android

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal enum class LinkError {
    Invalid, Blocked, Unsupported, AccessDenied, Network, Playback
}

internal class LinkState(
    val input: String = "",
    val analyzing: Boolean = false,
    val video: MediaResolution.Mp4? = null,
    val error: LinkError? = null,
)

internal class LinkViewModel(private val resolver: MediaResolver) : ViewModel() {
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
            mutableState.value = when (val result = resolver.resolve(url)) {
                is MediaResolution.Mp4 -> LinkState(input, video = result)
                MediaResolution.AccessDenied -> LinkState(input, error = LinkError.AccessDenied)
                MediaResolution.Unsupported -> LinkState(input, error = LinkError.Unsupported)
                MediaResolution.NetworkError -> LinkState(input, error = LinkError.Network)
                MediaResolution.Blocked -> LinkState(input, error = LinkError.Blocked)
            }
        }
    }

    fun cancel() = edit(mutableState.value.input)

    fun playbackFailed(video: MediaResolution.Mp4) {
        mutableState.update { state ->
            if (state.video === video) LinkState(state.input, error = LinkError.Playback) else state
        }
    }
}
