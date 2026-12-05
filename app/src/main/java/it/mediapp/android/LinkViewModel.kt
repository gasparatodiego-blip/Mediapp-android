package it.mediapp.android

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.security.MessageDigest
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.HttpUrl

internal enum class LinkError {
    Invalid, Blocked, Unsupported, InvalidSource, IncompatibleFormat, AccessDenied, Network, Playback
}

internal class LinkState(
    val input: String = "",
    val analyzing: Boolean = false,
    val video: MediaResolution.Video? = null,
    val error: LinkError? = null,
    val candidates: List<HttpUrl> = emptyList(),
    val title: String? = null,
    val hasEmbeddedContent: Boolean = false,
    val retryUrl: HttpUrl? = null,
    val playbackSource: HttpUrl? = null,
    val webSourcePage: HttpUrl? = null,
    val initialWebPage: HttpUrl? = null,
    private val legacyLibraryUrl: String? = null,
    val qualities: Map<HttpUrl, VideoQuality> = emptyMap(),
) {
    val libraryUrl: String
        get() = legacyLibraryUrl ?: webSourcePage?.toString() ?: input

    val webFallbackPage: HttpUrl?
        get() = initialWebPage ?: when (error) {
            LinkError.AccessDenied, LinkError.InvalidSource, LinkError.IncompatibleFormat,
            LinkError.Playback, LinkError.Network -> webSourcePage.takeIf { retryUrl == null }
            else -> null
        }
}

internal class LinkViewModel(
    private val resolver: MediaResolver,
    private val directResolver: MediaResolver = resolver,
    val library: MediappLibrary? = null,
    private val catalogResolver: MediaResolver = resolver,
) : ViewModel() {
    private val mutableState = MutableStateFlow(LinkState())
    val state = mutableState.asStateFlow()
    private var analysis: Job? = null
    private enum class CatalogMode { None, Explicit, Saved }

    private var catalogMode = CatalogMode.None
    private var declaredVideoTitle: String? = null
    private var episodeQueue = emptyList<CatalogEpisode>()
    private data class PlaybackBookmarkKey(
        val source: HttpUrl,
        val format: MediaFormat,
    )

    private val resumePositions = linkedMapOf<PlaybackBookmarkKey, Long>()

    fun edit(input: String) {
        analysis?.cancel()
        catalogMode = CatalogMode.None
        declaredVideoTitle = null
        episodeQueue = emptyList()
        mutableState.value = LinkState(input)
    }

    fun openLink(input: String, allowInitialBrowserFallback: Boolean = true) {
        edit(input)
        analyze(allowInitialBrowserFallback)
    }

    fun openSavedLink(input: String) {
        val episodes = library?.episodeQueueFor(input).orEmpty()
        if (episodes.isNotEmpty()) {
            openEpisodes(episodes)
            return
        }
        edit(input)
        val page = MediaUrlPolicy.parse(input)
        if (page != null && (catalogResolver as? CatalogMediaResolver)?.supportsSavedItem(page) == true) {
            catalogMode = CatalogMode.Saved
        }
        analyze()
    }

    fun openCatalogLink(input: String) {
        edit(input)
        catalogMode = CatalogMode.Explicit
        analyze()
    }

    fun openDeclaredVideo(input: String, title: String) {
        edit(input)
        declaredVideoTitle = title
        analyze()
    }

    fun openEpisodes(episodes: List<CatalogEpisode>) {
        val first = episodes.firstOrNull() ?: return
        edit(first.videoUrl.toString())
        declaredVideoTitle = first.title
        episodeQueue = episodes
        analyze()
    }

    fun analyze(allowInitialBrowserFallback: Boolean = true) {
        if (mutableState.value.analyzing) return
        val input = mutableState.value.input
        val url = MediaUrlPolicy.parse(input)
        if (url == null) {
            mutableState.value = LinkState(input, error = LinkError.Invalid)
            return
        }
        val episode = episodeQueue.firstOrNull()?.takeIf { it.videoUrl == url }
        val alternatives = episode?.alternatives.orEmpty().asSequence()
            .filter { it != url && MediaUrlPolicy.allows(it) }.distinct().take(MAX_EPISODE_ALTERNATIVES).toList()
        if (episode != null && alternatives.isNotEmpty()) {
            val discovery = LinkState(input, candidates = listOf(url) + alternatives, title = episode.title)
            val preferred = preferredCandidate(discovery)
            if (preferred == null) mutableState.value = discovery else verifyCandidate(preferred, discovery)
            return
        }
        mutableState.value = LinkState(input, analyzing = true)
        val title = declaredVideoTitle
        val mode = catalogMode
        val sourceResolver = when {
            mode != CatalogMode.None -> catalogResolver
            title != null -> directResolver
            (catalogResolver as? CatalogMediaResolver)?.supportsLinkedItem(url) == true -> catalogResolver
            else -> resolver
        }
        analysis = viewModelScope.launch {
            val initialResolution = sourceResolver.resolve(url)
            val resolution = if (mode == CatalogMode.Saved && initialResolution == MediaResolution.Unsupported) {
                resolver.resolve(url)
            } else initialResolution
            val discovery = if (!allowInitialBrowserFallback && resolution == MediaResolution.PageProbeDenied) {
                LinkState(input, error = LinkError.AccessDenied)
            } else {
                resolution.toState(input, url, title)
            }
            val suggested = (resolution as? MediaResolution.Candidates)?.preferredUrl
            val candidate = preferredCandidate(discovery) ?: suggested?.takeIf { it in discovery.candidates }
            mutableState.value = candidate?.let {
                resolveCandidate(it, discovery)
            } ?: discovery
        }
    }

    fun selectCandidate(url: HttpUrl) {
        val state = mutableState.value
        if (state.analyzing || url !in state.candidates) return

        verifyCandidate(url, state)
    }

    fun chooseAnotherSource() {
        val state = mutableState.value
        if (state.video == null || state.candidates.size < 2) return
        mutableState.value = LinkState(
            state.input, candidates = state.candidates, title = state.title,
            webSourcePage = state.webSourcePage,
            qualities = state.qualities,
        )
    }

    fun retryPlayback() {
        val state = mutableState.value
        val url = state.retryUrl ?: return
        if (!state.analyzing) verifyCandidate(url, state)
    }

    private fun verifyCandidate(url: HttpUrl, state: LinkState) {
        mutableState.value = LinkState(
            state.input, analyzing = true, title = state.title, webSourcePage = state.webSourcePage,
            qualities = state.qualities,
        )
        analysis = viewModelScope.launch {
            mutableState.value = resolveCandidate(url, state)
        }
    }

    private suspend fun resolveCandidate(url: HttpUrl, state: LinkState): LinkState {
        val result = directResolver.resolve(url).toState(state.input, url)
        val legacyLibraryUrl = result.video?.let { video ->
            legacyLandingEntry(state)?.takeIf { entry ->
                entry.resumeSource == PlaybackBookmarkKey(url, video.format).storageKey()
            }?.url
        }
        return LinkState(
            state.input,
            video = result.video,
            error = if (result.error == LinkError.Unsupported) LinkError.InvalidSource else result.error,
            candidates = state.candidates,
            title = state.title,
            playbackSource = result.playbackSource,
            webSourcePage = state.webSourcePage,
            legacyLibraryUrl = legacyLibraryUrl,
            retryUrl = url.takeIf { result.error == LinkError.Network },
            qualities = state.qualities,
        )
    }

    fun acceptWebCandidates(urls: List<HttpUrl>, pageTitle: String? = null, sourcePage: HttpUrl? = null) {
        val state = mutableState.value
        if (state.analyzing) return
        val candidates = urls.asSequence().filter(MediaUrlPolicy::allows).distinct().take(10).toList()
        if (candidates.isEmpty()) return

        val discovery = LinkState(
            state.input, candidates = candidates, title = pageTitle ?: state.title,
            webSourcePage = sourcePage?.takeIf(MediaUrlPolicy::allows),
        )
        val candidate = preferredCandidate(discovery)
        if (candidate == null) {
            mutableState.value = discovery
        } else {
            verifyCandidate(candidate, discovery)
        }
    }

    private fun preferredCandidate(state: LinkState): HttpUrl? {
        val entry = library?.entry(state.libraryUrl) ?: legacyLandingEntry(state)
        val savedSource = entry?.resumeSource?.substringBefore(':')
        return state.candidates.singleOrNull()
            ?: savedSource?.let { hash -> state.candidates.firstOrNull { fingerprint(it) == hash } }
    }

    // Older builds keyed playback by the landing URL and did not retain the detail URL.
    private fun legacyLandingEntry(state: LinkState): LibraryEntry? {
        val store = library ?: return null
        if (state.input == state.libraryUrl || store.entry(state.libraryUrl) != null) return null
        return store.entry(state.input)
    }

    private fun fingerprint(source: HttpUrl): String =
        MessageDigest.getInstance("SHA-256").digest(source.toString().encodeToByteArray())
            .joinToString("") { "%02x".format(it) }

    private fun PlaybackBookmarkKey.storageKey(): String = "${fingerprint(source)}:${format.name}"

    private fun LinkState.previousVariantSource(bookmark: String?, source: HttpUrl): String? {
        if (bookmark == null || source !in qualities) return null
        val savedUrl = bookmark.substringBefore(':')
        return bookmark.takeIf { qualities.keys.any { it != source && fingerprint(it) == savedUrl } }
    }

    fun playbackStarted(playback: LinkState) {
        val store = library ?: return
        val video = playback.video ?: return
        val source = playback.playbackSource ?: return
        if (mutableState.value !== playback) return
        val previousSource = store.entry(playback.libraryUrl)?.resumeSource
        store.record(
            playback.libraryUrl,
            playback.title,
            PlaybackBookmarkKey(source, video.format).storageKey(),
            previousVariantSource = playback.previousVariantSource(previousSource, source),
        )
        if (episodeQueue.isNotEmpty()) store.saveEpisodeQueue(episodeQueue)
    }

    fun resumePosition(playback: LinkState): Long {
        val video = playback.video ?: return 0L
        val source = playback.playbackSource ?: return 0L
        val key = PlaybackBookmarkKey(source, video.format)
        if (library != null && MediappLibrary.storableUrl(playback.libraryUrl) != null) {
            val entry = library.entry(playback.libraryUrl) ?: return 0L
            return entry.positionMs.takeIf {
                entry.resumeSource == key.storageKey() || playback.previousVariantSource(entry.resumeSource, source) != null
            } ?: 0L
        }
        return resumePositions[key] ?: 0L
    }

    fun savePosition(playback: LinkState, positionMs: Long, durationMs: Long) {
        val video = playback.video ?: return
        val source = playback.playbackSource ?: return
        val current = mutableState.value
        if (durationMs <= 0 || current.analyzing || current.error != null || current.retryUrl != null) return
        if (current.video != null && current.video !== video) return
        val position = positionMs.takeIf { it >= 5_000 && it < durationMs - 5_000 } ?: 0L
        val key = PlaybackBookmarkKey(source, video.format)
        if (library != null && MediappLibrary.storableUrl(playback.libraryUrl) != null) {
            library.updateResume(playback.libraryUrl, key.storageKey(), position, durationMs)
            return
        }
        resumePositions.remove(key)
        if (position > 0L) resumePositions[key] = position
        if (resumePositions.size > MAX_RESUME_POSITIONS) {
            resumePositions.remove(resumePositions.keys.first())
        }
    }

    fun playbackCompleted(playback: LinkState) {
        val video = playback.video ?: return
        val source = playback.playbackSource ?: return
        if (mutableState.value.video === video) {
            val key = PlaybackBookmarkKey(source, video.format)
            resumePositions.remove(key)
            val remainingEpisodes = episodeQueue.drop(1)
            episodeQueue.firstOrNull()?.let { library?.completeEpisode(it) }
            episodeQueue = emptyList()
            library?.updateResume(playback.libraryUrl, key.storageKey(), 0)
            if (remainingEpisodes.isNotEmpty()) openEpisodes(remainingEpisodes)
        }
    }

    fun cancel() = edit(mutableState.value.input)

    fun playbackFailed(
        video: MediaResolution.Video, retryAvailable: Boolean, error: LinkError = LinkError.Playback,
    ) {
        mutableState.update { state ->
            if (state.video !== video) return@update state
            LinkState(
                state.input,
                error = error,
                webSourcePage = state.webSourcePage,
                candidates = state.candidates,
                title = state.title,
                retryUrl = state.playbackSource.takeIf { retryAvailable },
                qualities = state.qualities,
            )
        }
    }

    private fun MediaResolution.toState(input: String, sourceUrl: HttpUrl, title: String? = null): LinkState = when (this) {
        is MediaResolution.Video -> LinkState(input, video = this, playbackSource = sourceUrl, title = title)
        is MediaResolution.Candidates -> LinkState(input, candidates = urls, title = this.title, qualities = qualities)
        is MediaResolution.Page -> LinkState(
            input,
            error = LinkError.Unsupported.takeUnless { hasEmbeddedContent },
            title = this.title,
            hasEmbeddedContent = hasEmbeddedContent,
        )
        MediaResolution.PageProbeDenied -> LinkState(
            input,
            error = LinkError.AccessDenied,
            initialWebPage = sourceUrl.takeIf(HttpUrl::canOpenAsWebPage),
        )
        MediaResolution.AccessDenied -> LinkState(input, error = LinkError.AccessDenied)
        MediaResolution.IncompatibleFormat -> LinkState(input, error = LinkError.IncompatibleFormat)
        MediaResolution.Unsupported -> LinkState(input, error = LinkError.Unsupported)
        MediaResolution.NetworkError -> LinkState(
            input, error = LinkError.Network, title = title, retryUrl = sourceUrl.takeIf { title != null },
        )
        MediaResolution.Blocked -> LinkState(input, error = LinkError.Blocked)
    }
}

private const val MAX_RESUME_POSITIONS = 8
