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
        assertTrue(model.state.value.candidates.isEmpty())
        assertFalse(model.state.value.analyzing)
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

    private fun resolving(resolve: suspend (HttpUrl) -> MediaResolution): MediaResolver =
        object : MediaResolver {
            override suspend fun resolve(url: HttpUrl): MediaResolution = resolve.invoke(url)
        }
}
