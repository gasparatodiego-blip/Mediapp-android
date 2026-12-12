package it.mediapp.android

import okhttp3.HttpUrl

interface MediaResolver {
    suspend fun resolve(url: HttpUrl): MediaResolution
}

enum class MediaKind { Mp4, Hls, Dash }

// Keep URLs in memory; identity equality and the default toString avoid exposing them.
class MediaCandidate(
    val url: HttpUrl,
    val kind: MediaKind,
    val referer: HttpUrl?,
    val score: Int,
)

sealed interface MediaResolution {
    class Candidates(val items: List<MediaCandidate>) : MediaResolution
    data object AccessDenied : MediaResolution
    data object Unsupported : MediaResolution
    data object NetworkError : MediaResolution
    data object Blocked : MediaResolution
}
