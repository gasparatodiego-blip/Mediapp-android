package it.mediapp.android

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

internal class DirectMp4Resolver(client: OkHttpClient) : MediaResolver {
    private val probeClient = client.newBuilder().callTimeout(20, TimeUnit.SECONDS).build()

    override suspend fun resolve(url: HttpUrl): MediaResolution = suspendCancellableCoroutine { continuation ->
        val request = Request.Builder().url(url).header("Range", "bytes=0-11").build()
        val call = probeClient.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                continuation.resume(networkFailure(e))
            }

            override fun onResponse(call: Call, response: Response) {
                val result = try {
                    response.use { inspect(it) }
                } catch (e: IOException) {
                    networkFailure(e)
                }
                continuation.resume(result)
            }
        })
    }

    private fun inspect(response: Response): MediaResolution {
        if (response.code in setOf(401, 403, 451)) return MediaResolution.AccessDenied
        if (response.code >= 500) return MediaResolution.NetworkError
        if (response.code !in setOf(200, 206)) return MediaResolution.Unsupported
        if (response.code == 206 &&
            response.header("Content-Range")?.startsWith("bytes 0-", ignoreCase = true) != true
        ) return MediaResolution.Unsupported

        val body = response.body ?: return MediaResolution.Unsupported
        val mime = body.contentType()
        if (mime != null && mime.toString().substringBefore(';').lowercase() !in
            setOf("video/mp4", "application/mp4", "application/octet-stream", "binary/octet-stream")
        ) return MediaResolution.Unsupported

        val source = body.source()
        if (!source.request(12)) return MediaResolution.Unsupported
        val header = source.readByteArray(12)
        return if (String(header, 4, 4, Charsets.US_ASCII) == "ftyp") {
            MediaResolution.Candidates(
                listOf(MediaCandidate(response.request.url, MediaKind.Mp4, referer = null, score = 0)),
            )
        } else {
            MediaResolution.Unsupported
        }
    }

    private fun networkFailure(error: IOException): MediaResolution =
        if (error is BlockedMediaRequest) MediaResolution.Blocked else MediaResolution.NetworkError
}
