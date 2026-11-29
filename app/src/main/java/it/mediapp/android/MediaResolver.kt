package it.mediapp.android

import okhttp3.HttpUrl

interface MediaResolver {
    suspend fun resolve(url: HttpUrl): MediaResolution
}

sealed interface MediaResolution {
    // Keep the URL in memory and out of user messages, logs and saved state.
    class Mp4(val url: HttpUrl) : MediaResolution
    class Candidates(val urls: List<HttpUrl>) : MediaResolution
    data object AccessDenied : MediaResolution
    data object Unsupported : MediaResolution
    data object NetworkError : MediaResolution
    data object Blocked : MediaResolution
}
