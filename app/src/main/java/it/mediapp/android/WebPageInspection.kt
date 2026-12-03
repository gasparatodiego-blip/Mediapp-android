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
    val baseUrl = document.mediaBaseUrl(pageUrl)

    return document.select("iframe[src]").asSequence()
        .filter { it.closest("template") == null && !it.hasAttr("srcdoc") && !it.hasAttr("sandbox") }
        .map { it.attr("src").trim() }
        .filter { it.isNotEmpty() }
        .mapNotNull { src -> MediaUrlPolicy.resolveReference(baseUrl, src) }
        .filter { MediaUrlPolicy.sameOrigin(it, pageUrl) }
        .filter { it != pageUrl }
        .distinct()
        .take(MAX_IFRAME_CANDIDATES)
        .toList()
}

internal fun Document.mediaBaseUrl(pageUrl: HttpUrl): HttpUrl? {
    val baseHref = select("base[href]").firstOrNull { it.closest("template") == null }
        ?.attr("href")?.trim()
    return if (baseHref.isNullOrEmpty()) pageUrl else MediaUrlPolicy.redirect(pageUrl, baseHref)
}

/** Marks frames that can be inspected or used in the page's original WebView context. */
internal fun hasInteractiveFrame(document: Document, pageUrl: HttpUrl): Boolean {
    if (!MediaUrlPolicy.allows(pageUrl)) return false
    if (extractIframeUrls(document, pageUrl).isNotEmpty()) return true
    val baseUrl = document.mediaBaseUrl(pageUrl)
    return document.select("iframe").any { frame ->
        if (frame.closest("template, noscript") != null) return@any false
        val src = frame.attr("src").trim()
        val inline = frame.hasAttr("srcdoc") || src.isEmpty()
        if (inline) return@any !frame.hasAttr("sandbox")
        val mediaPermissions = frame.attr("allow").split(';').any { directive ->
            val feature = directive.trim().takeWhile { !it.isWhitespace() }
            feature.equals("fullscreen", ignoreCase = true) ||
                feature.equals("picture-in-picture", ignoreCase = true)
        }
        // A declared player remains embedded. Browser origin isolation, CSP and sandbox still apply.
        (frame.hasAttr("allowfullscreen") || mediaPermissions) &&
            MediaUrlPolicy.resolveReference(baseUrl, src) != null
    }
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

    function inspectSecureOpenGraph(doc) {
        const head = doc.head;
        if (!head || head.children.length > 200) return;
        let rootUrl = null;
        let secureUrl = null;
        let type = null;
        for (let i = 0; i < head.children.length; i++) {
            const tag = head.children[i];
            if (tag.localName !== 'meta') continue;

            switch (tag.getAttribute('property')) {
                case 'og:video':
                case 'og:video:url':
                    if (rootUrl !== null) return;
                    rootUrl = (tag.getAttribute('content') || '').trim();
                    break;
                case 'og:video:secure_url':
                    if (secureUrl !== null) return;
                    secureUrl = (tag.getAttribute('content') || '').trim();
                    break;
                case 'og:video:type':
                    if (type !== null) return;
                    type = (tag.getAttribute('content') || '').split(';', 1)[0].trim().toLowerCase();
                    break;
            }
        }
        const supportedTypes = [
            'video/mp4', '$M4V_MIME_TYPE', 'application/mp4', 'application/octet-stream', 'binary/octet-stream',
            'application/vnd.apple.mpegurl', 'application/mpegurl', 'application/x-mpegurl', 'audio/mpegurl', 'audio/x-mpegurl',
            'application/dash+xml',
        ];
        if (type && !supportedTypes.includes(type)) return;
        const candidate = secureUrl !== null ? secureUrl : rootUrl;
        if (!candidate || !candidate.toLowerCase().startsWith('https://')) return;

        const authority = candidate.slice(8).split(/[/?#]/, 1)[0];
        if (!authority || /[@\s\\]/.test(authority)) return;
        try {
            if (secureUrl === null && !type && !/\.(mp4|m4v|m3u8|mpd)$/i.test(new URL(candidate).pathname)) return;
            addUrl(candidate);
        } catch (ignored) {
            // Invalid URL.
        }
    }

    function inspectStructuredVideo(doc) {
        const scripts = doc.querySelectorAll('script[type="application/ld+json" i]');
        const videoTypes = ['VideoObject', 'https://schema.org/VideoObject', 'http://schema.org/VideoObject'];
        let blocks = 0;
        for (const script of scripts) {
            if (script.closest('template, noscript')) continue;
            if (++blocks > 12 || urls.length >= maxUrls) break;
            const raw = script.textContent;
            if (raw.length > 65536) continue;
            let root;
            try {
                root = JSON.parse(raw);
            } catch (ignored) {
                continue;
            }
            const pending = [root];
            for (let index = 0; index < pending.length && index < 128 && urls.length < maxUrls; index++) {
                const node = pending[index];
                if (!node || typeof node !== 'object') continue;
                if (Array.isArray(node)) {
                    pending.push(...node.slice(0, Math.max(0, 128 - pending.length)));
                    continue;
                }
                const types = Array.isArray(node['@type']) ? node['@type'] : [node['@type']];
                const content = typeof node.contentUrl === 'string' ? node.contentUrl.trim() : '';
                if (types.some(type => videoTypes.includes(type)) && /^https:\/\/[^/?#@\s\\]+/i.test(content)) {
                    addUrl(content);
                }
                for (const key of ['@graph', 'mainEntity', 'video']) {
                    if (pending.length < 128 && Object.prototype.hasOwnProperty.call(node, key)) pending.push(node[key]);
                }
            }
        }
    }

    function inspect(doc, depth, isInlineFrame = false) {
        if (!doc || !doc.location ||
            urls.length >= maxUrls || documentsInspected >= maxDocuments) return;
        // about:srcdoc's URL has no origin. Its Window inherits the embedding document's origin.
        if (isInlineFrame) {
            if (doc.location.href !== 'about:srcdoc' || !doc.defaultView ||
                doc.defaultView.origin !== origin) return;
        } else if (doc.location.origin !== origin) {
            return;
        }
        documentsInspected++;

        const videos = doc.querySelectorAll('video, video > source[src]');
        const declaredWebmUrls = new Set();
        const maxElements = Math.min(videos.length, 100);
        for (let i = 0; i < maxElements; i++) {
            const element = videos[i];
            const type = (element.getAttribute('type') || '').split(';', 1)[0].trim().toLowerCase();
            if (type === 'video/webm' && element.src) declaredWebmUrls.add(element.src);
        }
        for (let i = 0; i < maxElements && urls.length < maxUrls; i++) {
            const element = videos[i];
            if (element.localName === 'video' && !declaredWebmUrls.has(element.currentSrc)) {
                addUrl(element.currentSrc, doc.baseURI);
            }
            if (!declaredWebmUrls.has(element.src)) addUrl(element.getAttribute('src'), doc.baseURI);
        }

        if (depth >= maxFrameDepth) return;
        const frames = doc.querySelectorAll('iframe[src], iframe[srcdoc]');
        for (let i = 0; i < frames.length && i < 20 && urls.length < maxUrls &&
                documentsInspected < maxDocuments; i++) {
            const frame = frames[i];
            if (frame.hasAttribute('sandbox')) continue;
            try {
                inspect(frame.contentDocument, depth + 1, frame.hasAttribute('srcdoc'));
            } catch (ignored) {
                // The browser controls access to frame documents.
            }
        }
    }

    if (document.location.protocol === 'https:') {
        inspect(document, 0);
        if (urls.length === 0) inspectSecureOpenGraph(document);
        if (urls.length === 0) inspectStructuredVideo(document);
    }
    return urls;
})()
"""

private const val MAX_WEB_TITLE_INPUT = 1_024
private const val MAX_WEB_TITLE_LENGTH = 140

internal fun sanitizeWebPageTitle(title: String?): String? = title
    ?.take(MAX_WEB_TITLE_INPUT)
    ?.filterNot { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }
    ?.trim()
    ?.take(MAX_WEB_TITLE_LENGTH)
    ?.trimEnd(Char::isHighSurrogate)
    ?.takeIf(String::isNotBlank)
