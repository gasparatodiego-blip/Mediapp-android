package it.mediapp.android

import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Test

class MediaNetworkTest {
    @Test fun identifiesMediappOnWikimediaMediaRequestsIncludingAfterRedirect() {
        val outside = "https://video.example.com/clip"
        val upload = "https://upload.wikimedia.org/wikipedia/commons/clip.webm"
        val unrelated = "https://other.example.com/clip.webm"
        val lookalike = "https://upload.wikimedia.org.example.com/clip.webm"
        val requests = mutableListOf<Request>()
        val client = mediaClient().newBuilder().addInterceptor { chain ->
            val request = chain.request()
            requests.add(request)
            val location = when (request.url.toString()) {
                outside -> upload
                upload -> unrelated
                else -> null
            }
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(if (location == null) 200 else 302)
                .message("Fixture")
                .apply { if (location != null) header("Location", location) }
                .body("".toResponseBody())
                .build()
        }.build()

        listOf(outside, upload, lookalike).forEach { url ->
            val request = Request.Builder().url(url).header("User-Agent", "GenericClient").build()
            client.newCall(request).execute().close()
        }

        assertEquals(listOf(outside, upload, unrelated, upload, unrelated, lookalike), requests.map { it.url.toString() })
        assertEquals(
            listOf("GenericClient", wikimediaIdentity, "GenericClient", wikimediaIdentity, "GenericClient", "GenericClient"),
            requests.map { it.header("User-Agent") },
        )
    }

    private val wikimediaIdentity =
        "Mediapp/${BuildConfig.VERSION_NAME} (Android; https://github.com/gasparatodiego-blip/Mediapp-android)"
}
