package it.mediapp.android

import java.io.EOFException
import java.net.SocketException
import java.net.SocketTimeoutException
import javax.net.ssl.SSLException
import androidx.media3.common.C
import androidx.media3.common.ParserException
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
        return delayMs.takeIf { response.responseCode in setOf(408, 500, 502, 503, 504) }
    }

    return delayMs.takeIf {
        causes.any { it is SocketTimeoutException || it is SocketException || it is EOFException }
    }
}
