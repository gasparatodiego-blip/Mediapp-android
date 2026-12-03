package it.mediapp.android

import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchProvidersTest {
    private val commons = "https://commons.wikimedia.org/".toHttpUrl()
    private val archive = "https://archive.org/".toHttpUrl()

    @Test fun commonsReturnsOnlyUnrestrictedLicensedVideoFilePagesInSearchOrder() = runBlocking {
        val client = apiResponse(200, """
            {"batchcomplete":true,"query":{"pages":[
                ${commonsFile("Second", 2)},
                ${commonsFile("Restricted", 3, restrictions = "trademarked")},
                ${commonsFile("Still image", 4, mime = "image/png")},
                ${commonsFile("Wrong host", 5, url = "https://other.example/wiki/File:Wrong.webm")},
                ${commonsFile("First", 1, license = "CC0")},
                ${commonsFile("Unknown rights", 6, license = "Unknown")}
            ]}}
        """.trimIndent())
        val provider = publicSearchProviders(client).single { it.supports(commons) }

        assertEquals(commons, provider.searchScope("https://commons.wikimedia.org/wiki/Main_Page?x=1".toHttpUrl()))
        assertFalse(provider.supports("https://commons.wikimedia.org.example.net/".toHttpUrl()))
        assertEquals(
            listOf(
                SearchResult("First.webm", "https://commons.wikimedia.org/wiki/File:First.webm".toHttpUrl(), catalogPlayback = true),
                SearchResult("Second.webm", "https://commons.wikimedia.org/wiki/File:Second.webm".toHttpUrl(), catalogPlayback = true),
            ),
            provider.search(commons, "farfalla"),
        )
    }

    @Test fun commonsAcceptsApiEmptyResponse() = runBlocking {
        val provider = publicSearchProviders(apiResponse(200, """{"batchcomplete":true}"""))
            .single { it.supports(commons) }

        assertEquals(emptyList<SearchResult>(), provider.search(commons, "farfalla"))
    }

    @Test fun archiveRequestsLiteralSearchInTheCuratedCollectionAndChecksLicenses() = runBlocking {
        val requestUrl = AtomicReference<HttpUrl>()
        val client = apiResponse(200, """
            {"responseHeader":{"status":0},"response":{"numFound":4,"start":0,"docs":[
                {"identifier":"TravelCi1947","title":"Travel/Cities","licenseurl":"http://creativecommons.org/licenses/publicdomain/"},
                {"identifier":"restricted","title":"Restricted","licenseurl":"https://creativecommons.org/licenses/by/4.0/","access-restricted-item":true},
                {"identifier":"disguised","title":"Disguised","licenseurl":"https://creativecommons.org.example.net/licenses/by/4.0/"},
                {"identifier":"../wrong","title":"Wrong","licenseurl":"https://creativecommons.org/licenses/by/4.0/"}
            ]}}
        """.trimIndent(), requestUrl::set)
        val provider = publicSearchProviders(client).single { it.supports(archive) }

        assertEquals(
            listOf(SearchResult("Travel/Cities", "https://archive.org/details/TravelCi1947".toHttpUrl())),
            provider.search(archive, "travel\" OR *:*"),
        )
        assertEquals("/advancedsearch.php", requestUrl.get().encodedPath)
        assertEquals(
            "mediatype:movies AND NOT access-restricted-item:true AND collection:prelinger AND licenseurl:* " +
                "AND title:(\"travel\\\" OR *:*\")",
            requestUrl.get().queryParameter("q"),
        )
    }

    @Test fun browsesOnlyTheCuratedCollectionAndShowsLicensedMetadata() = runBlocking {
        val requestUrl = AtomicReference<HttpUrl>()
        val client = apiResponse(200, """
            {"responseHeader":{"status":0},"response":{"docs":[
                {"identifier":"AboutBan1935","title":"About Bananas","description":"Intro <b>video</b>",
                 "year":1935,"licenseurl":"http://creativecommons.org/licenses/publicdomain/"},
                {"identifier":"locked","title":"Locked","licenseurl":"https://creativecommons.org/licenses/by/4.0/",
                 "access-restricted-item":"true"},
                {"identifier":"unknown","title":"Unknown"}
            ]}}
        """.trimIndent(), requestUrl::set)
        val coordinator = SearchCoordinator(publicSearchProviders(client))
        val source = SavedSource("https://archive.org/details/prelinger")

        assertTrue(coordinator.canBrowse(source))
        assertFalse(coordinator.canBrowse(source.copy(enabled = false)))
        assertFalse(coordinator.canBrowse(SavedSource("https://archive.org/details/unrelated")))
        val report = coordinator.browse(source)
        assertEquals(SearchSourceStatus.Found, report.sources.single().status)
        assertEquals(
            SearchResult(
                "About Bananas",
                "https://archive.org/details/AboutBan1935".toHttpUrl(),
                "Intro video",
                1935,
                "https://archive.org/services/img/AboutBan1935".toHttpUrl(),
            ),
            report.results.single(),
        )
        assertEquals("downloads desc", requestUrl.get().queryParameter("sort[]"))
        assertFalse(requestUrl.get().queryParameter("q").orEmpty().contains("title:"))
    }

    @Test fun continuesAfterFilteringTheFirstPrelingerPage() = runBlocking {
        val requested = mutableListOf<String?>()
        val client = archivePages(requested,
            archivePage(0, 13, List(12) { """{"identifier":"excluded-$it","title":"Excluded","licenseurl":"https://example.com/custom"}""" }),
            archivePage(12, 13, listOf(ARCHIVE_PUBLIC_DOCUMENT)),
        )
        val report = SearchCoordinator(publicSearchProviders(client)).browse(SavedSource("https://archive.org/details/prelinger"))

        assertEquals(listOf("1", "2"), requested)
        assertEquals(SearchSourceStatus.Found, report.sources.single().status)
        assertEquals("About Bananas", report.results.single().title)
    }

    @Test fun preservesTheAuthorizedPrelingerResultsWhenContinuationFails() = runBlocking {
        val requested = mutableListOf<String?>()
        val first = listOf(ARCHIVE_PUBLIC_DOCUMENT) + List(11) { """{"identifier":"excluded-$it","title":"Excluded"}""" }
        val client = archivePages(requested, archivePage(0, 13, first), "{}", secondStatus = 503)
        val provider = publicSearchProviders(client).single { it.supports(archive) }

        val results = provider.search(archive, "bananas")

        assertEquals(listOf("1", "2"), requested)
        assertEquals("About Bananas", results.single().title)
    }

    private fun archivePage(start: Int, total: Int, documents: List<String>) =
        """{"responseHeader":{"status":0},"response":{"start":$start,"numFound":$total,"docs":[${documents.joinToString(",")}]}}"""

    private fun archivePages(requested: MutableList<String?>, first: String, second: String, secondStatus: Int = 200): OkHttpClient =
        OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val page = request.url.queryParameter("page")
            requested += page.takeIf { request.tag(FixedRedirectOrigin::class.java)?.url == archive }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).message("Fixture")
                .code(if (page == "1") 200 else secondStatus)
                .body((if (page == "1") first else second).toResponseBody("application/json".toMediaType())).build()
        }.build()

    private companion object {
        const val ARCHIVE_PUBLIC_DOCUMENT = """{"identifier":"AboutBan1935","title":"About Bananas","licenseurl":"https://creativecommons.org/licenses/publicdomain/"}"""
    }

    @Test fun incompatibleResponsesAreDistinctFromNetworkFailures() = runBlocking {
        assertSearchFailure<SearchIncompatibleException>(200, "{}")
        assertSearchFailure<SearchIncompatibleException>(403, "{}")
        assertSearchFailure<SearchIncompatibleException>(200, " ".repeat(512 * 1024))
        assertSearchFailure<SocketTimeoutException>(408, "{}")
        assertSearchFailure<IOException>(429, "{}")
    }

    private suspend inline fun <reified T : Exception> assertSearchFailure(status: Int, body: String) {
        val provider = publicSearchProviders(apiResponse(status, body)).single { it.supports(archive) }
        val failure = runCatching { provider.search(archive, "travel") }.exceptionOrNull()
        assertEquals(T::class.java, failure?.javaClass)
    }

    private fun commonsFile(
        title: String,
        index: Int,
        mime: String = "video/webm",
        license: String = "CC BY-SA 4.0",
        restrictions: String = "",
        url: String = "https://commons.wikimedia.org/wiki/File:$title.webm",
    ): String = """
        {"ns":6,"title":"File:$title.webm","index":$index,"canonicalurl":"$url","imageinfo":[
            {"mime":"$mime","extmetadata":{"LicenseShortName":{"value":"$license"},"Restrictions":{"value":"$restrictions"}}}
        ]}
    """.trimIndent()

    private fun apiResponse(code: Int, body: String, inspectUrl: (HttpUrl) -> Unit = {}): OkHttpClient =
        OkHttpClient.Builder().addInterceptor { chain ->
            inspectUrl(chain.request().url)
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message("Fixture")
                .body(body.toResponseBody("application/json".toMediaType()))
                .build()
        }.build()
}
