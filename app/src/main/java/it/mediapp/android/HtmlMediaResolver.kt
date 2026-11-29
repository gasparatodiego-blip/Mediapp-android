package it.mediapp.android

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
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
        when (response.code) {
            401, 403, 451 -> return MediaResolution.AccessDenied
            in 500..599 -> return MediaResolution.NetworkError
            200 -> Unit
            else -> return MediaResolution.Unsupported
        }

        val body = response.body ?: return MediaResolution.Unsupported
        val mediaType = body.contentType() ?: return MediaResolution.Unsupported
        val isHtml = mediaType.type == "text" && mediaType.subtype == "html" ||
            mediaType.type == "application" && mediaType.subtype == "xhtml+xml"
        if (!isHtml) return MediaResolution.Unsupported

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
            MediaResolution.Page(title, extractIframeUrls(document, pageUrl).isNotEmpty())
        } else {
            MediaResolution.Candidates(candidates, title)
        }
    }

    private fun networkFailure(error: IOException): MediaResolution =
        if (error is BlockedMediaRequest) MediaResolution.Blocked else MediaResolution.NetworkError
}

private const val MAX_HTML_BYTES = 512L * 1024
private const val MAX_CANDIDATES = 10
private val MP4_COMPATIBLE_TYPES = setOf(
    "video/mp4", "application/mp4", "application/octet-stream", "binary/octet-stream",
)
private val SUPPORTED_MEDIA_TYPES = MP4_COMPATIBLE_TYPES + setOf(
    "application/vnd.apple.mpegurl", "application/x-mpegurl", "audio/mpegurl", "audio/x-mpegurl",
    "application/dash+xml",
)

/** Extracts declared candidates without fetching them. The chosen URL still requires the direct media probe. */
internal fun extractVideoUrls(html: String, pageUrl: HttpUrl): List<HttpUrl> =
    extractVideoUrls(Jsoup.parse(html, pageUrl.toString()), pageUrl)

private fun extractVideoUrls(document: Document, pageUrl: HttpUrl): List<HttpUrl> {
    val baseHref = document.select("base[href]").firstOrNull { it.closest("template") == null }
        ?.attr("href")?.trim()
    val baseUrl = if (baseHref.isNullOrEmpty()) pageUrl else MediaUrlPolicy.redirect(pageUrl, baseHref)

    val declaredSources = document.select("video[src], video > source[src]").asSequence()
        .filter {
            val type = it.attr("type").substringBefore(';').trim().lowercase()
            it.closest("template") == null && (type.isEmpty() || type in SUPPORTED_MEDIA_TYPES)
        }
        .map { it.attr("src").trim() }
        .filter { it.isNotEmpty() }
        .mapNotNull { src ->
            if (baseUrl == null) MediaUrlPolicy.parse(src) else MediaUrlPolicy.redirect(baseUrl, src)
        }
        .distinct()
        .take(MAX_CANDIDATES)
        .toList()
    return declaredSources.ifEmpty { extractSecureOpenGraphVideo(document) }
}

internal fun pageTitle(html: String): String? = pageTitle(Jsoup.parse(html))

private fun pageTitle(document: Document): String? {
    val head = document.head().children()
    val metadata = head.firstOrNull {
        it.normalName() == "meta" && it.attr("property") == "og:title"
    }?.attr("content")
    return sequenceOf(metadata, document.title())
        .filterNotNull()
        .map { title ->
            title.filterNot { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }
                .trim().take(140)
        }
        .firstOrNull(String::isNotBlank)
}

private fun extractSecureOpenGraphVideo(document: Document): List<HttpUrl> {
    val tags = document.head().children().filter { it.normalName() == "meta" }
    val videoRoots = tags.count { it.attr("property") == "og:video" || it.attr("property") == "og:video:url" }
    if (videoRoots > 1) return emptyList()

    val secureUrl = tags.singleOrNull { it.attr("property") == "og:video:secure_url" } ?: return emptyList()
    val types = tags.filter { it.attr("property") == "og:video:type" }
    if (types.size > 1 || types.any { !isPlausibleMp4Type(it.attr("content")) }) return emptyList()

    return listOfNotNull(MediaUrlPolicy.parse(secureUrl.attr("content")))
}

private fun isPlausibleMp4Type(value: String): Boolean {
    val type = value.substringBefore(';').trim().lowercase()
    return type.isEmpty() || type in MP4_COMPATIBLE_TYPES
}
