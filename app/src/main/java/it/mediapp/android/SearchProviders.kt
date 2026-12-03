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
import kotlin.time.TimeSource
import kotlin.time.TimeMark
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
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
    listOf(VideoJsonFeedProvider(client), CommonsSearchProvider(client), ArchiveSearchProvider(client), RssCatalogProvider(client))

private val commonsOrigin = "https://commons.wikimedia.org/".toHttpUrl()
private val commonsNativeVideoTypes = setOf("video/mp4", "video/webm")
private val commonsNativeVideoExtensions = setOf("mp4", "webm")
private const val COMMONS_UPLOAD_PATH = "/wikipedia/commons/"
private val archiveOrigin = "https://archive.org/".toHttpUrl()
private const val MAX_API_RESPONSE_BYTES = 256L * 1024
private val searchJson = GsonBuilder().setStrictness(Strictness.STRICT).create()
private val commonsFreeLicense = Regex("CC (?:BY(?:-SA)? [1-4]\\.[05]|Zero)|CC0(?: 1\\.0)?|Public domain", RegexOption.IGNORE_CASE)
private val archiveFreeLicensePath = Regex("/(?:licenses/(?:by|by-sa)/[1-4]\\.[05]|publicdomain/(?:zero|mark)/1\\.0|licenses/publicdomain)/?")
private val archiveIdentifier = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,99}")

internal class VideoJsonFeedProvider(private val client: OkHttpClient) : CatalogProvider {
    override fun supports(source: HttpUrl): Boolean =
        MediaUrlPolicy.allows(source) && source.encodedPath.endsWith(".json", ignoreCase = true)

    override fun supportsCatalog(source: HttpUrl): Boolean = supports(source)

    override suspend fun browse(source: HttpUrl): List<SearchResult> = readFeed(source)

    override suspend fun search(source: HttpUrl, query: String): List<SearchResult> = readFeed(source, query)

    suspend fun readFeed(
        source: HttpUrl,
        query: String? = null,
        firstPage: VideoFeedPage? = null,
        started: TimeMark = TimeSource.Monotonic.markNow(),
    ): List<SearchResult> {
        val (items, continuationFailure) = readFeedItems(source, firstPage, started)
        val results = linkedMapOf<HttpUrl, SearchResult>()
        val episodesBySeries = mutableMapOf<HttpUrl, MutableList<CatalogEpisode>>()
        val filmTitles = mutableMapOf<HttpUrl, String>()
        items.forEach { element ->
            val item = element.asObject() ?: return@forEach
            val title = sanitizeWebPageTitle(item.stringValue("title")) ?: return@forEach
            val videos = item.arrayValue("attachments")?.asSequence()?.mapNotNull { attachment ->
                val metadata = attachment.asObject() ?: return@mapNotNull null
                val mimeType = metadata.stringValue("mime_type")?.substringBefore(';')?.trim()?.lowercase()
                if (mimeType !in VIDEO_FEED_MIME_TYPES) return@mapNotNull null
                val url = metadata.stringValue("url")?.let(MediaUrlPolicy::parse) ?: return@mapNotNull null
                url to sanitizeWebPageTitle(metadata.stringValue("title"))
            }?.distinctBy { (url, _) -> url }?.take(MAX_FEED_ITEMS)?.toList().orEmpty()
            val firstVideo = videos.firstOrNull()?.first ?: return@forEach
            val extension = item.objectValue("_mediapp")
            if (extension?.has("series") == true) {
                val series = extension.objectValue("series") ?: return@forEach
                val seriesTitle = sanitizeWebPageTitle(series.stringValue("title")) ?: return@forEach
                val seriesPage = series.stringValue("url")?.let(MediaUrlPolicy::parse) ?: return@forEach
                val season = series["season"]?.asJsonInteger()?.takeIf { it > 0 } ?: return@forEach
                val episode = series["episode"]?.asJsonInteger()?.takeIf { it > 0 } ?: return@forEach
                if (results[seriesPage]?.directVideo == true) return@forEach
                results.putIfAbsent(seriesPage, series.toFeedResult(seriesTitle, seriesPage))
                episodesBySeries.getOrPut(seriesPage) { mutableListOf() }
                    .add(CatalogEpisode(season, episode, title, firstVideo,
                        videos.drop(1).take(MAX_EPISODE_ALTERNATIVES).map { it.first }))
            } else {
                for ((url, label) in titledVideoAttachments(title, videos)) {
                    if (results.putIfAbsent(url, item.toFeedResult(label, url).copy(directVideo = true)) == null) {
                        filmTitles[url] = title
                    }
                }
            }
        }
        val entries = results.values.map { entry ->
            val episodes = episodesBySeries[entry.pageUrl] ?: return@map entry
            entry.copy(episodes = episodes.distinctBy { it.season to it.number }
                .sortedWith(compareBy(CatalogEpisode::season, CatalogEpisode::number)))
        }.filter { result ->
            query == null || result.title.contains(query, ignoreCase = true) ||
                filmTitles[result.pageUrl]?.contains(query, ignoreCase = true) == true ||
                result.episodes.any { it.title.contains(query, ignoreCase = true) }
        }
        if (entries.isEmpty() && continuationFailure != null) throw continuationFailure
        return entries
    }

    private suspend fun readFeedItems(source: HttpUrl, firstPage: VideoFeedPage?, started: TimeMark): VideoFeedItems {
        var page = firstPage ?: readFeedPage(source, source)
        val visited = mutableSetOf(source, page.requestedUrl, page.url)
        val items = page.items.take(MAX_FEED_ITEMS).toMutableList()

        // The first page keeps the coordinator's deadline. Stop pagination early enough to return it.
        repeat(MAX_FEED_PAGES - 1) {
            if (items.size >= MAX_FEED_ITEMS) return VideoFeedItems(items)
            val next = page.nextUrl ?: return VideoFeedItems(items)
            val continuation = MediaUrlPolicy.resolveReference(page.url, next) ?: return VideoFeedItems(items)
            if (!MediaUrlPolicy.sameOrigin(source, continuation) || !visited.add(continuation)) return VideoFeedItems(items)

            val remainingBudget = VIDEO_FEED_REQUEST_TIMEOUT_MILLIS - started.elapsedNow().inWholeMilliseconds
            page = try {
                withTimeoutOrNull(remainingBudget) { readFeedPage(continuation, source) }
                    ?: throw SocketTimeoutException("Video feed continuation timed out")
            } catch (failure: IOException) {
                return VideoFeedItems(items, failure)
            }
            if (page.url != continuation && !visited.add(page.url)) return VideoFeedItems(items)
            items.addAll(page.items.take(MAX_FEED_ITEMS - items.size))
        }
        return VideoFeedItems(items)
    }

    private suspend fun readFeedPage(url: HttpUrl, source: HttpUrl): VideoFeedPage {
        val (effectiveUrl, json) = client.getSearchJsonPage(url, FixedRedirectOrigin(source))
        return VideoFeedPage.decode(url, effectiveUrl, json)
    }

    private data class VideoFeedItems(val items: List<JsonElement>, val continuationFailure: IOException? = null)

    data class VideoFeedPage(val requestedUrl: HttpUrl, val url: HttpUrl, val items: JsonArray, val nextUrl: String?) {
        companion object {
            fun decode(requestedUrl: HttpUrl, url: HttpUrl, json: JsonObject): VideoFeedPage {
                if (json.stringValue("version") !in VIDEO_FEED_VERSIONS) throw SearchIncompatibleException()
                val items = json.arrayValue("items") ?: throw SearchIncompatibleException()
                return VideoFeedPage(requestedUrl, url, items, json.stringValue("next_url"))
            }
        }
    }

    private fun JsonObject.toFeedResult(title: String, page: HttpUrl): SearchResult = SearchResult(
        title = title,
        pageUrl = page,
        description = stringValue("summary")?.take(1000)?.takeIf(String::isNotBlank),
        posterUrl = stringValue("image")?.let(MediaUrlPolicy::parse),
    )
}

private const val MAX_FEED_ITEMS = 120
private const val MAX_FEED_PAGES = 3
private const val VIDEO_FEED_REQUEST_TIMEOUT_MILLIS = CATALOG_REQUEST_TIMEOUT_MILLIS - 1_000L
private val VIDEO_FEED_VERSIONS = setOf("https://jsonfeed.org/version/1", "https://jsonfeed.org/version/1.1")
internal val VIDEO_FEED_MIME_TYPES = setOf(
    "video/mp4", M4V_MIME_TYPE, "video/webm", "application/vnd.apple.mpegurl", "application/x-mpegurl", "application/dash+xml",
)

private const val MAX_FEED_VIDEO_TITLE_LENGTH = 100
private const val MAX_FEED_VIDEO_LABEL_LENGTH = 32

internal fun titledVideoAttachments(title: String, videos: List<Pair<HttpUrl, String?>>): List<Pair<HttpUrl, String>> {
    if (videos.size == 1) return listOf(videos.single().first to title)
    val entryTitle = title.take(MAX_FEED_VIDEO_TITLE_LENGTH).trimEnd(Char::isHighSurrogate).trimEnd()
    val labels = videos.map { (url, name) ->
        (name ?: sanitizeWebPageTitle(url.pathSegments.last()) ?: url.host)
            .take(MAX_FEED_VIDEO_LABEL_LENGTH).trimEnd(Char::isHighSurrogate).trimEnd()
    }
    val labelCounts = labels.groupingBy { it }.eachCount()
    return videos.mapIndexed { index, (url, _) ->
        val label = labels[index]
        val clip = if (labelCounts.getValue(label) > 1) "$label (${index + 1})" else label
        url to "$entryTitle · $clip"
    }
}

private class CommonsSearchProvider(private val client: OkHttpClient) : CatalogPlaybackProvider {
    override fun supports(source: HttpUrl): Boolean = MediaUrlPolicy.sameOrigin(commonsOrigin, source)

    override fun searchScope(source: HttpUrl): HttpUrl = commonsOrigin

    override fun supportsItem(page: HttpUrl): Boolean = itemTitle(page) != null

    override fun supportsLinkedItem(page: HttpUrl): Boolean =
        itemTitle(page)?.substringAfterLast('.', "")?.lowercase() in commonsNativeVideoExtensions

    override suspend fun mediaForItem(page: HttpUrl): MediaResolution {
        val title = itemTitle(page) ?: return MediaResolution.Unsupported
        val url = commonsOrigin.newBuilder()
            .addPathSegments("w/api.php")
            .addQueryParameter("action", "query")
            .addQueryParameter("titles", title)
            .addQueryParameter("prop", "imageinfo|info|videoinfo")
            .addQueryParameter("iiprop", "url|mime|extmetadata")
            .addQueryParameter("viprop", "derivatives")
            .addQueryParameter("iiextmetadatafilter", "LicenseShortName|Restrictions")
            .addQueryParameter("iiextmetadatalanguage", "en")
            .addQueryParameter("inprop", "url")
            .addQueryParameter("format", "json")
            .addQueryParameter("formatversion", "2")
            .build()
        val response = try {
            client.getSearchJsonPage(url, FixedRedirectOrigin(commonsOrigin)).json
        } catch (error: SearchIncompatibleException) {
            return if (error.accessDenied) MediaResolution.AccessDenied else MediaResolution.Unsupported
        } catch (_: BlockedMediaRequest) {
            return MediaResolution.Blocked
        } catch (_: IOException) {
            return MediaResolution.NetworkError
        }
        val item = response.objectValue("query")?.arrayValue("pages")?.singleOrNull()?.asObject()
            ?: return MediaResolution.Unsupported
        val canonical = item.stringValue("canonicalurl")?.let(MediaUrlPolicy::parse)
        if (item["ns"]?.asJsonInteger() != 6 || canonical?.let(::itemTitle) != title) {
            return MediaResolution.Unsupported
        }
        val image = item.firstImageInfo() ?: return MediaResolution.Unsupported
        if (!image.hasPublicCommonsLicense()) return MediaResolution.AccessDenied
        if (image.stringValue("mime") !in commonsNativeVideoTypes) return MediaResolution.IncompatibleFormat
        val file = image.stringValue("url")?.let(MediaUrlPolicy::parse)?.takeIf {
            MediaUrlPolicy.sameOrigin(commonsUploadOrigin, it) && it.encodedPath.startsWith(COMMONS_UPLOAD_PATH)
        } ?: return MediaResolution.Unsupported
        val displayTitle = sanitizeWebPageTitle(title.removePrefix("File:"))
        val (lightUrl, height) = lightWebmVariant(item, file)
            ?: return MediaResolution.Candidates(listOf(file), displayTitle)
        return MediaResolution.Candidates(
            listOf(lightUrl, file),
            displayTitle,
            mapOf(lightUrl to VideoQuality.Resolution(height), file to VideoQuality.Original),
        )
    }

    private fun lightWebmVariant(item: JsonObject, original: HttpUrl): Pair<HttpUrl, Int>? {
        val info = item.arrayValue("videoinfo")?.firstOrNull()?.asObject() ?: return null
        val derivatives = info.arrayValue("derivatives") ?: return null
        val relative = original.encodedPath.removePrefix(COMMONS_UPLOAD_PATH)
        val originalName = relative.substringAfterLast('/')
        return derivatives.asSequence().mapNotNull { entry ->
            val variant = entry.asObject() ?: return@mapNotNull null
            val height = variant["height"]?.asJsonInteger()?.takeIf { it in 1..480 } ?: return@mapNotNull null
            val width = variant["width"]?.asJsonInteger()?.takeIf { it in 1..854 } ?: return@mapNotNull null
            val key = variant.stringValue("transcodekey")
            if (key != "${height}p.vp9.webm" && key != "${height}p.vp8.webm") return@mapNotNull null
            if (variant.stringValue("type")?.substringBefore(';')?.trim() != "video/webm") return@mapNotNull null
            val url = variant.stringValue("src")?.let(MediaUrlPolicy::parse) ?: return@mapNotNull null
            val expectedPath = "${COMMONS_UPLOAD_PATH}transcoded/$relative/$originalName.$key"
            if (!MediaUrlPolicy.sameOrigin(commonsUploadOrigin, url) || url.encodedPath != expectedPath) {
                return@mapNotNull null
            }
            Triple(url, height, width)
        }.minWithOrNull(compareBy({ it.second }, { it.third }))?.let { it.first to it.second }
    }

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
        val image = page.firstImageInfo() ?: return null
        val mime = image.stringValue("mime") ?: return null
        if (!mime.startsWith("video/") || !image.hasPublicCommonsLicense()) return null
        val pageUrl = page.stringValue("canonicalurl")?.let(MediaUrlPolicy::parse) ?: return null
        if (itemTitle(pageUrl) == null) return null
        val rawTitle = page.stringValue("title")?.removePrefix("File:")
        val title = sanitizeWebPageTitle(rawTitle) ?: return null
        return SearchResult(title, pageUrl, catalogPlayback = mime in commonsNativeVideoTypes && supportsLinkedItem(pageUrl))
    }

    private fun itemTitle(page: HttpUrl): String? =
        page.pathSegments.lastOrNull()?.takeIf {
            MediaUrlPolicy.allows(page) && supports(page) && page.query == null && page.pathSegments.size == 2 &&
                page.pathSegments.first() == "wiki" && it.startsWith("File:") && it.length > "File:".length && '|' !in it
        }?.replace('_', ' ')

    private fun JsonObject.firstImageInfo(): JsonObject? = arrayValue("imageinfo")?.firstOrNull()?.asObject()

    private fun JsonObject.hasPublicCommonsLicense(): Boolean {
        val metadata = objectValue("extmetadata") ?: return false
        val license = metadata.objectValue("LicenseShortName")?.stringValue("value") ?: return false
        return metadata.objectValue("Restrictions")?.stringValue("value") == "" && commonsFreeLicense.matches(license)
    }
}

private class ArchiveSearchProvider(private val client: OkHttpClient) : CatalogProvider, CatalogPlaybackProvider {
    override fun supports(source: HttpUrl): Boolean = MediaUrlPolicy.sameOrigin(archiveOrigin, source)

    override fun searchScope(source: HttpUrl): HttpUrl = archiveOrigin

    override fun supportsCatalog(source: HttpUrl): Boolean =
        supports(source) && source.query == null &&
            source.encodedPath.trimEnd('/') in setOf("", "/details/prelinger")

    override suspend fun browse(source: HttpUrl): List<SearchResult> = fetchVideos(null)

    override suspend fun search(source: HttpUrl, query: String): List<SearchResult> = fetchVideos(query)

    override fun supportsItem(page: HttpUrl): Boolean = itemIdentifier(page) != null

    override fun supportsSavedItem(page: HttpUrl): Boolean = supportsItem(page)

    override suspend fun mediaForItem(page: HttpUrl): MediaResolution {
        val identifier = itemIdentifier(page) ?: return MediaResolution.Unsupported
        val metadataUrl = archiveOrigin.newBuilder().addPathSegment("metadata").addPathSegment(identifier).build()
        val item = try {
            client.getSearchJson(metadataUrl)
        } catch (error: SearchIncompatibleException) {
            return if (error.accessDenied) MediaResolution.AccessDenied else MediaResolution.Unsupported
        } catch (_: BlockedMediaRequest) {
            return MediaResolution.Blocked
        } catch (_: IOException) {
            return MediaResolution.NetworkError
        }
        val metadata = item.objectValue("metadata") ?: return MediaResolution.Unsupported
        if (metadata.stringValue("identifier") != identifier || metadata.stringValue("mediatype") != "movies" ||
            !metadata.isPrelinger()
        ) return MediaResolution.Unsupported
        if (!item.permitsAbsentOrFalse("is_dark") || !metadata.permitsAbsentOrFalse("access-restricted-item") ||
            !item.permitsAbsentOrFalse("access-restricted-item") || !metadata.hasArchiveFreeLicense()
        ) return MediaResolution.AccessDenied

        val files = item.arrayValue("files") ?: return MediaResolution.Unsupported
        val downloads = files.asSequence().mapNotNull { it.asObject() }
            .filter { it.permitsAbsentOrFalse("private") }
            .mapNotNull { entry ->
                val name = entry.stringValue("name")?.takeIf(::isArchiveMp4Name) ?: return@mapNotNull null
                val rank = archiveMp4Formats.indexOf(entry.stringValue("format")?.lowercase())
                if (rank == -1) null else rank to name
            }
            .sortedWith(compareBy<Pair<Int, String>> { it.first }.thenBy { it.second })
            .distinctBy { it.second }.take(3).map { (_, file) ->
                archiveOrigin.newBuilder().addPathSegment("download").addPathSegment(identifier).addPathSegment(file).build()
            }.toList()
        val preferred = downloads.firstOrNull() ?: return MediaResolution.IncompatibleFormat
        return MediaResolution.Candidates(downloads, sanitizeWebPageTitle(metadata.stringValue("title")), preferredUrl = preferred)
    }

    private fun itemIdentifier(page: HttpUrl): String? =
        page.pathSegments.lastOrNull()?.takeIf {
            supports(page) && page.query == null && page.pathSegments.size == 2 &&
                page.pathSegments.first() == "details" && archiveIdentifier.matches(it)
        }

    private suspend fun fetchVideos(query: String?): List<SearchResult> {
        val started = TimeSource.Monotonic.markNow()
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
            .addQueryParameter("output", "json")
            .build()

        val results = linkedMapOf<HttpUrl, SearchResult>()
        for (page in 1..MAX_ARCHIVE_SEARCH_PAGES) {
            val pageUrl = url.newBuilder().addQueryParameter("page", page.toString()).build()
            val expectedStart = (page - 1) * MAX_RESULTS_PER_SEARCH_SOURCE
            val response = try {
                if (page == 1) readSearchPage(pageUrl) else {
                    val remaining = ARCHIVE_SEARCH_PAGING_BUDGET_MS - started.elapsedNow().inWholeMilliseconds
                    withTimeoutOrNull(remaining) { readSearchPage(pageUrl) }
                        ?: throw SocketTimeoutException("Archive search continuation timed out")
                }
            } catch (failure: IOException) {
                if (results.isEmpty()) throw failure
                break
            }
            val start = response["start"]?.asJsonInteger()
            if (page > 1 && start != expectedStart) {
                if (results.isEmpty()) throw SearchIncompatibleException()
                break
            }
            val documents = response.arrayValue("docs") ?: throw SearchIncompatibleException()
            for (document in documents.take(MAX_RESULTS_PER_SEARCH_SOURCE)) {
                val result = document.asObject()?.let { toVideoResult(it, query == null) } ?: continue
                results.putIfAbsent(result.pageUrl, result)
                if (results.size == MAX_RESULTS_PER_SEARCH_SOURCE) return results.values.toList()
            }
            val total = response["numFound"]?.asJsonInteger() ?: break
            if (start != expectedStart || documents.size() < MAX_RESULTS_PER_SEARCH_SOURCE ||
                expectedStart + MAX_RESULTS_PER_SEARCH_SOURCE >= total
            ) break
        }
        return results.values.toList()
    }

    private suspend fun readSearchPage(url: HttpUrl): JsonObject {
        val response = client.getSearchJsonPage(url, FixedRedirectOrigin(archiveOrigin)).json
        if (response.objectValue("responseHeader")?.get("status")?.asJsonInteger() != 0) {
            throw SearchIncompatibleException()
        }
        return response.objectValue("response")?.takeIf { it.arrayValue("docs") != null } ?: throw SearchIncompatibleException()
    }

    private fun toVideoResult(document: JsonObject, includeDetails: Boolean): SearchResult? {
        if (!document.permitsAbsentOrFalse("access-restricted-item") || !document.hasArchiveFreeLicense()) return null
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

private val archiveMp4Formats = listOf("h.264", "mpeg4", "512kb mpeg4", "hires mpeg4")
private const val MAX_ARCHIVE_SEARCH_PAGES = 3
private const val ARCHIVE_SEARCH_PAGING_BUDGET_MS = CATALOG_REQUEST_TIMEOUT_MILLIS - 1_000L

private fun isArchiveMp4Name(name: String): Boolean =
    name.length <= 240 && name.endsWith(".mp4", ignoreCase = true) && !name.startsWith('.') &&
        name.none { it.isISOControl() || it in "/\\?#" }

private fun JsonObject.isPrelinger(): Boolean =
    stringValue("collection") == "prelinger" ||
        arrayValue("collection")?.any { it.isJsonPrimitive && it.asJsonPrimitive.isString && it.asString == "prelinger" } == true

private fun JsonObject.permitsAbsentOrFalse(key: String): Boolean =
    !has(key) || this[key]?.asJsonBoolean() == false || stringValue(key).equals("false", ignoreCase = true)

private fun JsonObject.hasArchiveFreeLicense(): Boolean {
    val license = stringValue("licenseurl")?.toHttpUrlOrNull() ?: return false
    return license.host == "creativecommons.org" && license.port == (if (license.isHttps) 443 else 80) &&
        license.username.isEmpty() && license.password.isEmpty() && archiveFreeLicensePath.matches(license.encodedPath)
}

private data class SearchJsonPage(val url: HttpUrl, val json: JsonObject)

private suspend fun OkHttpClient.getSearchJson(url: HttpUrl): JsonObject = getSearchJsonPage(url).json

private suspend fun OkHttpClient.getSearchJsonPage(
    url: HttpUrl,
    fixedOrigin: FixedRedirectOrigin? = null,
): SearchJsonPage = readCatalogResponse(url, "application/json, application/feed+json", fixedOrigin) {
    SearchJsonPage(it.request.url, it.readSearchJson(url))
}

internal suspend fun <T> OkHttpClient.readCatalogResponse(
    url: HttpUrl,
    accept: String,
    fixedOrigin: FixedRedirectOrigin?,
    authorization: String? = null,
    consume: (Response) -> T,
): T = suspendCancellableCoroutine { continuation ->
    val request = Request.Builder().url(url)
        .header("Accept", accept)
        .header("User-Agent", MEDIAPP_USER_AGENT)
        .tag(FixedRedirectOrigin::class.java, fixedOrigin)
        .apply { authorization?.let { header("Authorization", it) } }
        .build()
    val call = newCall(request)
    continuation.invokeOnCancellation { call.cancel() }
    call.enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            continuation.resumeWithException(e)
        }

        override fun onResponse(call: Call, response: Response) {
            val result = try {
                response.use(consume)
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

internal fun Response.checkCatalogResponse(expectedUrl: HttpUrl) {
    if (!MediaUrlPolicy.sameOrigin(expectedUrl, request.url)) throw SearchIncompatibleException()
    when (code) {
        401, 403, 451 -> throw SearchIncompatibleException(accessDenied = true)
        408 -> throw SocketTimeoutException("Search service request timeout")
        429, in 500..599 -> throw IOException("Search service temporarily unavailable")
        200 -> Unit
        else -> throw SearchIncompatibleException()
    }
}

internal fun Response.readSearchJson(expectedUrl: HttpUrl, limit: Long = MAX_API_RESPONSE_BYTES): JsonObject {
    checkCatalogResponse(expectedUrl)
    val body = body ?: throw SearchIncompatibleException()
    val type = body.contentType() ?: throw SearchIncompatibleException()
    if (type.type != "application" || type.subtype !in setOf("json", "feed+json")) throw SearchIncompatibleException()

    val source = body.source()
    if (source.request(limit + 1)) throw SearchIncompatibleException()
    val raw = source.readUtf8()
    val root = searchJson.fromJson(raw, JsonElement::class.java)
    return root?.asObject() ?: throw SearchIncompatibleException()
}

private fun String.quotedSearchPhrase(): String = "\"${replace("\\", "\\\\").replace("\"", "\\\"")}\""

internal fun JsonObject.objectValue(key: String): JsonObject? = get(key)?.asObject()

internal fun JsonObject.arrayValue(key: String): JsonArray? = get(key)?.takeIf(JsonElement::isJsonArray)?.asJsonArray

internal fun JsonObject.stringValue(key: String): String? = get(key)
    ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
    ?.asString

internal fun JsonElement.asObject(): JsonObject? = takeIf(JsonElement::isJsonObject)?.asJsonObject

private fun JsonElement.asJsonBoolean(): Boolean? = takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean

internal fun JsonElement.asJsonInteger(): Int? = takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }
    ?.asString?.toIntOrNull()
