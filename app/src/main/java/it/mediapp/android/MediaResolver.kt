package it.mediapp.android

import okhttp3.HttpUrl

interface MediaResolver {
    suspend fun resolve(url: HttpUrl): MediaResolution
}

enum class MediaFormat(val displayName: String) {
    MP4("MP4"),
    HLS("HLS"),
    DASH("DASH"),
    WEBM("WebM"),
}

internal const val M4V_MIME_TYPE = "video/x-m4v"

/** A filename hint for discovery and display. The native probe still verifies the actual format. */
internal fun HttpUrl.mediaFormatHint(): MediaFormat? =
    when (pathSegments.last().substringAfterLast('.', "").lowercase()) {
        "mp4", "m4v" -> MediaFormat.MP4
        "m3u8" -> MediaFormat.HLS
        "mpd" -> MediaFormat.DASH
        "webm" -> MediaFormat.WEBM
        else -> null
    }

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
        val preferredUrl: HttpUrl? = null,
    ) : MediaResolution
    class Page(val title: String?, val hasEmbeddedContent: Boolean) : MediaResolution
    data object PageProbeDenied : MediaResolution
    data object AccessDenied : MediaResolution
    data object IncompatibleFormat : MediaResolution
    data object Unsupported : MediaResolution
    data object NetworkError : MediaResolution
    data object Blocked : MediaResolution
}
