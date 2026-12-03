package it.mediapp.android

import java.security.MessageDigest
import kotlinx.coroutines.CompletableDeferred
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

    @Test fun changingQualityPreservesPositionOnlyForVerifiedVariantsOfTheSameItem() {
        val page = "https://commons.wikimedia.org/wiki/File:Test.webm"
        val original = "https://upload.wikimedia.org/wikipedia/commons/a/ab/Test.webm".toHttpUrl()
        val light = "https://upload.wikimedia.org/wikipedia/commons/transcoded/a/ab/Test.webm/Test.webm.240p.vp9.webm".toHttpUrl()
        for (related in listOf(true, false)) {
            val qualities = if (related) {
                mapOf(original to VideoQuality.Original, light to VideoQuality.Resolution(240))
            } else {
                emptyMap()
            }
            val storage = mutableMapOf<String, String>()
            val catalog = resolving { MediaResolution.Candidates(listOf(original, light), "Test", qualities) }
            val direct = resolving { MediaResolution.Video(it, MediaFormat.WEBM) }
            fun newModel() = LinkViewModel(catalog, direct, MediappLibrary(storage::get) { key, value ->
                storage[key] = value
            })
            val model = newModel()
            model.openLink(page)
            model.selectCandidate(original)
            val first = model.state.value
            model.playbackStarted(first)
            model.savePosition(first, 12_000L, 28_000L)
            model.chooseAnotherSource()
            model.selectCandidate(light)
            val switched = model.state.value
            assertEquals(if (related) 12_000L else 0L, model.resumePosition(switched))
            model.playbackStarted(switched)

            if (related) {
                val reopened = newModel()
                reopened.openLink(page)
                assertEquals(light, reopened.state.value.playbackSource)
                assertEquals(12_000L, reopened.resumePosition(reopened.state.value))
            }
        }
    }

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

    @Test fun episodeQueueProbesTheNextEpisodeAfterPlaybackCompletes() {
        val episodes = listOf(
            CatalogEpisode(1, 2, "Prima puntata", "https://example.com/episode-1.mp4".toHttpUrl()),
            CatalogEpisode(2, 1, "Seconda puntata", "https://example.com/episode-2.mp4".toHttpUrl()),
        )
        val requested = mutableListOf<HttpUrl>()
        val model = LinkViewModel(
            resolver = resolving { error("Declared media must use the direct probe") },
            directResolver = resolving {
                requested += it
                MediaResolution.Video(it, MediaFormat.MP4)
            },
        )

        model.openEpisodes(episodes)
        val first = model.state.value
        assertEquals(episodes.first().title, first.title)
        model.playbackCompleted(first)
        val second = model.state.value
        assertEquals(episodes.last().title, second.title)
        model.playbackCompleted(first)
        model.playbackCompleted(second)
        assertEquals(episodes.map(CatalogEpisode::videoUrl), requested)
    }

    @Test fun retriesTheNextEpisodeAfterANetworkFailureAndKeepsItsQueue() {
        val episodes = (1..3).map { CatalogEpisode(1, it, "Episodio $it", "https://example.com/episode-$it.mp4".toHttpUrl()) }
        val requested = mutableListOf<HttpUrl>()
        val second = episodes[1]
        val model = LinkViewModel(
            resolver = resolving { error("Episode retry must use the direct probe") },
            directResolver = resolving {
                requested.add(it)
                if (it == second.videoUrl && requested.count { url -> url == it } == 1) MediaResolution.NetworkError
                else MediaResolution.Video(it, MediaFormat.MP4)
            },
        )

        model.openEpisodes(episodes)
        model.playbackCompleted(model.state.value)
        assertEquals(LinkError.Network, model.state.value.error)
        assertEquals(second.title, model.state.value.title)
        assertEquals(second.videoUrl, model.state.value.retryUrl)

        model.retryPlayback()
        assertEquals(second.videoUrl, model.state.value.video?.url)
        assertEquals(second.title, model.state.value.title)
        model.playbackCompleted(model.state.value)

        assertEquals(episodes.last().videoUrl, model.state.value.video?.url)
        assertEquals(listOf(episodes.first(), second, second, episodes.last()).map(CatalogEpisode::videoUrl), requested)
    }

    @Test fun reopeningAnEpisodeFromTheLibraryRestoresItsQueueAndPosition() {
        val storage = mutableMapOf<String, String>()
        val episodes = listOf(
            CatalogEpisode(1, 2, "Prima puntata", "https://example.com/episode-1.mp4".toHttpUrl()),
            CatalogEpisode(2, 1, "Seconda puntata", "https://example.com/episode-2.mp4".toHttpUrl()),
        )
        val direct = resolving { MediaResolution.Video(it, MediaFormat.MP4) }
        val pageResolver = resolving { error("Resuming a queued episode must use the direct probe") }
        fun newModel() = LinkViewModel(pageResolver, direct, MediappLibrary(storage::get) { key, value ->
            storage[key] = value
        })
        val original = newModel()
        original.openEpisodes(episodes)
        val first = original.state.value
        original.playbackStarted(first)
        original.savePosition(first, 12_000, 28_000)

        val reopened = newModel()
        reopened.openSavedLink(episodes.first().videoUrl.toString())
        val resumed = reopened.state.value
        assertEquals(12_000L, reopened.resumePosition(resumed))
        reopened.playbackCompleted(resumed)
        val next = reopened.state.value
        assertEquals(episodes.last().videoUrl, next.video?.url)
        assertEquals("Seconda puntata", next.title)
        val restartedDuringTransition = newModel()
        restartedDuringTransition.openSavedLink(episodes.first().videoUrl.toString())
        val continued = restartedDuringTransition.state.value
        assertEquals(next.video?.url, continued.video?.url)
        restartedDuringTransition.playbackStarted(continued)
        restartedDuringTransition.playbackCompleted(continued)
        assertTrue(newModel().library?.episodeQueueFor(next.input).orEmpty().isEmpty())
        assertTrue(newModel().library?.episodeQueueFor(first.input).orEmpty().isEmpty())
    }

    @Test fun choosesAnEpisodeAlternativeAndResumesItWithTheOriginalQueue() {
        val storage = mutableMapOf<String, String>()
        val primary = "https://example.com/episode-1.mp4".toHttpUrl()
        val alternative = "https://example.com/episode-1.webm".toHttpUrl()
        val temporary = "https://example.com/episode-1.m4v?token=temporary".toHttpUrl()
        val next = "https://example.com/episode-2.mp4".toHttpUrl()
        val first = CatalogEpisode(1, 1, "Prima", primary, listOf(alternative, temporary))
        val second = CatalogEpisode(1, 2, "Seconda", next)
        val requested = mutableListOf<HttpUrl>()
        val direct = resolving {
            requested.add(it)
            if (it == primary) MediaResolution.Unsupported
            else MediaResolution.Video(it, if (it == alternative) MediaFormat.WEBM else MediaFormat.MP4)
        }
        fun newModel() = LinkViewModel(direct, library = MediappLibrary(storage::get) { key, value -> storage[key] = value })
        val original = newModel()
        original.openEpisodes(listOf(first, second))
        assertEquals(listOf(primary, alternative, temporary), original.state.value.candidates)
        assertTrue(requested.isEmpty())
        original.selectCandidate(primary)
        assertEquals(LinkError.InvalidSource, original.state.value.error)
        original.selectCandidate(alternative)
        val playing = original.state.value
        assertEquals(primary.toString(), playing.libraryUrl)
        original.playbackStarted(playing)
        original.savePosition(playing, 12_000, 28_000)

        assertTrue(storage.values.none { "token=temporary" in it })
        val reopened = newModel()
        reopened.openSavedLink(primary.toString())
        val resumed = reopened.state.value
        assertEquals(listOf(primary, alternative), resumed.candidates)
        assertEquals(alternative, resumed.video?.url)
        assertEquals(12_000L, reopened.resumePosition(resumed))
        reopened.playbackCompleted(resumed)
        assertEquals(next, reopened.state.value.video?.url)
        assertEquals(listOf(primary, alternative, alternative, next), requested)
    }

    @Test fun watchingAnotherSeriesKeepsTheEarlierQueueAndItsBookmark() {
        val storage = mutableMapOf<String, String>()
        val direct = resolving { MediaResolution.Video(it, MediaFormat.MP4) }
        fun openModel() = LinkViewModel(direct, direct, MediappLibrary(storage::get) { key, value ->
            storage[key] = value
        })
        fun queue(series: String) = (1..2).map { number ->
            CatalogEpisode(1, number, "Serie $series, episodio $number", "https://example.com/$series/$number.mp4".toHttpUrl())
        }
        val firstSeries = queue("a")
        val secondSeries = queue("b")
        val model = openModel()
        model.openEpisodes(firstSeries)
        val first = model.state.value
        model.playbackStarted(first)
        model.savePosition(first, 12_000, 30_000)
        model.openEpisodes(secondSeries)
        model.playbackStarted(model.state.value)

        val reopened = openModel()
        reopened.openSavedLink(first.input)
        val resumed = reopened.state.value
        assertEquals(firstSeries.first().title, resumed.title)
        assertEquals(12_000L, reopened.resumePosition(resumed))
        reopened.playbackCompleted(resumed)
        assertEquals(firstSeries.last().videoUrl, reopened.state.value.video?.url)
        val next = openModel()
        assertEquals(firstSeries.last().videoUrl, next.library?.episodeQueueFor(first.input)?.first()?.videoUrl)
        next.openEpisodes(firstSeries.drop(1))
        next.playbackStarted(next.state.value)
        next.playbackCompleted(next.state.value)
        assertTrue(openModel().library?.episodeQueueFor(first.input).orEmpty().isEmpty())
        assertEquals(secondSeries, openModel().library?.episodeQueueFor(secondSeries.first().videoUrl.toString()))
    }

    @Test fun completionAdvancesSavedHistoryWhenTheCurrentQueueCannotBeSaved() {
        val storage = mutableMapOf<String, String>()
        val previous = "https://example.com/previous.mp4"
        val second = CatalogEpisode(1, 2, "Seconda", "https://example.com/second.mp4".toHttpUrl())
        val savedThird = CatalogEpisode(1, 3, "Terza", "https://example.com/third.mp4".toHttpUrl())
        val temporary = savedThird.copy(videoUrl = "https://example.com/third.mp4?fixture=temporary".toHttpUrl())
        val unrelated = second.copy(number = 4, title = "Altro episodio")
        val otherAnchor = "https://other.example/previous.mp4"
        val exhaustedAnchor = "https://example.com/other-previous.mp4"
        fun newLibrary() = MediappLibrary(storage::get) { key, value -> storage[key] = value }
        val library = newLibrary()
        library.saveEpisodeQueue(listOf(second, savedThird), previous)
        library.saveEpisodeQueue(listOf(second), exhaustedAnchor)
        library.saveEpisodeQueue(listOf(unrelated), otherAnchor)
        val direct = resolving { MediaResolution.Video(it, MediaFormat.MP4) }
        val model = LinkViewModel(direct, direct, library)

        model.openEpisodes(listOf(second.copy(title = "Seconda, aggiornata"), temporary))
        val playback = model.state.value
        model.playbackStarted(playback)
        assertEquals(listOf(second, savedThird), library.episodeQueueFor(previous))
        model.playbackCompleted(playback)

        val reopened = newLibrary()
        assertEquals(temporary.videoUrl, model.state.value.video?.url)
        assertEquals(listOf(savedThird), reopened.episodeQueueFor(previous))
        assertTrue(reopened.episodeQueueFor(exhaustedAnchor).isEmpty())
        assertEquals(listOf(unrelated), reopened.episodeQueueFor(otherAnchor))
        assertTrue(storage.values.none { "fixture=temporary" in it })
    }

    @Test fun aQueueWithATemporaryUrlIsNeverWrittenToTheLibrary() {
        val storage = mutableMapOf<String, String>()
        val episodes = listOf(
            CatalogEpisode(1, 1, "Prima", "https://example.com/episode-1.mp4".toHttpUrl()),
            CatalogEpisode(1, 2, "Seconda", "https://example.com/episode-2.mp4?token=temporary".toHttpUrl()),
        )
        val library = MediappLibrary(storage::get) { key, value -> storage[key] = value }
        val model = LinkViewModel(resolving { MediaResolution.Video(it, MediaFormat.MP4) }, library = library)
        model.openEpisodes(episodes)
        model.playbackStarted(model.state.value)

        assertTrue(storage.values.none { "token=temporary" in it })
        assertTrue(library.episodeQueueFor(episodes.first().videoUrl.toString()).isEmpty())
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

    @Test fun retriesAnInitiallyUnreachableCandidateWithoutResolvingThePageAgain() {
        val page = "https://example.com/watch".toHttpUrl()
        val first = "https://example.com/first.mp4".toHttpUrl()
        val chosen = "https://example.com/second.webm".toHttpUrl()
        val pageRequests = mutableListOf<HttpUrl>()
        val verified = mutableListOf<HttpUrl>()
        val model = LinkViewModel(
            resolver = resolving {
                pageRequests.add(it)
                MediaResolution.Candidates(listOf(first, chosen), "Video di prova")
            },
            directResolver = resolving {
                verified.add(it)
                if (verified.size < 3) MediaResolution.NetworkError else MediaResolution.Video(it, MediaFormat.WEBM)
            },
        )

        model.openLink(page.toString())
        model.selectCandidate(chosen)
        assertEquals(LinkError.Network, model.state.value.error)
        assertEquals(chosen, model.state.value.retryUrl)
        assertEquals(listOf(first, chosen), model.state.value.candidates)

        model.retryPlayback()
        assertEquals(chosen, model.state.value.retryUrl)
        model.retryPlayback()

        assertEquals(listOf(page), pageRequests)
        assertEquals(listOf(chosen, chosen, chosen), verified)
        assertEquals(chosen, model.state.value.video?.url)
        assertEquals("Video di prova", model.state.value.title)
        assertNull(model.state.value.retryUrl)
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

    @Test fun aDeniedNativeRecoveryDoesNotAutomaticallyReopenTheBrowser() {
        val page = "https://example.com/episode.html".toHttpUrl()
        val model = LinkViewModel(resolver = resolving { MediaResolution.PageProbeDenied })

        model.openLink(page.toString())
        assertEquals(page, model.state.value.webFallbackPage)

        model.openLink(page.toString(), allowInitialBrowserFallback = false)
        assertEquals(LinkError.AccessDenied, model.state.value.error)
        assertNull(model.state.value.webFallbackPage)
        assertNull(model.state.value.video)
    }

    @Test fun deniedW3SchoolsCandidateReturnsToOriginalWebPlayer() {
        val page = "https://www.w3schools.com/html/html5_video.asp".toHttpUrl()
        val mp4 = checkNotNull(page.resolve("mov_bbb.mp4"))
        val ogg = checkNotNull(page.resolve("mov_bbb.ogg"))
        val model = LinkViewModel(
            resolver = resolving { MediaResolution.AccessDenied },
            directResolver = resolving {
                assertEquals(mp4, it)
                MediaResolution.AccessDenied
            },
        )

        model.openLink(page.toString())
        assertNull(model.state.value.webFallbackPage)
        model.acceptWebCandidates(listOf(mp4, ogg), sourcePage = page)
        assertNull(model.state.value.webFallbackPage)
        model.selectCandidate(mp4)

        assertEquals(LinkError.AccessDenied, model.state.value.error)
        assertEquals(page, model.state.value.webFallbackPage)
        assertEquals(listOf(mp4, ogg), model.state.value.candidates)
        assertNull(model.state.value.video)
    }

    @Test fun webPlaybackRecordsAndResumesTheDetailInsteadOfTheLandingPage() {
        val records = mutableMapOf<String, String>()
        val store = MediappLibrary(records::get) { key, value -> records[key] = value }
        val home = "https://example.com/"
        val detail = "https://example.com/detail".toHttpUrl()
        val media = "https://example.com/video.mp4".toHttpUrl()
        val direct = resolving { MediaResolution.Video(it, MediaFormat.MP4) }
        val model = LinkViewModel(direct, direct, store)
        model.edit(home)
        model.acceptWebCandidates(listOf(media), "Video di prova", detail)

        val playback = model.state.value
        model.playbackStarted(playback)
        model.savePosition(playback, 12_000, 30_000)

        assertNull(store.entry(home))
        assertEquals(12_000L, store.entry(detail.toString())?.positionMs)
        assertEquals(12_000L, model.resumePosition(playback))
        model.playbackCompleted(playback)
        assertEquals(0L, store.entry(detail.toString())?.positionMs)
    }

    @Test fun resumesLegacyLandingBookmarkOnlyForTheSameVerifiedWebMedia() {
        val landing = "https://example.com/"
        val detail = "https://example.com/detail".toHttpUrl()
        val otherDetail = "https://example.com/other".toHttpUrl()
        val remembered = "https://example.com/remembered.mp4".toHttpUrl()
        val different = "https://example.com/different.mp4".toHttpUrl()
        val fingerprint = MessageDigest.getInstance("SHA-256")
            .digest(remembered.toString().encodeToByteArray()).joinToString("") { "%02x".format(it) }
        val records = mutableMapOf("entries_v2" to "$landing\t1\t1\t1\t${fingerprint}:MP4\t12000\tTitolo")
        val store = MediappLibrary(records::get) { key, value -> records[key] = value }
        val direct = resolving { MediaResolution.Video(it, MediaFormat.MP4) }
        val model = LinkViewModel(direct, direct, store)

        model.edit(landing)
        model.acceptWebCandidates(listOf(different), sourcePage = otherDetail)
        val unrelated = model.state.value
        assertEquals(0L, model.resumePosition(unrelated))
        model.playbackStarted(unrelated)
        assertEquals(12_000L, store.entry(landing)?.positionMs)
        assertTrue(requireNotNull(store.entry(otherDetail.toString())).watched)

        model.edit(landing)
        model.acceptWebCandidates(listOf(different, remembered), sourcePage = detail)
        val resumed = model.state.value
        assertEquals(remembered, resumed.playbackSource)
        assertEquals(12_000L, model.resumePosition(resumed))
        model.playbackStarted(resumed)
        model.playbackCompleted(resumed)
        assertEquals(0L, store.entry(landing)?.positionMs)
        assertNull(store.entry(detail.toString()))
    }

    @Test fun singleWebCandidateOpensPlaybackOnlyAfterVerification() {
        val candidate = "https://cdn.example.com/clip.mp4".toHttpUrl()
        val resolved = "https://media.example.com/clip.mp4".toHttpUrl()
        val probe = CompletableDeferred<MediaResolution>()
        val model = LinkViewModel(
            resolving { error("Unexpected page search") },
            resolving {
                assertEquals(candidate, it)
                probe.await()
            },
        )
        model.edit("https://example.com/watch")
        model.acceptWebCandidates(listOf(candidate, candidate), "Video di prova")

        assertTrue(model.state.value.analyzing)
        assertNull(model.state.value.video)
        probe.complete(MediaResolution.Video(resolved, MediaFormat.MP4))
        assertEquals(resolved, model.state.value.video?.url)
        assertEquals(candidate, model.state.value.playbackSource)
        assertEquals("Video di prova", model.state.value.title)
    }

    @Test fun singleWebCandidateDeniedByServerDoesNotOpenPlayback() {
        val candidate = "https://cdn.example.com/restricted.mp4".toHttpUrl()
        val model = LinkViewModel(resolving { MediaResolution.AccessDenied })
        model.edit("https://example.com/watch")
        model.acceptWebCandidates(listOf(candidate))

        assertEquals(LinkError.AccessDenied, model.state.value.error)
        assertNull(model.state.value.video)
    }

    @Test fun webCandidatesAreFilteredAndRequireAnExplicitChoice() {
        val candidate = "https://cdn.example.com/clip.m3u8".toHttpUrl()
        val alternative = "https://cdn.example.com/clip.mpd".toHttpUrl()
        val rejected = "https://127.0.0.1/clip.mp4".toHttpUrl()
        val checked = mutableListOf<HttpUrl>()
        val model = LinkViewModel(resolving {
            checked.add(it)
            MediaResolution.Video(it, MediaFormat.HLS)
        })
        model.edit("https://example.com/watch")
        model.acceptWebCandidates(listOf(candidate, rejected, alternative, candidate))

        assertEquals(listOf(candidate, alternative), model.state.value.candidates)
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
        val playback = model.state.value
        assertEquals("Film di prova", playback.title)
        model.savePosition(playback, 13_000, 40_000)
        assertEquals(13_000L, model.resumePosition(playback))

        val otherSource = "https://cdn.example.com/other.mp4".toHttpUrl()
        val otherPlayback = LinkState(
            video = playback.video,
            playbackSource = otherSource,
        )
        assertEquals(0L, model.resumePosition(otherPlayback))
        model.savePosition(playback, 40_000, 40_000)
        assertEquals(0L, model.resumePosition(playback))
        model.savePosition(playback, 20_000, Long.MIN_VALUE)
        assertEquals(0L, model.resumePosition(playback))
    }

    @Test fun retriesTheFailedSelectedSourceAndKeepsOtherCandidates() {
        val first = "https://example.com/a.mp4".toHttpUrl()
        val chosen = "https://example.com/b.mpd".toHttpUrl()
        val expired = "https://cdn.example.com/signed.mpd?key=expired".toHttpUrl()
        val refreshed = "https://cdn.example.com/signed.mpd?key=refreshed".toHttpUrl()
        val probed = mutableListOf<HttpUrl>()
        val model = LinkViewModel(resolving { error("Unexpected page search") }, resolving {
            probed.add(it)
            when (probed.size) {
                1 -> MediaResolution.Video(expired, MediaFormat.DASH)
                2 -> MediaResolution.NetworkError
                else -> MediaResolution.Video(refreshed, MediaFormat.DASH)
            }
        })
        model.edit("https://example.com/watch")
        model.acceptWebCandidates(listOf(first, chosen), "Titolo pagina")
        model.selectCandidate(chosen)
        val initialPlayback = model.state.value
        assertEquals(expired, initialPlayback.video?.url)
        model.savePosition(initialPlayback, 13_000, 40_000)
        model.playbackFailed(requireNotNull(initialPlayback.video), retryAvailable = true)
        assertEquals(listOf(first, chosen), model.state.value.candidates)
        assertEquals(chosen, model.state.value.retryUrl)
        model.retryPlayback()
        assertEquals(LinkError.Network, model.state.value.error)
        assertEquals(chosen, model.state.value.retryUrl)
        model.retryPlayback()
        assertEquals(listOf(chosen, chosen, chosen), probed)
        val refreshedPlayback = model.state.value
        assertEquals(refreshed, refreshedPlayback.video?.url)
        assertEquals("Titolo pagina", refreshedPlayback.title)
        assertEquals(13_000L, model.resumePosition(refreshedPlayback))
        model.savePosition(initialPlayback, 0, 40_000)
        assertEquals(13_000L, model.resumePosition(refreshedPlayback))
        model.playbackFailed(requireNotNull(model.state.value.video), retryAvailable = false)
        model.retryPlayback()
        assertEquals(listOf(chosen, chosen, chosen), probed)
    }

    @Test fun keepsLastPositionWhenFailedPlayerSendsLateCallbacksDuringRefresh() {
        val source = "https://public.example/video.mp4".toHttpUrl()
        val expired = "https://cdn.example.com/expired.mp4".toHttpUrl()
        val refreshed = "https://cdn.example.com/refreshed.mp4".toHttpUrl()
        val refresh = CompletableDeferred<MediaResolution>()
        val model = LinkViewModel(
            resolving { MediaResolution.Video(expired, MediaFormat.MP4) },
            resolving { refresh.await() },
        )

        model.edit(source.toString())
        model.analyze()
        val failedPlayback = model.state.value
        model.savePosition(failedPlayback, 20_000, 90_000)
        model.playbackFailed(requireNotNull(failedPlayback.video), retryAvailable = true)
        model.savePosition(failedPlayback, 0, 90_000)
        assertEquals(20_000L, model.resumePosition(failedPlayback))

        model.retryPlayback()
        assertTrue(model.state.value.analyzing)
        model.savePosition(failedPlayback, 0, 90_000)
        refresh.complete(MediaResolution.Video(refreshed, MediaFormat.MP4))

        val currentPlayback = model.state.value
        assertEquals(refreshed, currentPlayback.video?.url)
        assertEquals(20_000L, model.resumePosition(currentPlayback))
    }

    @Test fun aPlaybackFailureWithUnknownDurationDoesNotDiscardTheLastPosition() {
        val source = "https://public.example/video.mp4".toHttpUrl()
        val video = MediaResolution.Video(source, MediaFormat.MP4)
        val model = LinkViewModel(resolving { video })
        model.edit(source.toString())
        model.analyze()
        val playback = model.state.value
        model.savePosition(playback, 20_000, 90_000)
        model.savePosition(playback, 0, Long.MIN_VALUE)
        assertEquals(20_000L, model.resumePosition(playback))
        model.savePosition(playback, 90_000, 90_000)
        assertEquals(0L, model.resumePosition(playback))
    }

    @Test fun switchingVideosRetainsRecentPositionsAndEvictsTheOldest() {
        val model = LinkViewModel(resolving { MediaResolution.Video(it, MediaFormat.MP4) })
        fun open(index: Int): LinkState {
            model.edit("https://example.com/video-$index.mp4")
            model.analyze()
            return model.state.value
        }

        for (index in 1..8) {
            model.savePosition(open(index), (10_000 + index).toLong(), 90_000)
        }
        assertEquals(10_001L, model.resumePosition(open(1)))
        model.savePosition(open(9), 10_009L, 90_000)
        assertEquals(0L, model.resumePosition(open(1)))
        assertEquals(10_002L, model.resumePosition(open(2)))
        assertEquals(10_009L, model.resumePosition(open(9)))
    }

    @Test fun completionClearsTheCurrentBookmarkWithoutKnowingDuration() {
        val source = "https://example.com/video.mp4"
        val model = LinkViewModel(resolving { MediaResolution.Video(it, MediaFormat.MP4) })
        model.edit(source)
        model.analyze()
        val old = model.state.value
        model.savePosition(old, 20_000, 60_000)
        model.analyze()
        val active = model.state.value

        model.playbackCompleted(old)
        assertEquals(20_000L, model.resumePosition(active))
        model.playbackCompleted(active)
        assertEquals(0L, model.resumePosition(active))
    }

    @Test fun resolvesTheSameCandidateAndResumesFromDiskAfterReopeningThePage() {
        val page = "https://archive.org/details/example-film"
        val first = "https://example.com/a.mp4".toHttpUrl()
        val chosen = "https://example.com/b.mp4".toHttpUrl()
        val preferences = mutableMapOf<String, String>()
        fun store() = MediappLibrary(preferences::get) { key, value -> preferences[key] = value }
        fun openModel() = LinkViewModel(
            resolving { MediaResolution.Candidates(listOf(first, chosen), "Film") },
            resolving { MediaResolution.Video(it, MediaFormat.MP4) },
            store(),
        )

        val original = openModel()
        original.openLink(page)
        original.selectCandidate(chosen)
        assertTrue(store().entries.value.isEmpty())
        val playback = original.state.value
        original.playbackStarted(playback)
        original.savePosition(playback, 13_000, 40_000)

        val reopened = openModel()
        reopened.openLink(page)
        val resumed = reopened.state.value
        assertEquals(chosen, resumed.playbackSource)
        assertEquals(13_000L, reopened.resumePosition(resumed))
        reopened.playbackStarted(resumed)
        reopened.playbackCompleted(resumed)
        assertEquals(0L, store().entry(page)?.positionMs)
        assertTrue(requireNotNull(store().entry(page)).watched)
        reopened.chooseAnotherSource()
        assertEquals(listOf(first, chosen), reopened.state.value.candidates)
        reopened.selectCandidate(first)
        assertEquals(first, reopened.state.value.playbackSource)
        assertEquals(0L, reopened.resumePosition(reopened.state.value))
    }

    private fun resolving(resolve: suspend (HttpUrl) -> MediaResolution): MediaResolver =
        object : MediaResolver {
            override suspend fun resolve(url: HttpUrl): MediaResolution = resolve.invoke(url)
        }
}
