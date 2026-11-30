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
        assertTrue(model.state.value.candidates.isEmpty())
        assertEquals(url, model.state.value.input)
    }

    @Test fun singleCandidateIsVerifiedWithoutPromptingForSelection() {
        val candidate = "https://example.com/video.mp4".toHttpUrl()
        val model = LinkViewModel(
            resolver = resolving { MediaResolution.Candidates(listOf(candidate)) },
            directResolver = resolving { MediaResolution.Video(it, MediaFormat.MP4) },
        )

        model.edit("https://example.com/watch")
        model.analyze()

        assertEquals(candidate, model.state.value.video?.url)
        assertEquals(listOf(candidate), model.state.value.candidates)
        assertFalse(model.state.value.analyzing)
    }

    @Test fun failedSingleCandidateCanBeSelectedAgainWithoutResolvingThePage() {
        val page = "https://example.com/watch".toHttpUrl()
        val candidate = "https://example.com/video.mp4".toHttpUrl()
        var pageRequests = 0
        var videoRequests = 0
        val model = LinkViewModel(
            resolver = resolving {
                assertEquals(page, it)
                pageRequests++
                MediaResolution.Candidates(listOf(candidate), "Film di prova")
            },
            directResolver = resolving {
                assertEquals(candidate, it)
                videoRequests++
                if (videoRequests == 1) MediaResolution.NetworkError
                else MediaResolution.Video(it, MediaFormat.MP4)
            },
        )

        model.edit(page.toString())
        model.analyze()
        assertEquals(LinkError.Network, model.state.value.error)
        assertNull(model.state.value.video)
        assertEquals(listOf(candidate), model.state.value.candidates)
        assertEquals("Film di prova", model.state.value.title)

        model.selectCandidate(candidate)
        assertEquals(1, pageRequests)
        assertEquals(2, videoRequests)
        assertEquals(candidate, model.state.value.video?.url)
        assertNull(model.state.value.error)
        assertEquals("Film di prova", model.state.value.title)
    }

    @Test fun multipleCandidatesWaitForASelectionBeforeVerifyingVideo() {
        val first = "https://example.com/first.mp4".toHttpUrl()
        val second = "https://example.com/second.mp4".toHttpUrl()
        val verified = mutableListOf<HttpUrl>()
        val model = LinkViewModel(
            resolver = resolving { MediaResolution.Candidates(listOf(first, second)) },
            directResolver = resolving {
                verified.add(it)
                MediaResolution.Video(it, MediaFormat.MP4)
            },
        )

        model.edit("https://example.com/watch")
        model.analyze()

        assertEquals(listOf(first, second), model.state.value.candidates)
        assertTrue(verified.isEmpty())
        assertNull(model.state.value.video)
        model.selectCandidate(second)

        assertEquals(listOf(second), verified)
        assertEquals(second, model.state.value.video?.url)
    }

    @Test fun cancellingSelectedCandidateStopsVerificationAndClearsChoices() {
        val page = "https://example.com/watch"
        val first = "https://example.com/first.mp4".toHttpUrl()
        val second = "https://example.com/second.mp4".toHttpUrl()
        var cancelled = false
        val model = LinkViewModel(
            resolver = resolving { MediaResolution.Candidates(listOf(first, second)) },
            directResolver = resolving {
                try {
                    awaitCancellation()
                } finally {
                    cancelled = true
                }
            },
        )

        model.edit(page)
        model.analyze()
        model.selectCandidate(first)
        assertTrue(model.state.value.analyzing)
        model.cancel()

        assertTrue(cancelled)
        assertFalse(model.state.value.analyzing)
        assertTrue(model.state.value.candidates.isEmpty())
        assertNull(model.state.value.video)
        assertEquals(page, model.state.value.input)
    }

    @Test fun webCandidatesAreFilteredAndRequireAnExplicitChoice() {
        val candidate = "https://cdn.example.com/clip.m3u8".toHttpUrl()
        val rejected = "https://127.0.0.1/clip.mp4".toHttpUrl()
        val checked = mutableListOf<HttpUrl>()
        val model = LinkViewModel(resolving {
            checked.add(it)
            MediaResolution.Video(it, MediaFormat.HLS)
        })
        model.edit("https://example.com/watch")
        model.acceptWebCandidates(listOf(candidate, rejected, candidate))

        assertEquals(listOf(candidate), model.state.value.candidates)
        assertTrue(checked.isEmpty())
        model.selectCandidate(candidate)
        assertEquals(listOf(candidate), checked)
        assertEquals(MediaFormat.HLS, model.state.value.video?.format)
    }

    @Test fun pageTitleIsKeptThroughPlaybackAndResumeUsesOnlyTheSameVideo() {
        val source = "https://cdn.example.com/clip.mp4".toHttpUrl()
        val model = LinkViewModel(
            resolving { MediaResolution.Candidates(listOf(source), "Film di prova") },
            resolving { MediaResolution.Video(it, MediaFormat.MP4) },
        )
        model.edit("https://example.com/watch")
        model.analyze()
        val video = requireNotNull(model.state.value.video)
        assertEquals("Film di prova", model.state.value.title)
        model.savePosition(video, 13_000, 40_000)
        assertEquals(13_000L, model.resumePosition(video))
        assertEquals(0L, model.resumePosition(MediaResolution.Video(
            "https://cdn.example.com/other.mp4".toHttpUrl(), MediaFormat.MP4,
        )))
        model.savePosition(video, 40_000, 40_000)
        assertEquals(0L, model.resumePosition(video))
        model.savePosition(video, 20_000, Long.MIN_VALUE)
        assertEquals(0L, model.resumePosition(video))
    }

    @Test fun retriesTheFailedSelectedSourceAndKeepsOtherCandidates() {
        val first = "https://example.com/a.mp4".toHttpUrl()
        val chosen = "https://example.com/b.mpd".toHttpUrl()
        val expired = "https://cdn.example.com/signed.mpd?key=expired".toHttpUrl()
        val refreshed = "https://cdn.example.com/signed.mpd?key=refreshed".toHttpUrl()
        val probed = mutableListOf<HttpUrl>()
        val model = LinkViewModel(resolving { error("Unexpected page search") }, resolving {
            probed.add(it)
            MediaResolution.Video(if (probed.size == 1) expired else refreshed, MediaFormat.DASH)
        })
        model.edit("https://example.com/watch")
        model.acceptWebCandidates(listOf(first, chosen), "Titolo pagina")
        model.selectCandidate(chosen)
        assertEquals(expired, model.state.value.video?.url)
        model.playbackFailed(requireNotNull(model.state.value.video), retryAvailable = true)
        assertEquals(listOf(first, chosen), model.state.value.candidates)
        assertEquals(chosen, model.state.value.retryUrl)
        model.retryPlayback()
        assertEquals(listOf(chosen, chosen), probed)
        assertEquals(refreshed, model.state.value.video?.url)
        assertEquals("Titolo pagina", model.state.value.title)
        model.playbackFailed(requireNotNull(model.state.value.video), retryAvailable = false)
        model.retryPlayback()
        assertEquals(listOf(chosen, chosen), probed)
    }

    @Test fun aPlaybackFailureWithUnknownDurationDoesNotDiscardTheLastPosition() {
        val source = "https://public.example/video.mp4".toHttpUrl()
        val video = MediaResolution.Video(source, MediaFormat.MP4)
        val model = LinkViewModel(resolving { video })
        model.savePosition(video, 20_000, 90_000)
        model.savePosition(video, 0, Long.MIN_VALUE)
        assertEquals(20_000L, model.resumePosition(video))
        model.savePosition(video, 90_000, 90_000)
        assertEquals(0L, model.resumePosition(video))
    }

    private fun resolving(resolve: suspend (HttpUrl) -> MediaResolution): MediaResolver =
        object : MediaResolver {
            override suspend fun resolve(url: HttpUrl): MediaResolution = resolve.invoke(url)
        }
}
