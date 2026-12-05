package it.mediapp.android

import com.google.gson.GsonBuilder
import com.google.gson.JsonElement
import com.google.gson.JsonParseException
import com.google.gson.Strictness
import okhttp3.HttpUrl
import org.jsoup.nodes.Document

private const val MAX_JSON_LD_BLOCKS = 12
private const val MAX_JSON_LD_CHARS = 65_536
private const val MAX_JSON_LD_NODES = 128
private val jsonLdParser = GsonBuilder().setStrictness(Strictness.STRICT).create()
private val videoObjectTypes = setOf("VideoObject", "https://schema.org/VideoObject", "http://schema.org/VideoObject")
private val videoNodeProperties = listOf("@graph", "mainEntity", "video")

internal fun extractStructuredVideoUrls(document: Document): Sequence<HttpUrl> =
    document.select("script[type=application/ld+json]").asSequence()
        .filter { it.closest("template, noscript") == null }
        .take(MAX_JSON_LD_BLOCKS)
        .flatMap { script -> videoObjects(script.data()) }
        .mapNotNull { MediaUrlPolicy.parse(it) }
        .distinct()
        .take(MAX_CANDIDATES)

private fun videoObjects(raw: String): Sequence<String> = sequence {
    if (raw.length > MAX_JSON_LD_CHARS) return@sequence
    val root = try {
        jsonLdParser.fromJson(raw, JsonElement::class.java)
    } catch (_: JsonParseException) {
        null
    } ?: return@sequence
    val pending = ArrayDeque<JsonElement>(MAX_JSON_LD_NODES)
    pending.addLast(root)
    repeat(MAX_JSON_LD_NODES) {
        val node = pending.removeFirstOrNull() ?: return@sequence
        if (node.isJsonArray) {
            for (child in node.asJsonArray.take(MAX_JSON_LD_NODES - pending.size)) pending.addLast(child)
        } else if (node.isJsonObject) {
            val obj = node.asJsonObject
            val type = obj["@type"]
            if (type?.stringValue() in videoObjectTypes ||
                type?.takeIf { it.isJsonArray }?.asJsonArray?.any { it.stringValue() in videoObjectTypes } == true
            ) {
                obj["contentUrl"]?.stringValue()?.let { yield(it) }
            }
            for (key in videoNodeProperties) {
                if (pending.size == MAX_JSON_LD_NODES) break
                obj[key]?.let { pending.addLast(it) }
            }
        }
    }
}

private fun JsonElement.stringValue(): String? =
    takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
