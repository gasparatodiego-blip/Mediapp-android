package it.mediapp.android

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.MediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.jsoup.Jsoup
import org.jsoup.nodes.Document

internal class HtmlMediaResolver(client: OkHttpClient, private val direct: MediaResolver) : MediaResolver {
    private val pageClient = client.newBuilder().callTimeout(20, TimeUnit.SECONDS).build()

    override suspend fun resolve(url: HttpUrl): MediaResolution =
        withTimeoutOrNull(30_000) {
            when (val result = direct.resolve(url)) {
                MediaResolution.Unsupported -> fetchPage(url)
                else -> result
            }
        } ?: MediaResolution.NetworkError

    private suspend fun fetchPage(url: HttpUrl): MediaResolution = suspendCancellableCoroutine { continuation ->
        val call = pageClient.newCall(Request.Builder().url(url).build())
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                continuation.resume(networkFailure(e))
            }

            override fun onResponse(call: Call, response: Response) {
                val result = try {
                    response.use(::inspectPage)
                } catch (e: IOException) {
                    networkFailure(e)
                }
                continuation.resume(result)
            }
        })
    }

    private fun inspectPage(response: Response): MediaResolution {
        deniedMediaResolution(response.code, response.request.url)?.let { return it }
        when (response.code) {
            408, 429, in 500..599 -> return MediaResolution.NetworkError
            200 -> Unit
            else -> return MediaResolution.Unsupported
        }

        val body = response.body ?: return MediaResolution.Unsupported
        val mediaType = body.contentType() ?: return MediaResolution.Unsupported
        if (!mediaType.isHtml()) return MediaResolution.Unsupported

        // The body source is already decoded by OkHttp when it handles gzip.
        val source = body.source()
        if (source.request(MAX_HTML_BYTES + 1)) return MediaResolution.Unsupported
        val pageUrl = response.request.url
        val document = source.inputStream().use {
            Jsoup.parse(it, mediaType.charset()?.name(), pageUrl.toString())
        }
        val candidates = extractVideoUrls(document, pageUrl)
        val title = pageTitle(document)
        return if (candidates.isEmpty()) {
            MediaResolution.Page(title, hasInteractiveFrame(document, pageUrl))
        } else {
            MediaResolution.Candidates(candidates, title)
        }
    }

    private fun networkFailure(error: IOException): MediaResolution =
        if (error is BlockedMediaRequest) MediaResolution.Blocked else MediaResolution.NetworkError
}

internal fun MediaType.isHtml(): Boolean =
    type == "text" && subtype == "html" || type == "application" && subtype == "xhtml+xml"

private const val MAX_HTML_BYTES = 512L * 1024
internal const val MAX_CANDIDATES = 10
private val SUPPORTED_MEDIA_TYPES = setOf(
    "video/mp4", "video/webm", "application/mp4", "application/octet-stream", "binary/octet-stream",
    "application/vnd.apple.mpegurl", "application/mpegurl", "application/x-mpegurl", "audio/mpegurl", "audio/x-mpegurl", "audio/x-mpegurl",
    "application/dash+xml",
)

/** Extracts declared candidates without fetching them. The chosen URL still requires the direct media probe. */
internal fun extractVideoUrls(html: String, pageUrl: HttpUrl): List<HttpUrl> =
    extractVideoUrls(Jsoup.parse(html, pageUrl.toString()), pageUrl)

private fun extractVideoUrls(document: Document, pageUrl: HttpUrl): List<HttpUrl> {
    val baseUrl = document.mediaBaseUrl(pageUrl)

    val declaredSources = document.select("video[src], video > source[src]").asSequence()
        .filter { it.closest("template") == null && isPlausibleMediaType(it.attr("type")) }
        .map { it.attr("src").trim() }
        .filter { it.isNotEmpty() }
        .mapNotNull { src -> MediaUrlPolicy.resolveReference(baseUrl, src) }
    return (declaredSources + sequence {
        yieldAll(extractSecureOpenGraphVideo(document))
        yieldAll(extractStructuredVideoUrls(document))
    }).distinct().take(MAX_CANDIDATES).toList()
}

internal fun pageTitle(html: String): String? = pageTitle(Jsoup.parse(html))

private fun pageTitle(document: Document): String? {
    val head = document.head().children()
    val metadata = head.singleOrNull {
        it.normalName() == "meta" && it.attr("property") == "og:title"
    }?.attr("content")
    val titleElement = head.firstOrNull { it.normalName() == "title" }?.text()
    return sanitizeWebPageTitle(metadata) ?: sanitizeWebPageTitle(titleElement)
}

private fun extractSecureOpenGraphVideo(document: Document): List<HttpUrl> {
    val tags = document.head().children().filter { it.normalName() == "meta" }
    val videoRoots = tags.filter { it.attr("property") == "og:video" || it.attr("property") == "og:video:url" }
    val secureTags = tags.filter { it.attr("property") == "og:video:secure_url" }
    val types = tags.filter { it.attr("property") == "og:video:type" }
    if (videoRoots.size > 1 || secureTags.size > 1 || types.size > 1) return emptyList()

    val type = types.singleOrNull()?.attr("content").orEmpty()
    if (!isPlausibleMediaType(type)) return emptyList()
    val candidate = secureTags.singleOrNull() ?: videoRoots.singleOrNull() ?: return emptyList()
    val url = MediaUrlPolicy.parse(candidate.attr("content")) ?: return emptyList()
    val hasMime = type.substringBefore(';').isNotBlank()
    return if (secureTags.isNotEmpty() || hasMime || url.hasSupportedMediaExtension()) listOf(url) else emptyList()
}

private fun isPlausibleMediaType(value: String): Boolean {
    val type = value.substringBefore(';').trim().lowercase()
    return type.isEmpty() || type in SUPPORTED_MEDIA_TYPES
}

private fun HttpUrl.hasSupportedMediaExtension(): Boolean =
    pathSegments.last().substringAfterLast('.', "").lowercase() in setOf("mp4", "webm", "m3u8", "mpd")
