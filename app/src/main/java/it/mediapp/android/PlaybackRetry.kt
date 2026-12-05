package it.mediapp.android

import java.io.EOFException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.time.Duration
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import javax.net.ssl.SSLException
import androidx.media3.common.C
import androidx.media3.common.ParserException
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy

@androidx.annotation.OptIn(UnstableApi::class)
internal class PlaybackRetry : DefaultLoadErrorHandlingPolicy(2) {
    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long =
        playbackRetryDelayMs(loadErrorInfo.exception, loadErrorInfo.errorCount) ?: C.TIME_UNSET

    // Switching tracks or locations would issue another request outside this retry budget.
    override fun getFallbackSelectionFor(
        fallbackOptions: LoadErrorHandlingPolicy.FallbackOptions,
        loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo,
    ): LoadErrorHandlingPolicy.FallbackSelection? = null
}

@androidx.annotation.OptIn(UnstableApi::class)
internal fun playbackRetryDelayMs(error: Throwable, errorCount: Int): Long? {
    val delayMs = when (errorCount) {
        1 -> 1_000L
        2 -> 2_000L
        else -> return null
    }
    val causes = generateSequence(error) { it.cause }.take(16).toList()
    if (causes.any { it is BlockedMediaRequest || it is ParserException || it is SSLException }) return null
    val response = causes.filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()
    if (response != null) {
        return httpPlaybackRetryDelayMs(response.responseCode, response.headerFields, delayMs, Instant.now())
    }

    return delayMs.takeIf {
        causes.any { it is SocketTimeoutException || it is SocketException ||
            it is UnknownHostException || it is EOFException }
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
internal fun canRetryPlaybackFromUi(errorCode: Int, error: Throwable): Boolean {
    if (errorCode != PlaybackException.ERROR_CODE_DECODER_INIT_FAILED) return playbackRetryDelayMs(error, 1) != null

    // Recreate the player only on explicit retry. Keep failures from the network and policy terminal here.
    return generateSequence(error) { it.cause }.take(16).none {
        it is BlockedMediaRequest || it is ParserException || it is SSLException ||
            it is HttpDataSource.InvalidResponseCodeException
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
internal fun classifyPlaybackFailure(error: PlaybackException): LinkError {
    val causes = generateSequence<Throwable>(error) { it.cause }.take(16).toList()
    if (causes.any { it is BlockedMediaRequest }) return LinkError.Blocked
    val status = causes.filterIsInstance<HttpDataSource.InvalidResponseCodeException>()
        .firstOrNull()?.responseCode
    return when {
        status in setOf(401, 403, 451) -> LinkError.AccessDenied
        status in setOf(404, 410) -> LinkError.InvalidSource
        error.errorCode in setOf(
            PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
            PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED,
        ) -> LinkError.IncompatibleFormat
        else -> LinkError.Playback
    }
}

/** Respect the server's minimum delay when it fits the playback retry budget. */
internal fun httpPlaybackRetryDelayMs(
    status: Int,
    headers: Map<String, List<String>>,
    defaultDelayMs: Long,
    now: Instant,
): Long? {
    if (status !in setOf(408, 429, 500, 502, 503, 504)) return null

    val retryAfter = headers.filterKeys { it.equals("Retry-After", ignoreCase = true) }
    if (retryAfter.isEmpty()) return defaultDelayMs.takeIf { status != 429 }
    val value = retryAfter.values.flatten().singleOrNull()?.trim() ?: return null
    if (value.isEmpty()) return null
    val serverDelayMs = if (value.all { it in '0'..'9' }) {
        val seconds = value.toLongOrNull() ?: return null
        if (seconds > MAX_RETRY_AFTER_MS / 1_000) return null
        seconds * 1_000
    } else {
        val date = try {
            ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant()
        } catch (_: DateTimeParseException) {
            return null
        }
        val delay = Duration.between(now, date)
        if (delay > Duration.ofMillis(MAX_RETRY_AFTER_MS)) return null
        if (delay.isNegative) 0L else (delay.toNanos() + 999_999) / 1_000_000
    }
    return maxOf(defaultDelayMs, serverDelayMs)
}

private const val MAX_RETRY_AFTER_MS = 5_000L
