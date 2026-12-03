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

internal class DirectMediaResolver(client: OkHttpClient) : MediaResolver {
    private val probeClient = client.newBuilder().callTimeout(20, TimeUnit.SECONDS).build()

    override suspend fun resolve(url: HttpUrl): MediaResolution = suspendCancellableCoroutine { continuation ->
        val request = Request.Builder().url(url).header("Range", "bytes=0-${PROBE_BYTES - 1}").build()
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
        deniedMediaResolution(response.code, response.request.url)?.let { return it }
        if (response.code == 408 || response.code == 429 || response.code >= 500) return MediaResolution.NetworkError
        if (response.code !in setOf(200, 206)) return MediaResolution.Unsupported
        if (response.code == 206 &&
            !startsAtFirstByte(response.header("Content-Range"))
        ) return MediaResolution.Unsupported

        val body = response.body ?: return MediaResolution.Unsupported
        val contentType = body.contentType()
        if (contentType?.isHtml() == true) return MediaResolution.Unsupported

        val source = body.source()
        source.request(PROBE_BYTES)
        val prefix = source.readByteArray(minOf(source.buffer.size, PROBE_BYTES))
        val format = identifyFormat(prefix, contentType?.toString())
        if (format == null) {
            // Ogg is a media container, but it is outside the native playback profile.
            val oggHeader = prefix.size >= 4 && String(prefix, 0, 4, Charsets.US_ASCII) == "OggS"
            return if (contentType?.toString()?.substringBefore(';') == "video/ogg" && oggHeader) {
                MediaResolution.IncompatibleFormat
            } else {
                MediaResolution.Unsupported
            }
        }
        return MediaResolution.Video(response.request.url, format)
    }

    private fun networkFailure(error: IOException): MediaResolution =
        if (error is BlockedMediaRequest) MediaResolution.Blocked else MediaResolution.NetworkError
}

/** Only an ordinary public web-page navigation can follow a denied native probe. */
internal fun deniedMediaResolution(status: Int, url: HttpUrl): MediaResolution? = when (status) {
    401, 403 -> if (url.canOpenAsWebPage()) MediaResolution.PageProbeDenied else MediaResolution.AccessDenied
    451 -> MediaResolution.AccessDenied
    else -> null
}

internal fun HttpUrl.canOpenAsWebPage(): Boolean =
    MediaUrlPolicy.allows(this) &&
        pathSegments.last().substringAfterLast('.', "").lowercase() in WEB_PAGE_EXTENSIONS

private val WEB_PAGE_EXTENSIONS = setOf("", "html", "htm", "asp", "aspx", "jsp", "php", "shtml", "cgi")


private val FIRST_BYTE_RANGE = Regex("""bytes 0+-([0-9]+)/([0-9]+|\*)""", RegexOption.IGNORE_CASE)

internal fun startsAtFirstByte(contentRange: String?): Boolean {
    val range = FIRST_BYTE_RANGE.matchEntire(contentRange ?: return false) ?: return false
    val end = range.groupValues[1].toLongOrNull() ?: return false
    val total = range.groupValues[2]
    return total == "*" || (total.toLongOrNull()?.let { end < it } == true)
}

private const val PROBE_BYTES = 2_048L
private const val MP4_SIGNATURE_BYTES = 12
private val EBML_SIGNATURE = byteArrayOf(0x1a, 0x45, 0xdf.toByte(), 0xa3.toByte())
private val GENERIC_MEDIA_TYPES = setOf("application/octet-stream", "binary/octet-stream")
private val MP4_TYPES = setOf("video/mp4", "application/mp4", M4V_MIME_TYPE) + GENERIC_MEDIA_TYPES
private val HLS_TYPES = setOf(
    "application/vnd.apple.mpegurl", "application/mpegurl", "application/x-mpegurl", "audio/mpegurl", "audio/x-mpegurl",
    "text/plain",
) + GENERIC_MEDIA_TYPES
private val DASH_TYPES = setOf("application/dash+xml", "application/xml", "text/xml", "text/plain") + GENERIC_MEDIA_TYPES

/** The bounded network probe classifies candidates. Media3 still verifies and parses each manifest. */
internal fun identifyFormat(prefix: ByteArray, contentType: String?): MediaFormat? {
    val mime = contentType?.substringBefore(';')?.trim()?.lowercase()
    if ((mime == null || mime in MP4_TYPES) && prefix.size >= MP4_SIGNATURE_BYTES &&
        String(prefix, 4, 4, Charsets.US_ASCII) == "ftyp"
    ) return MediaFormat.MP4
    if (prefix.size >= EBML_SIGNATURE.size && EBML_SIGNATURE.indices.all { prefix[it] == EBML_SIGNATURE[it] }) {
        if (mime == "video/webm" || (mime == null || mime in GENERIC_MEDIA_TYPES) && prefix.hasWebmDocType()) {
            return MediaFormat.WEBM
        }
    }

    val header = prefix.toString(Charsets.UTF_8).removePrefix("\uFEFF").trimStart()
    if ((mime == null || mime in HLS_TYPES) && header.lineSequence().first().trimEnd() == "#EXTM3U") {
        return MediaFormat.HLS
    }
    if ((mime == null || mime in DASH_TYPES) && hasDashRoot(header)) return MediaFormat.DASH
    return null
}

private fun ByteArray.hasWebmDocType(): Boolean {
    val header = ebmlPayload(EBML_SIGNATURE.size, size) ?: return false
    var offset = header.start
    while (offset < header.end) {
        val idWidth = ebmlFieldWidth(offset, 4) ?: return false
        val payload = ebmlPayload(offset + idWidth, header.end) ?: return false
        if (idWidth == 2 && this[offset] == 0x42.toByte() && this[offset + 1] == 0x82.toByte()) {
            val docTypeEnd = payload.start + 4
            return docTypeEnd <= payload.end && String(this, payload.start, 4, Charsets.US_ASCII) == "webm" &&
                (docTypeEnd until payload.end).all { this[it] == 0.toByte() }
        }
        offset = payload.end
    }
    return false
}

private data class EbmlPayload(val start: Int, val end: Int)

private fun ByteArray.ebmlPayload(offset: Int, limit: Int): EbmlPayload? {
    val width = ebmlFieldWidth(offset, 8) ?: return null
    val start = offset + width
    if (start > limit) return null
    var length = (this[offset].toInt() and (0xff shr width)).toLong()
    for (index in offset + 1 until start) {
        length = (length shl 8) or (this[index].toLong() and 0xffL)
    }
    val unknownLength = (1L shl (width * 7)) - 1L
    return if (length == unknownLength || length > limit - start) null else EbmlPayload(start, start + length.toInt())
}

private fun ByteArray.ebmlFieldWidth(offset: Int, maxWidth: Int): Int? {
    val first = getOrNull(offset)?.toInt()?.and(0xff) ?: return null
    val width = Integer.numberOfLeadingZeros(first) - 23
    return width.takeIf { it in 1..maxWidth }
}

private fun hasDashRoot(header: String): Boolean {
    var root = header
    if (root.startsWith("<?xml") && root.getOrNull(5)?.isWhitespace() == true) {
        val declarationEnd = root.indexOf("?>", startIndex = 6)
        if (declarationEnd < 0) return false
        root = root.substring(declarationEnd + 2).trimStart()
    }
    while (root.startsWith("<!--")) {
        val commentEnd = root.indexOf("-->", startIndex = 4)
        if (commentEnd < 0) return false
        root = root.substring(commentEnd + 3).trimStart()
    }
    return root.startsWith("<MPD/>") ||
        root.startsWith("<MPD") && root.getOrNull(4)?.let { it in " \t\r\n>" } == true
}
