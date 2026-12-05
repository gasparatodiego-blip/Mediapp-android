package it.mediapp.android

import java.io.IOException
import java.io.InputStream
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.ParserException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.dash.DashMediaSource
import androidx.media3.exoplayer.dash.manifest.DashManifestParser
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.hls.playlist.DefaultHlsPlaylistParserFactory
import androidx.media3.exoplayer.hls.playlist.HlsMediaPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsMultivariantPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylistParserFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.upstream.ParsingLoadable
import okhttp3.OkHttpClient
import okio.buffer
import okio.source

@androidx.annotation.OptIn(UnstableApi::class)
internal fun createMediaSource(video: MediaResolution.Video, client: OkHttpClient): MediaSource {
    // Every manifest, playlist and segment uses the same URL, redirect and DNS policy as the probe.
    val dataSource = ResolvingDataSource.Factory(OkHttpDataSource.Factory(client)) { dataSpec ->
        if (MediaUrlPolicy.parse(dataSpec.uri.toString()) == null) throw BlockedMediaRequest()
        dataSpec
    }
    val item = MediaItem.Builder()
        .setUri(video.url.toString())
        .setMimeType(
            when (video.format) {
                MediaFormat.MP4 -> MimeTypes.VIDEO_MP4
                MediaFormat.HLS -> MimeTypes.APPLICATION_M3U8
                MediaFormat.DASH -> MimeTypes.APPLICATION_MPD
                MediaFormat.WEBM -> MimeTypes.VIDEO_WEBM
            },
        )
        .build()
    val retryPolicy = PlaybackRetry()
    return when (video.format) {
        MediaFormat.MP4, MediaFormat.WEBM -> ProgressiveMediaSource.Factory(dataSource)
            .setLoadErrorHandlingPolicy(retryPolicy)
            .createMediaSource(item)
        MediaFormat.HLS -> HlsMediaSource.Factory(dataSource)
            .setLoadErrorHandlingPolicy(retryPolicy)
            .setPlaylistParserFactory(ClearHlsPlaylistParsers())
            .createMediaSource(item)
        MediaFormat.DASH -> DashMediaSource.Factory(dataSource)
            .setLoadErrorHandlingPolicy(retryPolicy)
            .setManifestParser(clearDashParser())
            .createMediaSource(item)
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
private class ClearHlsPlaylistParsers : HlsPlaylistParserFactory {
    private val defaults = DefaultHlsPlaylistParserFactory()

    override fun createPlaylistParser() = clearHlsParser(defaults.createPlaylistParser())

    override fun createPlaylistParser(
        multivariantPlaylist: HlsMultivariantPlaylist,
        previousMediaPlaylist: HlsMediaPlaylist?,
    ) = clearHlsParser(defaults.createPlaylistParser(multivariantPlaylist, previousMediaPlaylist))
}

@androidx.annotation.OptIn(UnstableApi::class)
private fun clearHlsParser(delegate: ParsingLoadable.Parser<HlsPlaylist>) =
    ParsingLoadable.Parser<HlsPlaylist> { uri, input ->
        val bytes = readManifest(input)
        if (!isClearHls(bytes.toString(Charsets.UTF_8))) throw unsupportedManifest()
        parseManifest { delegate.parse(uri, bytes.inputStream()) }.also { playlist ->
            if (playlist is HlsMediaPlaylist && !playlist.hasEndTag) throw unsupportedManifest()
        }
    }

@androidx.annotation.OptIn(UnstableApi::class)
private fun clearDashParser() =
    ParsingLoadable.Parser { uri, input ->
        val bytes = readManifest(input)
        if (!isClearDash(bytes.toString(Charsets.UTF_8))) throw unsupportedManifest()
        parseManifest { DashManifestParser().parse(uri, bytes.inputStream()) }.also { manifest ->
            if (manifest.dynamic) throw unsupportedManifest()
        }
    }

@androidx.annotation.OptIn(UnstableApi::class)
private fun readManifest(input: InputStream): ByteArray {
    val source = input.source().buffer()
    if (source.request(MAX_MANIFEST_BYTES + 1)) throw unsupportedManifest()
    return source.readByteArray()
}

@androidx.annotation.OptIn(UnstableApi::class)
private inline fun <T> parseManifest(parse: () -> T): T = try {
    parse()
} catch (_: IOException) {
    // A parser exception can quote playlist text containing signed resource URLs.
    throw ParserException.createForMalformedManifest("Invalid video manifest", null)
} catch (_: RuntimeException) {
    throw ParserException.createForMalformedManifest("Invalid video manifest", null)
}

@androidx.annotation.OptIn(UnstableApi::class)
private fun unsupportedManifest(): ParserException =
    ParserException.createForManifestWithUnsupportedFeature("Manifest outside supported clear VOD profile", null)

private const val MAX_MANIFEST_BYTES = 1024L * 1024
