package it.mediapp.android

import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.Locale
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@androidx.annotation.OptIn(UnstableApi::class)
class PlayerFixtureTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun resolvesHtmlAndPlaysLocalFixtureWithSelectableAudioAndSynchronizedSubtitles() {
        val page = "https://fixture.example.org/watch".toHttpUrl()
        val media = InstrumentationRegistry.getInstrumentation().context.assets
            .open("player-tracks.mp4").use { it.readBytes() }
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val html = request.url == page
            val start = request.header("Range")?.substringAfter("bytes=")?.substringBefore('-')?.toIntOrNull()
            val first = start ?: 0
            val body = if (html) {
                """<html><title>Fixture</title><video><source src="/player-tracks.mp4" type="video/mp4"></video></html>"""
                    .toResponseBody("text/html".toMediaType())
            } else {
                media.copyOfRange(first, media.size).toResponseBody("video/mp4".toMediaType())
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(if (!html && start != null) 206 else 200).message("Fixture")
                .body(body).apply {
                    if (!html && start != null) header("Content-Range", "bytes $first-${media.lastIndex}/${media.size}")
                }.build()
        }.build()
        val direct = DirectMediaResolver(client)
        val video = runBlocking {
            val result = HtmlMediaResolver(client, direct).resolve(page) as MediaResolution.Candidates
            direct.resolve(result.urls.single()) as MediaResolution.Video
        }

        compose.setContent {
            Column {
                VideoPlayer(
                    video = video, client = client, modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f),
                    initialPositionMs = 0, onPosition = { _, _ -> },
                    onCompleted = {}, onStarted = {}, onError = {},
                )
            }
        }
        compose.waitUntil(20_000) {
            compose.runOnUiThread {
                player(compose.activity.window.decorView)?.let { it.isPlaying && it.currentPosition > 250 } == true
            }
        }
        val active = compose.runOnUiThread { requireNotNull(player(compose.activity.window.decorView)) }
        val audio = compose.runOnUiThread { active.currentTracks.playableOptions(C.TRACK_TYPE_AUDIO) }
        val text = compose.runOnUiThread { active.currentTracks.playableOptions(C.TRACK_TYPE_TEXT) }
        assertEquals(2, audio.size)
        assertEquals(2, text.size)
        compose.onNodeWithText("Audio").performClick()
        compose.onNodeWithText(
            Locale.forLanguageTag(requireNotNull(audio.single { it.format.language in setOf("en", "eng") }.format.language))
                .displayLanguage,
        ).performClick()
        compose.waitUntil(5_000) {
            compose.runOnUiThread {
                active.trackSelectionParameters.overrides.values.any { it.type == C.TRACK_TYPE_AUDIO }
            }
        }
        compose.onNodeWithText("Sottotitoli").performClick()
        compose.onNodeWithText(
            Locale.forLanguageTag(requireNotNull(text.single { it.format.language in setOf("en", "eng") }.format.language))
                .displayLanguage,
        ).performClick()
        compose.runOnUiThread {
            active.pause()
            active.seekTo(10_000)
        }
        compose.waitUntil(10_000) {
            compose.runOnUiThread {
                active.playbackState == Player.STATE_READY &&
                    active.currentCues.cues.any { it.text.toString() == "Test subtitle" }
            }
        }
        compose.runOnUiThread {
            assertFalse(active.playWhenReady)
            assertTrue(active.currentPosition >= 10_000)
        }
        compose.onNodeWithText("Sottotitoli").performClick()
        compose.onNodeWithText("Disattivati").performClick()
        compose.runOnUiThread {
            assertTrue(C.TRACK_TYPE_TEXT in active.trackSelectionParameters.disabledTrackTypes)
            active.play()
        }
        compose.waitUntil(5_000) { compose.runOnUiThread { active.isPlaying && active.currentPosition > 10_000 } }
    }

    private fun player(view: View): Player? {
        if (view is PlayerView) return view.player
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) player(view.getChildAt(index))?.let { return it }
        }
        return null
    }
}
