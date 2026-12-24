package it.mediapp.android

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@androidx.annotation.OptIn(UnstableApi::class)
class PlaybackTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun rejectsInvalidLink() {
        enterLink("http://example.com/video.mp4")
        compose.onNodeWithText(label(R.string.error_invalid)).assertExists()
    }

    @Test fun playsAnAuthorizedHttpsMp4() {
        assumeTrue(
            "Host MDN irraggiungibile da questo ambiente: porta 443 non raggiungibile",
            hostReachable("interactive-examples.mdn.mozilla.net"),
        )
        enterLink("https://interactive-examples.mdn.mozilla.net/media/cc0-videos/flower.mp4")
        assertVideoPlays()
    }

    @Test fun retainsPausedPlayerWhenRotatingAndLeavingFullscreen() {
        assumeTrue(
            "Host MDN irraggiungibile da questo ambiente: porta 443 non raggiungibile",
            hostReachable("interactive-examples.mdn.mozilla.net"),
        )
        enterLink("https://interactive-examples.mdn.mozilla.net/media/cc0-videos/flower.mp4")
        assertVideoPlays()
        val originalView = compose.runOnUiThread {
            requireNotNull(findPlayer(compose.activity.window.decorView))
        }
        val originalPlayer = compose.runOnUiThread { requireNotNull(originalView.player) }
        val originalPosition = compose.runOnUiThread {
            originalPlayer.pause()
            originalPlayer.currentPosition
        }

        compose.onNodeWithText(label(R.string.enter_fullscreen)).performScrollTo().performClick()
        compose.onNodeWithText(label(R.string.exit_fullscreen)).assertExists()
        compose.onNodeWithText(label(R.string.video_url)).assertDoesNotExist()
        val activity = compose.activity
        compose.runOnUiThread {
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        }
        compose.waitUntil(10_000) {
            compose.runOnUiThread { activity.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE }
        }
        compose.runOnUiThread {
            val fullscreenView = findPlayer(compose.activity.window.decorView)
            assertSame(originalView, fullscreenView)
            assertSame(originalPlayer, fullscreenView?.player)
            assertTrue(!originalPlayer.playWhenReady)
            assertTrue(originalPlayer.currentPosition >= originalPosition)
            compose.activity.onBackPressedDispatcher.onBackPressed()
        }

        compose.runOnUiThread { activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT }
        compose.waitUntil(10_000) {
            compose.runOnUiThread { activity.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT }
        }
        compose.onNodeWithText(label(R.string.enter_fullscreen)).assertExists()
        compose.onNodeWithText(label(R.string.video_url)).assertExists()
        compose.runOnUiThread {
            val inlineView = findPlayer(compose.activity.window.decorView)
            assertSame(originalView, inlineView)
            assertSame(originalPlayer, inlineView?.player)
            assertTrue(originalPlayer.currentPosition >= originalPosition)
        }
    }

    @Test fun playsSintelFromTheW3cMediaEventsPage() {
        assumeTrue(
            "Host www.w3.org irraggiungibile da questo ambiente: porta 443 non raggiungibile",
            hostReachable("www.w3.org"),
        )
        assumeTrue(
            "Host media.w3.org irraggiungibile da questo ambiente: porta 443 non raggiungibile",
            hostReachable("media.w3.org"),
        )
        enterLink("https://www.w3.org/2010/05/video/mediaevents.html")
        // The W3C page declares distinct MP4 and WebM sources. The app deliberately
        // asks the user to select when more than one supported candidate is found.
        val host = "media.w3.org"
        val mp4Label = compose.activity.getString(R.string.source_option_with_format, 1, "MP4", host)
        val webmLabel = compose.activity.getString(R.string.source_option_with_format, 2, "WebM", host)
        compose.waitUntil(timeoutMillis = 30_000) {
            compose.onAllNodes(hasText(mp4Label)).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText(label(R.string.choose_source)).assertExists()
        compose.onNodeWithText(webmLabel).assertExists()
        compose.onNodeWithText(mp4Label).performScrollTo().performClick()
        assertVideoPlays()
    }

    @Test fun showsAHelpfulErrorForAnAuthorizedPageWithoutVideo() {
        enterLink("https://example.com/")
        val unsupported = hasText(label(R.string.error_unsupported))
        compose.waitUntil(timeoutMillis = 30_000) {
            compose.onAllNodes(unsupported).fetchSemanticsNodes().isNotEmpty()
        }
        compose.runOnUiThread {
            assertTrue(findPlayer(compose.activity.window.decorView) == null)
        }
    }

    @Test fun playsTheMdnInteractiveVideoFromItsRenderedFrame() {
        assumeTrue(
            "Host MDN irraggiungibile da questo ambiente: porta 443 non raggiungibile",
            hostReachable("interactive-examples.mdn.mozilla.net"),
        )
        val host = "interactive-examples.mdn.mozilla.net"
        enterLink("https://$host/pages/tabbed/video.html")
        compose.waitUntil(timeoutMillis = 30_000) {
            compose.onAllNodes(hasText(label(R.string.detected_embed))).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText(label(R.string.open_web_session)).performScrollTo().performClick()

        val scanLabel = label(R.string.web_session_scan)
        val readyToScan = hasText(scanLabel) and isEnabled()
        val returnedToLink = hasText(label(R.string.return_home))
        val noCandidates = hasText(label(R.string.web_session_no_candidates))

        // The live example is mounted by the page's own JavaScript.
        repeat(2) {
            if (compose.onAllNodes(returnedToLink).fetchSemanticsNodes().isEmpty()) {
                compose.waitUntil(timeoutMillis = 30_000) {
                    compose.onAllNodes(readyToScan).fetchSemanticsNodes().isNotEmpty()
                }
                compose.onNodeWithText(scanLabel).performClick()
                compose.waitUntil(timeoutMillis = 15_000) {
                    compose.onAllNodes(returnedToLink).fetchSemanticsNodes().isNotEmpty() ||
                        compose.onAllNodes(noCandidates).fetchSemanticsNodes().isNotEmpty()
                }
            }
        }

        assertVideoPlays()
        compose.onNodeWithText(label(R.string.choose_source)).assertDoesNotExist()
    }

    @Test fun selectsAnMp4FromTheWetMultimediaDemo() {
        enterLink(
            "https://wet-boew.github.io/gcweb-compiled-demos/" +
                "wetboew-demos/multimedia/multimedia-en.html",
        )
        val host = "wet-boew.github.io"
        val first = hasText(compose.activity.getString(R.string.source_option_with_format, 1, "WebM", host))
        val mp4 = compose.onNodeWithText(compose.activity.getString(R.string.source_option_with_format, 2, "MP4", host))
        compose.waitUntil(timeoutMillis = 30_000) {
            compose.onAllNodes(first).fetchSemanticsNodes().isNotEmpty()
        }
        mp4.performScrollTo().performClick()
        assertVideoPlays()
    }

    @Test fun playsAnAuthorizedHlsVod() {
        enterLink("https://test-streams.mux.dev/x36xhzz/x36xhzz.m3u8")
        assertVideoPlays(minimumPositionMs = 2_000)
    }

    @Test fun playsAnAuthorizedDashVod() {
        enterLink("https://dash.akamaized.net/akamai/bbb_30fps/bbb_30fps.mpd")
        assertVideoPlays(minimumPositionMs = 2_000)
    }

    private fun hostReachable(host: String, port: Int = 443, timeoutMillis: Int = 5_000): Boolean =
        runCatching {
            val address = InetAddress.getByName(host)
            Socket().use { socket ->
                socket.connect(InetSocketAddress(address, port), timeoutMillis)
                true
            }
        }.getOrDefault(false)

    private fun assertVideoPlays(minimumPositionMs: Long = 500) {
        compose.waitUntil(timeoutMillis = 60_000) {
            compose.runOnUiThread {
                val player = findPlayer(compose.activity.window.decorView)?.player
                player != null && player.videoSize.width > 0 && player.currentPosition >= minimumPositionMs
            }
        }
    }

    private fun label(id: Int): String = compose.activity.getString(id)

    private fun enterLink(url: String) {
        compose.onNode(
            hasAnyAncestor(hasTestTag("mediapp_bottom_navigation")) and hasText(label(R.string.home_tab_sources)),
        ).performClick()
        compose.onNodeWithText(label(R.string.video_url)).performTextInput(url)
        compose.onNodeWithTag("mediapp_screen_content").performScrollToNode(hasText(label(R.string.analyze)))
        compose.onNodeWithText(label(R.string.analyze)).performClick()
    }

    private fun findPlayer(view: View): PlayerView? {
        if (view is PlayerView) return view
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                findPlayer(view.getChildAt(index))?.let { return it }
            }
        }
        return null
    }
}
