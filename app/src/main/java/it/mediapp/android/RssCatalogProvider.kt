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
private const val ATOM_REQUEST_BUDGET_MS = CATALOG_REQUEST_TIMEOUT_MILLIS - 1_000L
private const val MAX_HTML_HEAD_BYTES = 128L * 1024
private const val RSS_MIME = "application/rss+xml"
private const val ATOM_MIME = "application/atom+xml"
private const val ATOM_NAMESPACE = "http://www.w3.org/2005/Atom"
private const val ATOM_RELATION_PREFIX = "http://www.iana.org/assignments/relation/"
private const val FEED_ACCEPT = "$RSS_MIME, $ATOM_MIME"
private const val ACCEPT = "$FEED_ACCEPT, application/xml, text/xml, text/html"
private val declaredFeedTypes = setOf(RSS_MIME, ATOM_MIME)
private val feedXmlTypes = declaredFeedTypes + setOf("application/xml", "text/xml")

internal class RssCatalogProvider(private val client: OkHttpClient) : CatalogProvider {
    override fun supports(source: HttpUrl): Boolean =
        MediaUrlPolicy.allows(source) &&
            source.pathSegments.last().substringAfterLast('.', "").lowercase() in setOf("rss", "atom", "xml")

    override fun supportsCatalog(source: HttpUrl): Boolean = supports(source)

    override suspend fun browse(source: HttpUrl): List<SearchResult> = read(source)

    override suspend fun search(source: HttpUrl, query: String): List<SearchResult> =
        read(source).filter { it.title.contains(query, ignoreCase = true) }

    private suspend fun read(source: HttpUrl): List<SearchResult> {
        val started = TimeSource.Monotonic.markNow()
        val origin = FixedRedirectOrigin(source)
        val first = client.readCatalogResponse(source, ACCEPT, origin) { response ->
            response.checkCatalogResponse(source)
            val mime = response.body?.contentType() ?: throw SearchUnsupportedException()
            when {
                mime.isFeedXml() -> CatalogEntryPoint.Feed(response.feedPage())
                mime.isHtml() -> CatalogEntryPoint.Website(response.declaredFeeds(mime))
                else -> throw SearchUnsupportedException()
            }
        }
        if (first is CatalogEntryPoint.Feed) return readFeedEntries(first.page, origin, started)
        val (localFeeds, externalFeeds) = (first as CatalogEntryPoint.Website).feeds
            .partition { MediaUrlPolicy.sameOrigin(source, it) }
        if (localFeeds.isEmpty()) {
            externalFeeds.firstOrNull()?.let { throw ExternalCatalogFeedException(it) }
            throw SearchUnsupportedException()
        }

        var validFeed = false
        var lastFailure: IOException? = null
        for (feed in localFeeds.take(2)) {
            val entries = try {
                readFeedEntries(requestFeedPage(feed, origin), origin, started)
            } catch (failure: IOException) {
                lastFailure = failure
                continue
            }
            validFeed = true
            if (entries.isNotEmpty()) return entries
        }
        if (validFeed) return emptyList()
        throw lastFailure ?: SearchUnsupportedException()
    }

    private suspend fun requestFeedPage(url: HttpUrl, origin: FixedRedirectOrigin): FeedPage =
        client.readCatalogResponse(url, FEED_ACCEPT, origin) { response ->
            response.checkCatalogResponse(origin.url)
            response.feedPage()
        }

    private suspend fun readFeedEntries(first: FeedPage, origin: FixedRedirectOrigin, started: TimeMark): List<SearchResult> {
        if (!first.isAtom) return first.entries
        var page = first
        val entries = linkedMapOf<HttpUrl, SearchResult>()
        entries.addAtomEntries(first.entries)
        val visited = mutableSetOf(origin.url, first.url)
        for (pageNumber in 2..MAX_ATOM_PAGES) {
            if (entries.size >= MAX_FEED_ENTRIES) break
            val next = page.next?.takeIf { MediaUrlPolicy.sameOrigin(first.url, it) && visited.add(it) } ?: break
            val remaining = ATOM_REQUEST_BUDGET_MS - started.elapsedNow().inWholeMilliseconds
            page = try {
                withTimeoutOrNull(remaining) { requestFeedPage(next, origin) }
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

    private fun MutableMap<HttpUrl, SearchResult>.addAtomEntries(results: List<SearchResult>) {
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
        return Jsoup.parse(prefix, request.url.toString()).head().select("link[rel][href]")
            .asSequence()
            .filter { it.attr("rel").split(Regex("\\s+")).any { token -> token.equals("alternate", ignoreCase = true) } }
            .filter { it.attr("type").substringBefore(';').trim().lowercase() in declaredFeedTypes }
            .mapNotNull { MediaUrlPolicy.resolveReference(request.url, it.attr("href")) }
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
                    .mapNotNull { it.toAtomResult(feedUrl, base) }.toList()
                val next = root.children().asSequence().filter { it.isAtom("link") && it.atomRelation() == "next" }
                    .firstNotNullOfOrNull { it.atomLink(base) }
                FeedPage(feedUrl, entries, next, isAtom = true)
            }
            else -> throw SearchIncompatibleException()
        }
    }

    private fun Element.toAtomResult(feedUrl: HttpUrl, feedBase: URI?): SearchResult? {
        val title = sanitizeWebPageTitle(children().firstOrNull { it.isAtom("title") }?.text()) ?: return null
        val base = atomBase(feedBase)
        val links = children().filter { it.isAtom("link") && it.attr("href").isNotBlank() }
        val video = links.asSequence()
            .filter { it.atomRelation() == "enclosure" && it.attr("type").substringBefore(';').trim().lowercase() in VIDEO_FEED_MIME_TYPES }
            .firstNotNullOfOrNull { it.atomLink(base) }
        val page = links.asSequence().filter { it.atomRelation() == "alternate" }
            .mapNotNull { it.atomLink(base) }.firstOrNull { MediaUrlPolicy.sameOrigin(feedUrl, it) }
        val target = video ?: page ?: return null
        return SearchResult(title, target, directVideo = video != null, webPage = video == null)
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
        data class Feed(val page: FeedPage) : CatalogEntryPoint
        data class Website(val feeds: List<HttpUrl>) : CatalogEntryPoint
    }
}

private fun MediaType.isFeedXml(): Boolean = "$type/$subtype" in feedXmlTypes
