package it.mediapp.android

import okhttp3.HttpUrl
import org.jsoup.Jsoup
import org.jsoup.nodes.Document

private const val MAX_IFRAME_CANDIDATES = 5

/** Finds same-origin iframe URLs in HTML. The caller still enforces the page's embedding policy. */
internal fun extractIframeUrls(html: String, pageUrl: HttpUrl): List<HttpUrl> =
    extractIframeUrls(Jsoup.parse(html, pageUrl.toString()), pageUrl)

internal fun extractIframeUrls(document: Document, pageUrl: HttpUrl): List<HttpUrl> {
    if (!MediaUrlPolicy.allows(pageUrl)) return emptyList()
    val baseHref = document.select("base[href]").firstOrNull { it.closest("template") == null }
        ?.attr("href")?.trim()
    val baseUrl = if (baseHref.isNullOrEmpty()) pageUrl else MediaUrlPolicy.redirect(pageUrl, baseHref)

    return document.select("iframe[src]").asSequence()
        .filter { it.closest("template") == null && !it.hasAttr("srcdoc") && !it.hasAttr("sandbox") }
        .map { it.attr("src").trim() }
        .filter { it.isNotEmpty() }
        .mapNotNull { src ->
            if (baseUrl == null) MediaUrlPolicy.parse(src) else MediaUrlPolicy.redirect(baseUrl, src)
        }
        .filter { it.scheme == pageUrl.scheme && it.host == pageUrl.host && it.port == pageUrl.port }
        .filter { it != pageUrl }
        .distinct()
        .take(MAX_IFRAME_CANDIDATES)
        .toList()
}

/** Reads the live DOM and returns an array of candidate URLs for native validation. */
internal const val VIDEO_DOM_SAMPLER_SCRIPT: String = """
(() => {
    const urls = [];
    const seen = new Set();
    const origin = document.location.origin;
    const maxUrls = 10;
    const maxDocuments = 6;
    const maxFrameDepth = 2;
    let documentsInspected = 0;

    function addUrl(raw, baseUri) {
        if (typeof raw !== 'string' || !raw || raw.length > 8192 || urls.length >= maxUrls) return;
        try {
            const url = new URL(raw, baseUri);
            if (url.protocol !== 'https:' || url.port || url.username || url.password ||
                url.hash || url.href.length > 8192) return;
            if (!seen.has(url.href)) {
                seen.add(url.href);
                urls.push(url.href);
            }
        } catch (ignored) {
            // Invalid URL.
        }
    }

    function inspect(doc, depth) {
        if (!doc || !doc.location || doc.location.origin !== origin ||
            urls.length >= maxUrls || documentsInspected >= maxDocuments) return;
        documentsInspected++;

        const videos = doc.querySelectorAll('video, video > source[src]');
        for (let i = 0; i < videos.length && i < 100 && urls.length < maxUrls; i++) {
            const element = videos[i];
            if (element.localName === 'video') addUrl(element.currentSrc, doc.baseURI);
            addUrl(element.getAttribute('src'), doc.baseURI);
        }

        if (depth >= maxFrameDepth) return;
        const frames = doc.querySelectorAll('iframe[src]');
        for (let i = 0; i < frames.length && i < 20 && urls.length < maxUrls &&
                documentsInspected < maxDocuments; i++) {
            const frame = frames[i];
            if (frame.hasAttribute('sandbox') || frame.hasAttribute('srcdoc')) continue;
            try {
                inspect(frame.contentDocument, depth + 1);
            } catch (ignored) {
                // The browser controls access to frame documents.
            }
        }
    }

    if (document.location.protocol === 'https:') inspect(document, 0);
    return urls;
})()
"""
