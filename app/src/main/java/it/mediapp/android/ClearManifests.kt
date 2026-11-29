package it.mediapp.android

import org.jsoup.Jsoup
import org.jsoup.parser.Parser

internal fun isClearHls(manifest: String): Boolean = manifest.lineSequence().none { rawLine ->
    val line = rawLine.trim()
    line.startsWith("#EXT-X-SESSION-KEY") ||
        line.startsWith("#EXT-X-KEY") && line != "#EXT-X-KEY:METHOD=NONE"
}

internal fun isClearDash(manifest: String): Boolean {
    if ('\u0000' in manifest || '\uFFFD' in manifest || "<!DOCTYPE" in manifest) return false
    val document = Jsoup.parse(manifest, "", Parser.xmlParser())
    val root = document.children().singleOrNull() ?: return false
    return root.tagName().substringAfterLast(':') == "MPD" &&
        root.allElements.none { it.tagName().substringAfterLast(':') == "ContentProtection" }
}
