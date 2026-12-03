package it.mediapp.android

import java.io.IOException
import java.net.URI
import java.net.SocketTimeoutException
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType
import okhttp3.OkHttpClient
import okhttp3.Response
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser

private const val MAX_FEED_BYTES = 256L * 1024
private const val MAX_FEED_ENTRIES = 120
private const val MAX_ATOM_PAGES = 3
private const val MAX_ATOM_ENTRY_TITLE_LENGTH = 100
private const val MAX_ATOM_CLIP_LABEL_LENGTH = 32
private const val FEED_REQUEST_BUDGET_MS = CATALOG_REQUEST_TIMEOUT_MILLIS - 1_000L
private const val MAX_HTML_HEAD_BYTES = 128L * 1024
private const val RSS_MIME = "application/rss+xml"
private const val ATOM_MIME = "application/atom+xml"
private const val JSON_FEED_MIME = "application/feed+json"
private const val GENERIC_JSON_MIME = "application/json"
private const val ATOM_NAMESPACE = "http://www.w3.org/2005/Atom"
private const val ATOM_RELATION_PREFIX = "http://www.iana.org/assignments/relation/"
private const val FEED_ACCEPT = "$RSS_MIME, $ATOM_MIME, $JSON_FEED_MIME, $GENERIC_JSON_MIME"
private const val ACCEPT = "$FEED_ACCEPT, application/xml, text/xml, text/html"
private val jsonFeedTypes = setOf(JSON_FEED_MIME, GENERIC_JSON_MIME)
private val declaredFeedTypes = setOf(RSS_MIME, ATOM_MIME) + jsonFeedTypes
private val feedXmlTypes = setOf(RSS_MIME, ATOM_MIME, "application/xml", "text/xml")

internal class RssCatalogProvider(private val client: OkHttpClient) : CatalogProvider {
    private val jsonFeeds = VideoJsonFeedProvider(client)
    override fun supports(source: HttpUrl): Boolean =
        MediaUrlPolicy.allows(source) &&
            source.pathSegments.last().substringAfterLast('.', "").lowercase() in setOf("rss", "atom", "xml")

    override fun supportsCatalog(source: HttpUrl): Boolean = supports(source)

    override suspend fun browse(source: HttpUrl): List<SearchResult> = read(source)

    override suspend fun search(source: HttpUrl, query: String): List<SearchResult> = read(source, query)

    private suspend fun read(source: HttpUrl, query: String? = null): List<SearchResult> {
        val started = TimeSource.Monotonic.markNow()
        val origin = FixedRedirectOrigin(source)
        val first = client.readCatalogResponse(source, ACCEPT, origin) { response ->
            response.checkCatalogResponse(source)
            val mime = response.body?.contentType() ?: throw SearchUnsupportedException()
            when {
                mime.isFeedXml() || mime.isJsonFeed() -> response.feed(source, source, mime)
                mime.isHtml() -> CatalogEntryPoint.Website(response.declaredFeeds(mime))
                else -> throw SearchUnsupportedException()
            }
        }
        if (first is CatalogEntryPoint.Feed) {
            return readFeed(first, origin, started, query).filterXmlTitles(first, query)
        }
        val (localFeeds, externalFeeds) = (first as CatalogEntryPoint.Website).feeds
            .partition { MediaUrlPolicy.sameOrigin(source, it) }
        if (localFeeds.isEmpty()) {
            externalFeeds.firstOrNull()?.let { throw ExternalCatalogFeedException(it) }
            throw SearchUnsupportedException()
        }

        var lastFailure: IOException? = null
        var pages = emptyList<SearchResult>()
        for ((index, feed) in localFeeds.take(2).withIndex()) {
            val entries = try {
                val document = if (index == 0) requestFeedPage(feed, origin) else {
                    val remaining = FEED_REQUEST_BUDGET_MS - started.elapsedNow().inWholeMilliseconds
                    withTimeoutOrNull(remaining) { requestFeedPage(feed, origin) }
                        ?: throw SocketTimeoutException("Alternate feed request timed out")
                }
                readFeed(document, origin, started, query).filterXmlTitles(document, query)
            } catch (failure: IOException) {
                lastFailure = failure
                continue
            }
            if (entries.any { it.directVideo || it.episodes.isNotEmpty() }) return entries
            if (pages.isEmpty()) pages = entries
        }
        if (pages.isNotEmpty()) return pages
        lastFailure?.let { throw it }
        return emptyList()
    }

    private suspend fun requestFeedPage(url: HttpUrl, origin: FixedRedirectOrigin): CatalogEntryPoint.Feed =
        client.readCatalogResponse(url, FEED_ACCEPT, origin) { response ->
            response.checkCatalogResponse(origin.url)
            val mime = response.body?.contentType() ?: throw SearchIncompatibleException()
            response.feed(origin.url, url, mime)
        }

    private fun Response.feed(origin: HttpUrl, requestedUrl: HttpUrl, mime: MediaType): CatalogEntryPoint.Feed =
        if (mime.isJsonFeed()) {
            CatalogEntryPoint.Feed.Json(VideoJsonFeedProvider.VideoFeedPage.decode(requestedUrl, request.url, readSearchJson(origin)))
        } else CatalogEntryPoint.Feed.Xml(feedPage())

    private suspend fun readFeed(feed: CatalogEntryPoint.Feed, origin: FixedRedirectOrigin, started: TimeMark, query: String?) =
        when (feed) {
            is CatalogEntryPoint.Feed.Json -> jsonFeeds.readFeed(origin.url, query, feed.page, started)
            is CatalogEntryPoint.Feed.Xml -> readFeedEntries(feed.page, origin, started)
        }

    private fun List<SearchResult>.filterXmlTitles(feed: CatalogEntryPoint.Feed, query: String?) =
        if (feed is CatalogEntryPoint.Feed.Xml && query != null) filter { it.title.contains(query, ignoreCase = true) } else this

    private suspend fun readFeedEntries(first: FeedPage, origin: FixedRedirectOrigin, started: TimeMark): List<SearchResult> {
        if (!first.isAtom) return first.entries
        var page = first
        val entries = linkedMapOf<HttpUrl, SearchResult>()
        entries.addAtomEntries(first.entries)
        val visited = mutableSetOf(origin.url, first.url)
        for (pageNumber in 2..MAX_ATOM_PAGES) {
            if (entries.size >= MAX_FEED_ENTRIES) break
            val next = page.next?.takeIf { MediaUrlPolicy.sameOrigin(first.url, it) && visited.add(it) } ?: break
            val remaining = FEED_REQUEST_BUDGET_MS - started.elapsedNow().inWholeMilliseconds
            page = try {
                withTimeoutOrNull(remaining) {
                    (requestFeedPage(next, origin) as? CatalogEntryPoint.Feed.Xml)?.page ?: throw SearchIncompatibleException()
                }
                    ?: throw SocketTimeoutException("Atom continuation timed out")
            } catch (error: IOException) {
                if (entries.isEmpty()) throw error
                break
            }
            if (page.url != next && !visited.add(page.url)) break
            entries.addAtomEntries(page.entries)
        }
        return entries.values.sortedByDescending(SearchResult::directVideo)
    }

    private fun MutableMap<HttpUrl, SearchResult>.addAtomEntries(results: Iterable<SearchResult>) {
        for (entry in results) {
            val existing = this[entry.pageUrl]
            if (existing != null && entry.directVideo && !existing.directVideo) {
                remove(entry.pageUrl)
            }
            if (size < MAX_FEED_ENTRIES) putIfAbsent(entry.pageUrl, entry)
        }
    }

    private fun Response.declaredFeeds(mime: MediaType): List<HttpUrl> {
        val body = body ?: return emptyList()
        val source = body.source()
        source.request(MAX_HTML_HEAD_BYTES)
        val prefix = source.readString(minOf(source.buffer.size, MAX_HTML_HEAD_BYTES), mime.charset() ?: Charsets.UTF_8)
        val links = Jsoup.parse(prefix, request.url.toString()).head().select("link[rel][href]")
        return links.asSequence()
            .filter { it.attr("rel").split(Regex("\\s+")).any { token -> token.equals("alternate", ignoreCase = true) } }
            .map { it to it.attr("type").substringBefore(';').trim().lowercase() }
            .filter { (_, type) -> type in declaredFeedTypes }
            .sortedBy { (_, type) -> type == GENERIC_JSON_MIME }
            .mapNotNull { (link, _) -> MediaUrlPolicy.resolveReference(request.url, link.attr("href")) }
            .distinct().toList()
    }

    private fun Response.feedPage(): FeedPage {
        val body = body ?: throw SearchIncompatibleException()
        val mime = body.contentType()?.takeIf(MediaType::isFeedXml) ?: throw SearchIncompatibleException()
        val source = body.source()
        if (source.request(MAX_FEED_BYTES + 1)) throw SearchIncompatibleException()
        val raw = source.readString(mime.charset() ?: Charsets.UTF_8)
        if (raw.contains("<!DOCTYPE", ignoreCase = true)) throw SearchIncompatibleException()
        val feedUrl = request.url
        val root = Jsoup.parse(raw, feedUrl.toString(), Parser.xmlParser()).firstElementChild()
            ?: throw SearchIncompatibleException()
        return when {
            root.normalName() == "rss" && mime.subtype != "atom+xml" -> {
                val channel = root.childNamed("channel") ?: throw SearchIncompatibleException()
                val entries = channel.children().asSequence().filter { it.normalName() == "item" }.take(MAX_FEED_ENTRIES)
                    .mapNotNull { it.toRssResult(feedUrl) }.distinctBy(SearchResult::pageUrl).toList()
                FeedPage(feedUrl, entries)
            }
            root.isAtom("feed") && mime.subtype != "rss+xml" -> {
                val base = root.atomBase(feedUrl.toUri())
                val entries = root.children().asSequence().filter { it.isAtom("entry") }.take(MAX_FEED_ENTRIES)
                    .flatMap { it.toAtomResults(feedUrl, base) }
                val distinctEntries = linkedMapOf<HttpUrl, SearchResult>().apply { addAtomEntries(entries.asIterable()) }
                val next = root.children().asSequence().filter { it.isAtom("link") && it.atomRelation() == "next" }
                    .firstNotNullOfOrNull { it.atomLink(base) }
                FeedPage(feedUrl, distinctEntries.values.toList(), next, isAtom = true)
            }
            else -> throw SearchIncompatibleException()
        }
    }

    private fun Element.toAtomResults(feedUrl: HttpUrl, feedBase: URI?): List<SearchResult> {
        val title = sanitizeWebPageTitle(children().firstOrNull { it.isAtom("title") }?.text()) ?: return emptyList()
        val base = atomBase(feedBase)
        val links = children().filter { it.isAtom("link") && it.attr("href").isNotBlank() }
        val videos = links.asSequence()
            .filter { it.atomRelation() == "enclosure" && it.attr("type").substringBefore(';').trim().lowercase() in VIDEO_FEED_MIME_TYPES }
            .mapNotNull { link -> link.atomLink(base)?.let { it to sanitizeWebPageTitle(link.attr("title")) } }
            .distinctBy { (url, _) -> url }.take(MAX_FEED_ENTRIES).toList()
        if (videos.size == 1) return listOf(SearchResult(title, videos.single().first, directVideo = true))
        if (videos.isNotEmpty()) return atomVideoResults(title, videos)
        val page = links.asSequence().filter { it.atomRelation() == "alternate" }
            .mapNotNull { it.atomLink(base) }.firstOrNull { MediaUrlPolicy.sameOrigin(feedUrl, it) }
        return page?.let { listOf(SearchResult(title, it, webPage = true)) }.orEmpty()
    }

    private fun atomVideoResults(title: String, videos: List<Pair<HttpUrl, String?>>): List<SearchResult> {
        val entryTitle = title.take(MAX_ATOM_ENTRY_TITLE_LENGTH).trimEnd(Char::isHighSurrogate).trimEnd()
        val labels = videos.map { (url, title) ->
            (title ?: sanitizeWebPageTitle(url.pathSegments.last()) ?: url.host)
                .take(MAX_ATOM_CLIP_LABEL_LENGTH).trimEnd(Char::isHighSurrogate).trimEnd()
        }
        val labelCounts = labels.groupingBy { it }.eachCount()
        return videos.mapIndexed { index, (url, _) ->
            val label = labels[index]
            val clip = if (labelCounts.getValue(label) > 1) "$label (${index + 1})" else label
            SearchResult("$entryTitle · $clip", url, directVideo = true)
        }
    }

    private fun Element.isAtom(name: String): Boolean = tag().namespace() == ATOM_NAMESPACE && tag().localName() == name

    private fun Element.atomRelation(): String =
        if (hasAttr("rel")) attr("rel").removePrefix(ATOM_RELATION_PREFIX) else "alternate"

    private fun Element.atomBase(base: URI?): URI? {
        val reference = attr("xml:base")
        return if (reference.isEmpty()) base else resolveAtomReference(base, reference)
    }

    private fun Element.atomLink(base: URI?): HttpUrl? =
        resolveAtomReference(atomBase(base), attr("href"))?.toString()?.let(MediaUrlPolicy::parse)

    private fun resolveAtomReference(base: URI?, value: String): URI? {
        if (value.isBlank()) return null
        val reference = runCatching { URI(value) }.getOrNull() ?: return null
        // URI.resolve drops the filename when the reference changes only the query.
        if (value.startsWith('?')) return base?.toString()?.toHttpUrlOrNull()?.resolve(value)?.toUri()
        return if (reference.isAbsolute) reference else base?.resolve(reference)
    }

    private fun Element.toRssResult(feedUrl: HttpUrl): SearchResult? {
        val title = sanitizeWebPageTitle(childNamed("title")?.text()) ?: return null
        val enclosures = children().filter { it.normalName() == "enclosure" }
        val video = enclosures.asSequence()
            .filter { it.attr("type").substringBefore(';').trim().lowercase() in VIDEO_FEED_MIME_TYPES }
            .firstNotNullOfOrNull { MediaUrlPolicy.resolveReference(feedUrl, it.attr("url")) }
        val page = childNamed("link")?.text()?.let { MediaUrlPolicy.resolveReference(feedUrl, it) }
            ?.takeIf { MediaUrlPolicy.sameOrigin(feedUrl, it) }
        val destination = video ?: page ?: return null
        val poster = childNamed("media:thumbnail")?.attr("url")?.takeIf(String::isNotBlank)
            ?: enclosures.firstOrNull { it.attr("type").startsWith("image/", ignoreCase = true) }?.attr("url")
        val description = childNamed("description")?.text()
            ?.let { Jsoup.parseBodyFragment(it.take(4096)).text().take(1000).takeIf(String::isNotBlank) }
        return SearchResult(
            title, destination, description,
            posterUrl = poster?.let { MediaUrlPolicy.resolveReference(feedUrl, it) },
            directVideo = video != null, webPage = video == null,
        )
    }

    private fun Element.childNamed(name: String): Element? = children().firstOrNull { it.normalName() == name }

    private data class FeedPage(
        val url: HttpUrl,
        val entries: List<SearchResult>,
        val next: HttpUrl? = null,
        val isAtom: Boolean = false,
    )

    private sealed interface CatalogEntryPoint {
        sealed interface Feed : CatalogEntryPoint {
            data class Xml(val page: FeedPage) : Feed
            data class Json(val page: VideoJsonFeedProvider.VideoFeedPage) : Feed
        }
        data class Website(val feeds: List<HttpUrl>) : CatalogEntryPoint
    }
}

private fun MediaType.isFeedXml(): Boolean = "$type/$subtype" in feedXmlTypes
private fun MediaType.isJsonFeed(): Boolean = "$type/$subtype" in jsonFeedTypes
