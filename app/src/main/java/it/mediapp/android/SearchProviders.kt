package it.mediapp.android

import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.Strictness
import java.io.IOException
import java.net.SocketTimeoutException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.jsoup.Jsoup

internal fun publicSearchProviders(client: OkHttpClient): List<SearchProvider> =
    listOf(CommonsSearchProvider(client), ArchiveSearchProvider(client))

private val commonsOrigin = "https://commons.wikimedia.org/".toHttpUrl()
private val archiveOrigin = "https://archive.org/".toHttpUrl()
private const val MAX_API_RESPONSE_BYTES = 256L * 1024
private const val API_USER_AGENT = "Mediapp/0.1 (Android; https://github.com/gasparatodiego-blip/Mediapp-android)"
private val searchJson = GsonBuilder().setStrictness(Strictness.STRICT).create()
private val commonsFreeLicense = Regex("CC (?:BY(?:-SA)? [1-4]\\.[05]|Zero)|CC0(?: 1\\.0)?|Public domain", RegexOption.IGNORE_CASE)
private val archiveFreeLicensePath = Regex("/(?:licenses/(?:by|by-sa)/[1-4]\\.[05]|publicdomain/(?:zero|mark)/1\\.0|licenses/publicdomain)/?")
private val archiveIdentifier = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,99}")

private class CommonsSearchProvider(private val client: OkHttpClient) : SearchProvider {
    override fun supports(source: HttpUrl): Boolean = MediaUrlPolicy.sameOrigin(commonsOrigin, source)

    override fun searchScope(source: HttpUrl): HttpUrl = commonsOrigin

    override suspend fun search(source: HttpUrl, query: String): List<SearchResult> {
        val url = commonsOrigin.newBuilder()
            .addPathSegments("w/api.php")
            .addQueryParameter("action", "query")
            .addQueryParameter("generator", "search")
            .addQueryParameter("gsrsearch", "filetype:video ${query.quotedSearchPhrase()}")
            .addQueryParameter("gsrnamespace", "6")
            .addQueryParameter("gsrlimit", MAX_RESULTS_PER_SEARCH_SOURCE.toString())
            .addQueryParameter("prop", "imageinfo|info")
            .addQueryParameter("iiprop", "mime|extmetadata")
            .addQueryParameter("iiextmetadatafilter", "LicenseShortName|Restrictions")
            .addQueryParameter("iiextmetadatalanguage", "en")
            .addQueryParameter("inprop", "url")
            .addQueryParameter("format", "json")
            .addQueryParameter("formatversion", "2")
            .build()
        val response = client.getSearchJson(url)
        if (response.has("error") || response.has("errors")) throw SearchIncompatibleException()
        if (!response.has("query") && response["batchcomplete"]?.asJsonBoolean() == true) return emptyList()
        val pages = response.objectValue("query")?.arrayValue("pages") ?: throw SearchIncompatibleException()
        return pages.asSequence()
            .mapNotNull { it.asObject() }
            .sortedBy { it["index"]?.asJsonInteger() ?: Int.MAX_VALUE }
            .mapNotNull(::toVideoResult)
            .distinctBy(SearchResult::pageUrl)
            .take(MAX_RESULTS_PER_SEARCH_SOURCE)
            .toList()
    }

    private fun toVideoResult(page: JsonObject): SearchResult? {
        if (page["ns"]?.asJsonInteger() != 6) return null
        val image = page.arrayValue("imageinfo")?.firstOrNull()?.asObject() ?: return null
        if (image.stringValue("mime")?.startsWith("video/") != true) return null
        val metadata = image.objectValue("extmetadata") ?: return null
        if (metadata.objectValue("Restrictions")?.stringValue("value") != "") return null
        val license = metadata.objectValue("LicenseShortName")?.stringValue("value") ?: return null
        if (!commonsFreeLicense.matches(license)) return null

        val pageUrl = page.stringValue("canonicalurl")?.let(MediaUrlPolicy::parse) ?: return null
        if (!supports(pageUrl) || pageUrl.query != null || pageUrl.pathSegments.size != 2 ||
            pageUrl.pathSegments[0] != "wiki" || !pageUrl.pathSegments[1].startsWith("File:")
        ) return null
        val rawTitle = page.stringValue("title")?.removePrefix("File:")
        val title = sanitizeWebPageTitle(rawTitle) ?: return null
        return SearchResult(title, pageUrl)
    }
}

private class ArchiveSearchProvider(private val client: OkHttpClient) : CatalogProvider {
    override fun supports(source: HttpUrl): Boolean = MediaUrlPolicy.sameOrigin(archiveOrigin, source)

    override fun searchScope(source: HttpUrl): HttpUrl = archiveOrigin

    override fun supportsCatalog(source: HttpUrl): Boolean =
        supports(source) && source.query == null &&
            source.encodedPath.trimEnd('/') in setOf("", "/details/prelinger")

    override suspend fun browse(source: HttpUrl): List<SearchResult> = fetchVideos(null)

    override suspend fun search(source: HttpUrl, query: String): List<SearchResult> = fetchVideos(query)

    private suspend fun fetchVideos(query: String?): List<SearchResult> {
        val filter = "mediatype:movies AND NOT access-restricted-item:true AND collection:prelinger AND licenseurl:*"
        val url = archiveOrigin.newBuilder()
            .addPathSegment("advancedsearch.php")
            .addQueryParameter("q", query?.let { "$filter AND title:(${it.quotedSearchPhrase()})" } ?: filter)
            .addQueryParameter("fl[]", "identifier")
            .addQueryParameter("fl[]", "title")
            .addQueryParameter("fl[]", "licenseurl")
            .addQueryParameter("fl[]", "access-restricted-item")
            .apply {
                if (query == null) {
                    addQueryParameter("fl[]", "description")
                    addQueryParameter("fl[]", "year")
                    addQueryParameter("sort[]", "downloads desc")
                }
            }
            .addQueryParameter("rows", MAX_RESULTS_PER_SEARCH_SOURCE.toString())
            .addQueryParameter("page", "1")
            .addQueryParameter("output", "json")
            .build()
        val response = client.getSearchJson(url)
        if (response.objectValue("responseHeader")?.get("status")?.asJsonInteger() != 0) {
            throw SearchIncompatibleException()
        }
        val documents = response.objectValue("response")?.arrayValue("docs") ?: throw SearchIncompatibleException()
        return documents.asSequence()
            .mapNotNull { it.asObject()?.let { document -> toVideoResult(document, query == null) } }
            .distinctBy(SearchResult::pageUrl)
            .take(MAX_RESULTS_PER_SEARCH_SOURCE)
            .toList()
    }

    private fun toVideoResult(document: JsonObject, includeDetails: Boolean): SearchResult? {
        val restricted = document["access-restricted-item"]
        if (restricted != null && restricted.asJsonBoolean() != false &&
            !document.stringValue("access-restricted-item").equals("false", ignoreCase = true)
        ) return null

        val license = document.stringValue("licenseurl")?.toHttpUrlOrNull() ?: return null
        if (license.host != "creativecommons.org" || license.username.isNotEmpty() || license.password.isNotEmpty() ||
            !archiveFreeLicensePath.matches(license.encodedPath)
        ) return null
        val identifier = document.stringValue("identifier")?.takeIf(archiveIdentifier::matches) ?: return null
        val title = sanitizeWebPageTitle(document.stringValue("title")) ?: return null
        val pageUrl = archiveOrigin.newBuilder().addPathSegment("details").addPathSegment(identifier).build()
        if (!includeDetails) return SearchResult(title, pageUrl)
        val description = document.stringValue("description")?.let {
            Jsoup.parseBodyFragment(it.take(4096)).text().take(1000).takeIf(String::isNotBlank)
        }
        val year = (document["year"]?.asJsonInteger() ?: document.stringValue("year")?.toIntOrNull())
            ?.takeIf { it in 1800..2200 }
        val poster = archiveOrigin.newBuilder().addPathSegments("services/img").addPathSegment(identifier).build()
        return SearchResult(title, pageUrl, description, year, poster)
    }
}

private suspend fun OkHttpClient.getSearchJson(url: HttpUrl): JsonObject = suspendCancellableCoroutine { continuation ->
    val request = Request.Builder().url(url)
        .header("Accept", "application/json")
        .header("User-Agent", API_USER_AGENT)
        .build()
    val call = newCall(request)
    continuation.invokeOnCancellation { call.cancel() }
    call.enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            continuation.resumeWithException(e)
        }

        override fun onResponse(call: Call, response: Response) {
            val result = try {
                response.use { it.readSearchJson(url) }
            } catch (e: IOException) {
                continuation.resumeWithException(e)
                return
            } catch (_: JsonParseException) {
                continuation.resumeWithException(SearchIncompatibleException())
                return
            }
            continuation.resume(result)
        }
    })
}

private fun Response.readSearchJson(expectedUrl: HttpUrl): JsonObject {
    if (!MediaUrlPolicy.sameOrigin(expectedUrl, request.url)) throw SearchIncompatibleException()
    when (code) {
        408 -> throw SocketTimeoutException("Search service request timeout")
        429, in 500..599 -> throw IOException("Search service temporarily unavailable")
        200 -> Unit
        else -> throw SearchIncompatibleException()
    }
    val body = body ?: throw SearchIncompatibleException()
    val type = body.contentType() ?: throw SearchIncompatibleException()
    if (type.type != "application" || type.subtype != "json") throw SearchIncompatibleException()

    val source = body.source()
    if (source.request(MAX_API_RESPONSE_BYTES + 1)) throw SearchIncompatibleException()
    val raw = source.readUtf8()
    val root = searchJson.fromJson(raw, JsonElement::class.java)
    return root?.asObject() ?: throw SearchIncompatibleException()
}

private fun String.quotedSearchPhrase(): String = "\"${replace("\\", "\\\\").replace("\"", "\\\"")}\""

private fun JsonObject.objectValue(key: String): JsonObject? = get(key)?.asObject()

private fun JsonObject.arrayValue(key: String): JsonArray? = get(key)?.takeIf(JsonElement::isJsonArray)?.asJsonArray

private fun JsonObject.stringValue(key: String): String? = get(key)
    ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
    ?.asString

private fun JsonElement.asObject(): JsonObject? = takeIf(JsonElement::isJsonObject)?.asJsonObject

private fun JsonElement.asJsonBoolean(): Boolean? = takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean

private fun JsonElement.asJsonInteger(): Int? = takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }
    ?.asString?.toIntOrNull()
