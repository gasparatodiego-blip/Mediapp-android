package it.mediapp.android

import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.net.URI
import java.util.concurrent.TimeUnit
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response

internal val commonsUploadOrigin = "https://upload.wikimedia.org/".toHttpUrl()
internal val MEDIAPP_USER_AGENT =
    "Mediapp/${BuildConfig.VERSION_NAME} (Android; https://github.com/gasparatodiego-blip/Mediapp-android)"

internal object MediaUrlPolicy {
    fun parse(input: String): HttpUrl? {
        val trimmed = input.trim()
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
        if (!uri.scheme.equals("https", ignoreCase = true) || uri.rawAuthority.isNullOrBlank() ||
            '@' in uri.rawAuthority || uri.rawFragment != null
        ) return null

        return trimmed.toHttpUrlOrNull()?.takeIf(::allows)
    }

    fun allows(url: HttpUrl): Boolean {
        val host = url.host.trimEnd('.')
        return url.isHttps && url.port == 443 && url.username.isEmpty() && url.password.isEmpty() &&
            url.fragment == null && host.contains('.') && ':' !in host &&
            host != "localhost" && !host.endsWith(".localhost") &&
            !host.endsWith(".local") && !host.endsWith(".internal") &&
            host.toInetLiteralOrNull()?.let(::isPublic) != false
    }

    fun sameOrigin(first: HttpUrl, second: HttpUrl): Boolean =
        first.scheme == second.scheme && first.host == second.host && first.port == second.port

    fun resolveReference(base: HttpUrl?, reference: String): HttpUrl? =
        if (base == null) parse(reference) else redirect(base, reference)

    fun redirect(from: HttpUrl, location: String): HttpUrl? {
        val reference = runCatching { URI(location) }.getOrNull() ?: return null
        if (reference.isOpaque || reference.rawAuthority?.contains('@') == true ||
            reference.rawFragment != null || reference.isAbsolute && reference.rawAuthority == null
        ) return null
        return from.resolve(location)?.takeIf(::allows)
    }

    private fun String.toInetLiteralOrNull(): InetAddress? =
        if (matches(Regex("[0-9.]+"))) {
            runCatching { InetAddress.getByName(this) }.getOrNull()
        } else {
            null
        }

    fun isPublic(address: InetAddress): Boolean {
        val bytes = address.address.map { it.toInt() and 0xff }
        val first = bytes[0]
        val second = bytes[1]
        val third = bytes[2]
        if (bytes.size == 16) {
            // Accept global unicast. Reject special-purpose, documentation and transition prefixes.
            return first in 0x20..0x3f &&
                !(first == 0x20 && second == 1 && (third < 2 || third == 0x0d && bytes[3] == 0xb8)) &&
                !(first == 0x20 && second == 2) && !(first == 0x3f && second == 0xff)
        }
        return first in 1..223 && first !in setOf(10, 127) &&
            !(first == 100 && second in 64..127) &&
            !(first == 169 && second == 254) &&
            !(first == 172 && second in 16..31) &&
            !(first == 192 && (second == 0 && third in setOf(0, 2) ||
                second == 88 && third == 99 || second == 168)) &&
            !(first == 198 && (second in 18..19 || second == 51 && third == 100)) &&
            !(first == 203 && second == 0 && third == 113)
    }
}

internal class BlockedMediaRequest : IOException()

internal data class FixedRedirectOrigin(val url: HttpUrl)

internal class MediaRedirects : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        var request = chain.request()
        val fixedOrigin = request.tag(FixedRedirectOrigin::class.java)?.url
        repeat(MAX_REDIRECTS + 1) { hop ->
            if (!MediaUrlPolicy.allows(request.url) ||
                fixedOrigin != null && !MediaUrlPolicy.sameOrigin(fixedOrigin, request.url)
            ) throw BlockedMediaRequest()
            val outbound = if (MediaUrlPolicy.sameOrigin(request.url, commonsUploadOrigin)) {
                request.newBuilder().header("User-Agent", MEDIAPP_USER_AGENT).build()
            } else {
                request
            }
            val response = chain.proceed(outbound)
            if (response.code !in REDIRECT_CODES) return response
            val location = response.header("Location")
            response.close()
            if (hop == MAX_REDIRECTS || location == null) throw BlockedMediaRequest()
            val target = MediaUrlPolicy.redirect(request.url, location) ?: throw BlockedMediaRequest()
            request = request.newBuilder().url(target)
                .removeHeader("Authorization")
                .removeHeader("Cookie")
                .removeHeader("Referer")
                .build()
        }
        throw BlockedMediaRequest()
    }

    private companion object {
        const val MAX_REDIRECTS = 5
        val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
    }
}

internal fun mediaClient(): OkHttpClient = OkHttpClient.Builder()
    .followRedirects(false)
    .followSslRedirects(false)
    .proxy(Proxy.NO_PROXY)
    .dns(object : Dns {
        override fun lookup(hostname: String): List<InetAddress> =
            Dns.SYSTEM.lookup(hostname).also { addresses ->
                if (addresses.isEmpty() || addresses.any { !MediaUrlPolicy.isPublic(it) }) {
                    throw BlockedMediaRequest()
                }
            }
    })
    .connectTimeout(10, TimeUnit.SECONDS)
    .readTimeout(10, TimeUnit.SECONDS)
    .addInterceptor(MediaRedirects())
    .build()
