package it.mediapp.android

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LinkViewModelTest {
    @Before fun setup() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun cleanup() = Dispatchers.resetMain()

    @Test fun invalidUrlNeverReachesResolver() {
        val model = LinkViewModel(object : MediaResolver {
            override suspend fun resolve(url: HttpUrl): MediaResolution = error("Unexpected resolution")
        })
        model.edit("http://example.com/video.mp4")
        model.analyze()
        assertEquals(LinkError.Invalid, model.state.value.error)
    }

    @Test fun singleCandidateOpensDirectlyAndPlaybackErrorsStayScoped() {
        val url = "https://interactive-examples.mdn.mozilla.net/media/cc0-videos/flower.mp4".toHttpUrl()
        val candidate = MediaCandidate(url, MediaKind.Mp4, referer = null, score = 0)
        val model = LinkViewModel(object : MediaResolver {
            override suspend fun resolve(url: HttpUrl): MediaResolution =
                MediaResolution.Candidates(listOf(candidate))
        })
        model.edit(url.toString())
        model.analyze()
        assertSame(candidate, model.state.value.video)
        assertFalse(model.state.value.analyzing)

        model.playbackFailed(MediaCandidate(url, MediaKind.Mp4, referer = null, score = 0))
        assertSame(candidate, model.state.value.video)
        model.playbackFailed(candidate)
        assertNull(model.state.value.video)
        assertEquals(LinkError.Playback, model.state.value.error)
    }

    @Test fun cancelStopsInFlightResolutionAndKeepsInput() {
        var cancelled = false
        val model = LinkViewModel(object : MediaResolver {
            override suspend fun resolve(url: HttpUrl): MediaResolution {
                try {
                    awaitCancellation()
                } finally {
                    cancelled = true
                }
            }
        })
        val url = "https://example.com/video.mp4"
        model.edit(url)
        model.analyze()
        assertTrue(model.state.value.analyzing)
        model.cancel()
        assertTrue(cancelled)
        assertFalse(model.state.value.analyzing)
        assertNull(model.state.value.video)
        assertEquals(url, model.state.value.input)
    }
}
