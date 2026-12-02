package it.mediapp.android

import java.io.IOException
import java.net.URI
import okhttp3.HttpUrl
import okhttp3.MediaType
import okhttp3.OkHttpClient
import okhttp3.Response
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser

private const val MAX_FEED_BYTES = 256L * 1024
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
        val origin = FixedRedirectOrigin(source)
        val first = client.readCatalogResponse(source, ACCEPT, origin) { response ->
            response.checkCatalogResponse(source)
            val mime = response.body?.contentType() ?: throw SearchUnsupportedException()
            when {
                mime.isFeedXml() -> CatalogEntryPoint.Feed(response.feedEntries())
                mime.isHtml() -> CatalogEntryPoint.Website(response.declaredFeeds(mime))
                else -> throw SearchUnsupportedException()
            }
        }
        if (first is CatalogEntryPoint.Feed) return first.entries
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
                client.readCatalogResponse(feed, FEED_ACCEPT, origin) { response ->
                    response.checkCatalogResponse(source)
                    response.feedEntries()
                }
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

    private fun Response.feedEntries(): List<SearchResult> {
        val body = body ?: throw SearchIncompatibleException()
        val mime = body.contentType()?.takeIf(MediaType::isFeedXml) ?: throw SearchIncompatibleException()
        val source = body.source()
        if (source.request(MAX_FEED_BYTES + 1)) throw SearchIncompatibleException()
        val raw = source.readString(mime.charset() ?: Charsets.UTF_8)
        if (raw.contains("<!DOCTYPE", ignoreCase = true)) throw SearchIncompatibleException()
        val feedUrl = request.url
        val root = Jsoup.parse(raw, feedUrl.toString(), Parser.xmlParser()).firstElementChild()
            ?: throw SearchIncompatibleException()
        val entries = when {
            root.normalName() == "rss" && mime.subtype != "atom+xml" -> {
                val channel = root.childNamed("channel") ?: throw SearchIncompatibleException()
                channel.children().asSequence().filter { it.normalName() == "item" }.take(120)
                    .mapNotNull { it.toRssResult(feedUrl) }
            }
            root.isAtom("feed") && mime.subtype != "rss+xml" -> {
                val base = root.atomBase(feedUrl.toUri())
                root.children().asSequence().filter { it.isAtom("entry") }.take(120)
                    .mapNotNull { it.toAtomResult(feedUrl, base) }
            }
            else -> throw SearchIncompatibleException()
        }
        return entries.distinctBy(SearchResult::pageUrl).toList()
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
        val reference = runCatching { URI(value) }.getOrNull() ?: return null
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

    private sealed interface CatalogEntryPoint {
        data class Feed(val entries: List<SearchResult>) : CatalogEntryPoint
        data class Website(val feeds: List<HttpUrl>) : CatalogEntryPoint
    }
}

private fun MediaType.isFeedXml(): Boolean = "$type/$subtype" in feedXmlTypes
