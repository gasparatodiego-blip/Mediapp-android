package it.mediapp.android

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.media3.common.util.UnstableApi
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@androidx.annotation.OptIn(UnstableApi::class)
class AdaptiveFixtureTest {
    @get:Rule val compose = createComposeRule()

    @Test fun resolvesAndStartsClearHlsAndDashWithoutNetwork() {
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val path = request.url.encodedPath
            val bytes = assets.open(path.removePrefix("/")).use { it.readBytes() }
            val mime = when (path.substringAfterLast('.')) {
                "m3u8" -> "application/vnd.apple.mpegurl"
                "mpd" -> "application/dash+xml"
                "ts" -> "video/mp2t"
                else -> "video/mp4"
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(200).message("Fixture").body(bytes.toResponseBody(mime.toMediaType())).build()
        }.build()
        val resolver = DirectMediaResolver(client)
        val cases = listOf("hls/index.m3u8" to MediaFormat.HLS, "dash/index.mpd" to MediaFormat.DASH)
        var video by mutableStateOf<MediaResolution.Video?>(null)
        val started = AtomicBoolean()
        compose.setContent {
            video?.let {
                VideoPlayer(it, client, Modifier.fillMaxSize(), 0, { _, _ -> }, {},
                    { started.set(true) }, {})
            }
        }
        for ((path, expected) in cases) {
            val result = runBlocking {
                resolver.resolve("https://fixture.example.org/adaptive/$path".toHttpUrl()) as MediaResolution.Video
            }
            assertEquals(expected, result.format)
            compose.runOnIdle {
                started.set(false)
                video = result
            }
            compose.waitUntil(15_000, started::get)
        }
    }
}
