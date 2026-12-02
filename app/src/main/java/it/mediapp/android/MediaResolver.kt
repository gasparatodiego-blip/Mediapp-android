package it.mediapp.android

import okhttp3.HttpUrl

interface MediaResolver {
    suspend fun resolve(url: HttpUrl): MediaResolution
}

enum class MediaFormat { MP4, HLS, DASH, WEBM }

sealed interface VideoQuality {
    data object Original : VideoQuality
    data class Resolution(val height: Int) : VideoQuality
}

sealed interface MediaResolution {
    // Keep the URL in memory and out of user messages, logs and saved state.
    class Video(val url: HttpUrl, val format: MediaFormat) : MediaResolution
    class Candidates(
        val urls: List<HttpUrl>,
        val title: String? = null,
        val qualities: Map<HttpUrl, VideoQuality> = emptyMap(),
    ) : MediaResolution
    class Page(val title: String?, val hasEmbeddedContent: Boolean) : MediaResolution
    data object PageProbeDenied : MediaResolution
    data object AccessDenied : MediaResolution
    data object IncompatibleFormat : MediaResolution
    data object Unsupported : MediaResolution
    data object NetworkError : MediaResolution
    data object Blocked : MediaResolution
}
