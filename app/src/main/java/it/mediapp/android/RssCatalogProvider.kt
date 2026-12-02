package it.mediapp.android

import java.io.IOException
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
private const val ACCEPT = "$RSS_MIME, application/xml, text/xml, text/html"

internal class RssCatalogProvider(private val client: OkHttpClient) : CatalogProvider {
    override fun supports(source: HttpUrl): Boolean =
        MediaUrlPolicy.allows(source) &&
            (source.encodedPath.endsWith(".rss", ignoreCase = true) || source.encodedPath.endsWith(".xml", ignoreCase = true))

    override fun supportsCatalog(source: HttpUrl): Boolean = supports(source)

    override suspend fun browse(source: HttpUrl): List<SearchResult> = read(source)

    override suspend fun search(source: HttpUrl, query: String): List<SearchResult> =
        read(source).filter { it.title.contains(query, ignoreCase = true) }

    private suspend fun read(source: HttpUrl): List<SearchResult> {
        // A saved site can advertise its new public homepage through an HTTPS redirect.
        // Keep requests for explicit feed and article URLs pinned to their original host.
        val origin = FixedRedirectOrigin(source).takeUnless { source.encodedPath == "/" }
        val first = client.readCatalogResponse(source, ACCEPT, origin) { response ->
            val page = response.request.url
            if (!MediaUrlPolicy.allows(page)) throw BlockedMediaRequest()
            response.checkCatalogResponse(origin?.url ?: page)
            val mime = response.body?.contentType() ?: throw SearchUnsupportedException()
            when {
                mime.isRssXml() -> CatalogEntryPoint.Feed(response.rssEntries())
                mime.isHtml() -> CatalogEntryPoint.Website(page, response.declaredFeeds(mime))
                else -> throw SearchUnsupportedException()
            }
        }
        if (first is CatalogEntryPoint.Feed) return first.entries
        val website = first as CatalogEntryPoint.Website
        val (localFeeds, externalFeeds) = website.feeds
            .partition { MediaUrlPolicy.sameOrigin(website.url, it) }
        var validFeed = false
        var lastFailure: IOException? = null
        val externalFeed = externalFeeds.firstOrNull()
        for (feed in localFeeds.take(2) + listOfNotNull(externalFeed)) {
            val entries = try {
                client.readCatalogResponse(feed, RSS_MIME, FixedRedirectOrigin(feed)) { response ->
                    response.checkCatalogResponse(feed)
                    response.rssEntries()
                }
            } catch (failure: IOException) {
                lastFailure = failure
                continue
            }
            validFeed = true
            if (entries.isNotEmpty()) return entries
        }
        if (validFeed) return emptyList()
        externalFeed?.let { throw ExternalCatalogFeedException(it) }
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
            .filter { it.attr("type").substringBefore(';').trim().equals(RSS_MIME, ignoreCase = true) }
            .mapNotNull { MediaUrlPolicy.resolveReference(request.url, it.attr("href")) }
            .distinct().toList()
    }

    private fun Response.rssEntries(): List<SearchResult> {
        val body = body ?: throw SearchIncompatibleException()
        val mime = body.contentType()?.takeIf(MediaType::isRssXml) ?: throw SearchIncompatibleException()
        val source = body.source()
        if (source.request(MAX_FEED_BYTES + 1)) throw SearchIncompatibleException()
        val raw = source.readString(mime.charset() ?: Charsets.UTF_8)
        if (raw.contains("<!DOCTYPE", ignoreCase = true)) throw SearchIncompatibleException()
        val feedUrl = request.url
        val channel = Jsoup.parse(raw, feedUrl.toString(), Parser.xmlParser())
            .children().firstOrNull { it.normalName() == "rss" }?.childNamed("channel")
            ?: throw SearchIncompatibleException()

        return channel.children().asSequence().filter { it.normalName() == "item" }.take(120)
            .mapNotNull { item -> item.toRssResult(feedUrl) }.distinctBy(SearchResult::pageUrl).toList()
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
        val summary = childNamed("description")?.text()
        val poster = sequenceOf(
            childNamed("media:thumbnail")?.attr("url"),
            enclosures.firstOrNull { it.attr("type").startsWith("image/", ignoreCase = true) }?.attr("url"),
        ).filterNotNull().filter(String::isNotBlank)
            .firstNotNullOfOrNull { MediaUrlPolicy.resolveReference(feedUrl, it) }
            ?: sequenceOf(summary, childNamed("content:encoded")?.text()).filterNotNull()
                .firstNotNullOfOrNull { html -> feedImage(html, feedUrl) }
        val description = summary
            ?.let { Jsoup.parseBodyFragment(it.take(4096)).text().take(1000).takeIf(String::isNotBlank) }
        return SearchResult(
            title, destination, description,
            posterUrl = poster,
            directVideo = video != null, webPage = video == null,
        )
    }

    private fun Element.childNamed(name: String): Element? = children().firstOrNull { it.normalName() == name }

    private fun feedImage(html: String, feedUrl: HttpUrl): HttpUrl? =
        Jsoup.parseBodyFragment(html.take(32_768)).select("img[src]").asSequence()
            .filter { image ->
                listOf("width", "height").none { dimension ->
                    image.attr(dimension).toIntOrNull()?.let { it <= 2 } == true
                }
            }
            .map { it.attr("src").trim() }
            .filter(String::isNotEmpty)
            .firstNotNullOfOrNull { MediaUrlPolicy.resolveReference(feedUrl, it) }

    private sealed interface CatalogEntryPoint {
        data class Feed(val entries: List<SearchResult>) : CatalogEntryPoint
        data class Website(val url: HttpUrl, val feeds: List<HttpUrl>) : CatalogEntryPoint
    }
}

private fun MediaType.isRssXml(): Boolean = "$type/$subtype" in setOf(RSS_MIME, "application/xml", "text/xml")
