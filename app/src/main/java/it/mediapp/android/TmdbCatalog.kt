package it.mediapp.android

import com.google.gson.JsonObject
import java.text.Normalizer
import java.util.Locale
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient

private val tmdbApi = "https://api.themoviedb.org/3/".toHttpUrl()
private val tmdbImages = "https://image.tmdb.org/t/p/".toHttpUrl()
private val tmdbSite = "https://www.themoviedb.org/".toHttpUrl()

internal enum class TmdbKind(val path: String) {
    Movie("movie"), Tv("tv"),
}

internal data class TmdbIdentity(val kind: TmdbKind, val id: Int) {
    val page: HttpUrl get() = tmdbSite.newBuilder()
        .addPathSegment(kind.path).addPathSegment(id.toString()).build()
}

internal enum class StreamingPlatform(val providerId: Int, val label: String) {
    Netflix(8, "Netflix"),
    PrimeVideo(119, "Prime Video"),
    DisneyPlus(337, "Disney+"),
    AppleTv(350, "Apple TV"),
    ParamountPlus(531, "Paramount+"),
}

internal data class TmdbCandidate(
    val identity: TmdbIdentity,
    val title: String,
    val originalTitle: String?,
    val year: Int?,
    val poster: HttpUrl?,
)

internal data class TmdbLookup(val title: String, val kind: TmdbKind?, val year: Int?) {
    fun uniqueMatch(candidates: List<TmdbCandidate>): TmdbCandidate? {
        val expected = title.normalizedTitle()
        return candidates.filter {
            (kind == null || it.identity.kind == kind) && (year == null || it.year == year) &&
                (it.title.normalizedTitle() == expected || it.originalTitle?.normalizedTitle() == expected)
        }.singleOrNull()
    }
}

internal data class TmdbCast(val name: String, val character: String?)
internal data class TmdbReview(val author: String, val text: String)
internal data class TmdbTrailer(val name: String, val url: HttpUrl)

internal data class TmdbDetails(
    val identity: TmdbIdentity,
    val title: String,
    val overview: String?,
    val year: Int?,
    val runtimeMinutes: Int?,
    val score: Double?,
    val voteCount: Int?,
    val genres: List<String>,
    val poster: HttpUrl?,
    val backdrop: HttpUrl?,
    val cast: List<TmdbCast>,
    val reviews: List<TmdbReview>,
    val providersByOffer: Map<String, List<String>>,
    val providersLink: HttpUrl?,
    val trailers: List<TmdbTrailer>,
) {
    val page: HttpUrl get() = identity.page
}

internal fun tmdbLookup(result: SearchResult): TmdbLookup {
    val episode = Regex("""(?:\s*[-–·:]\s*|\s+)(?:episodio|episode|ep\.?|s\d{1,2}e)\s*\d+.*$""", RegexOption.IGNORE_CASE)
    val part = episode.find(result.title)
    val title = result.title.substring(0, part?.range?.first ?: result.title.length)
        .replace(Regex("""\s*\((?:ITA|SUB[ -]?ITA|JAP|DUB)\)\s*$""", RegexOption.IGNORE_CASE), "").trim()
    return TmdbLookup(
        title.ifEmpty { result.title }.take(160),
        TmdbKind.Tv.takeIf { part != null || result.episodes.isNotEmpty() },
        result.year,
    )
}

private fun String.normalizedTitle(): String =
    Normalizer.normalize(this, Normalizer.Form.NFKD).lowercase(Locale.ROOT)
        .replace(Regex("""[\p{M}'’]"""), "").replace(Regex("""[^\p{L}\p{N}]+"""), " ").trim()

internal class TmdbCatalog(client: OkHttpClient) {
    private val client = client.newBuilder().followRedirects(false).followSslRedirects(false).build()

    suspend fun find(lookup: TmdbLookup, token: String): List<TmdbCandidate> {
        val endpoint = lookup.kind?.path ?: "multi"
        val url = tmdbApi.newBuilder().addPathSegment("search").addPathSegment(endpoint)
            .addQueryParameter("query", lookup.title).addQueryParameter("include_adult", "false")
            .addQueryParameter("language", "it-IT").build()
        return request(url, token).arrayValue("results").orEmptyObjects().mapNotNull { item ->
            val kind = lookup.kind ?: TmdbKind.entries.firstOrNull { it.path == item.stringValue("media_type") }
                ?: return@mapNotNull null
            item.toCandidate(kind)
        }.distinctBy(TmdbCandidate::identity).take(10)
    }

    suspend fun discover(platform: StreamingPlatform, kind: TmdbKind, token: String): List<TmdbCandidate> {
        val url = tmdbApi.newBuilder().addPathSegment("discover").addPathSegment(kind.path)
            .addQueryParameter("watch_region", "IT")
            .addQueryParameter("with_watch_providers", platform.providerId.toString())
            .addQueryParameter("with_watch_monetization_types", "flatrate")
            .addQueryParameter("include_adult", "false")
            .addQueryParameter("language", "it-IT")
            .build()
        val results = request(url, token).arrayValue("results") ?: throw SearchIncompatibleException()
        return results.orEmptyObjects().mapNotNull { it.toCandidate(kind) }.distinctBy(TmdbCandidate::identity).take(20)
    }

    suspend fun details(identity: TmdbIdentity, token: String): TmdbDetails {
        val kind = identity.kind
        val url = tmdbApi.newBuilder().addPathSegment(kind.path).addPathSegment(identity.id.toString())
            .addQueryParameter("language", "it-IT")
            .addQueryParameter("append_to_response", "credits,reviews,videos,watch/providers").build()
        val data = request(url, token)
        if (data.positiveInt("id") != identity.id) throw SearchIncompatibleException()
        val country = data.objectValue("watch/providers")?.objectValue("results")?.objectValue("IT")
        val offers = listOf("flatrate", "free", "ads", "rent", "buy").associateWith { key ->
            country?.arrayValue(key).orEmptyObjects().mapNotNull { it.stringValue("provider_name") }.distinct().take(8)
        }.filterValues(List<String>::isNotEmpty)
        val trailers = data.objectValue("videos")?.arrayValue("results").orEmptyObjects().mapNotNull {
            val name = it.stringValue("name") ?: return@mapNotNull null
            val key = it.stringValue("key")?.takeIf { value -> value.matches(Regex("[A-Za-z0-9_-]{11}")) }
                ?: return@mapNotNull null
            if (it.stringValue("site") != "YouTube" || it.stringValue("type") != "Trailer") return@mapNotNull null
            TmdbTrailer(name.take(120), "https://www.youtube.com/watch".toHttpUrl().newBuilder()
                .addQueryParameter("v", key).build())
        }.take(3)
        return TmdbDetails(
            identity = identity,
            title = data.tmdbTitle(kind) ?: throw SearchIncompatibleException(),
            overview = data.stringValue("overview")?.take(2500)?.takeIf(String::isNotBlank),
            year = data.tmdbYear(kind),
            runtimeMinutes = data.positiveInt("runtime")
                ?: data.arrayValue("episode_run_time")?.firstOrNull()?.asJsonInteger()?.takeIf { it > 0 },
            score = data["vote_average"]?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }
                ?.asString?.toDoubleOrNull()?.takeIf { it in 0.0..10.0 },
            voteCount = data.positiveInt("vote_count"),
            genres = data.arrayValue("genres").orEmptyObjects().mapNotNull { it.stringValue("name") }.take(8),
            poster = tmdbImage(data.stringValue("poster_path"), "w342"),
            backdrop = tmdbImage(data.stringValue("backdrop_path"), "w780"),
            cast = data.objectValue("credits")?.arrayValue("cast").orEmptyObjects().mapNotNull {
                val name = sanitizeWebPageTitle(it.stringValue("name")) ?: return@mapNotNull null
                TmdbCast(name, sanitizeWebPageTitle(it.stringValue("character")))
            }.take(10),
            reviews = data.objectValue("reviews")?.arrayValue("results").orEmptyObjects().mapNotNull {
                val text = it.stringValue("content")?.take(1200)?.takeIf(String::isNotBlank) ?: return@mapNotNull null
                val author = sanitizeWebPageTitle(it.stringValue("author")) ?: return@mapNotNull null
                TmdbReview(author, text)
            }.take(4),
            providersByOffer = offers,
            providersLink = country?.stringValue("link")?.let(MediaUrlPolicy::parse)
                ?.takeIf { MediaUrlPolicy.sameOrigin(tmdbSite, it) },
            trailers = trailers,
        )
    }

    private suspend fun request(url: HttpUrl, token: String): JsonObject =
        client.readCatalogResponse(url, "application/json", FixedRedirectOrigin(tmdbApi), "Bearer $token") {
            it.readSearchJson(tmdbApi, limit = 1_048_576L)
        }
}

private fun com.google.gson.JsonArray?.orEmptyObjects(): List<JsonObject> = this?.mapNotNull { it.asObject() }.orEmpty()
private fun JsonObject.toCandidate(kind: TmdbKind): TmdbCandidate? {
    val id = positiveInt("id") ?: return null
    val title = tmdbTitle(kind) ?: return null
    return TmdbCandidate(TmdbIdentity(kind, id), title,
        stringValue(if (kind == TmdbKind.Movie) "original_title" else "original_name"),
        tmdbYear(kind), tmdbImage(stringValue("poster_path"), "w185"))
}
private fun JsonObject.tmdbTitle(kind: TmdbKind): String? =
    sanitizeWebPageTitle(stringValue(if (kind == TmdbKind.Movie) "title" else "name"))
private fun JsonObject.tmdbYear(kind: TmdbKind): Int? =
    stringValue(if (kind == TmdbKind.Movie) "release_date" else "first_air_date")
        ?.take(4)?.toIntOrNull()?.takeIf { it in 1870..2200 }
private fun JsonObject.positiveInt(name: String): Int? = get(name)?.asJsonInteger()?.takeIf { it > 0 }
private fun tmdbImage(path: String?, size: String): HttpUrl? =
    path?.takeIf { it.matches(Regex("/[A-Za-z0-9_.-]{1,160}")) && it !in setOf("/.", "/..") }
        ?.let { tmdbImages.newBuilder().addPathSegment(size).addPathSegment(it.drop(1)).build() }
