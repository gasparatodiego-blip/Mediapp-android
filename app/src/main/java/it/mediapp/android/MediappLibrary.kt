package it.mediapp.android

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.HttpUrl.Companion.toHttpUrl

internal const val MAX_SAVED_SOURCES = 25

internal data class LibraryEntry(
    val url: String,
    val title: String?,
    val favorite: Boolean = false,
    val saved: Boolean = false,
    val watched: Boolean = false,
    val resumeSource: String? = null,
    val positionMs: Long = 0,
    val lastViewedAtMs: Long = 0,
    val durationMs: Long = 0,
)

internal data class SavedSource(val url: String, val enabled: Boolean = true)

private data class StoredEpisodeQueue(val resumeFrom: String, val episodes: List<CatalogEpisode>)

internal class MediappLibrary(
    read: (String) -> String?,
    private val write: (String, String) -> Unit,
) {
    constructor(context: Context) : this(context.getSharedPreferences("mediapp_library", Context.MODE_PRIVATE))

    private constructor(preferences: SharedPreferences) : this(
        { key -> preferences.getString(key, null) },
        { key, value -> preferences.edit().putString(key, value).apply() },
    )

    private val libraryEntries = MutableStateFlow(
        (read(ENTRIES_KEY)?.lineSequence()?.mapNotNull(::parseCurrentEntry)
            ?: read(PREVIOUS_ENTRIES_KEY)?.lineSequence()?.mapNotNull(::parseEntry)
            ?: read(LEGACY_ENTRIES_KEY).orEmpty().lineSequence().mapNotNull(::parseLegacyEntry))
            .distinctBy(LibraryEntry::url).toList(),
    )
    val entries = libraryEntries.asStateFlow()

    private val sourceRecords = (read(SOURCES_KEY) ?: read(PREVIOUS_SOURCES_KEY)).orEmpty().lines()
    private val savedSources = MutableStateFlow(
        sourceRecords.mapNotNull { line ->
            storableUrl(line.substringBefore('\t'))?.let { SavedSource(it, !line.endsWith("\t0")) }
        }.distinctBy(SavedSource::url).take(MAX_SAVED_SOURCES).toList(),
    )
    val sources = savedSources.asStateFlow()
    private var listMembers = sourceRecords.filter { it.startsWith("@list\t") }
        .mapNotNull { storableUrl(it.substringAfter('\t')) }.associateWith { list ->
            sourceRecords.mapNotNull { line ->
                line.takeIf { it.startsWith("@member\t$list\t") }?.substringAfterLast('\t')?.let(::storableUrl)
            }.toSet()
        }
    private var managedSources = sourceRecords.filter { it.startsWith("@managed\t") }
        .mapNotNull { storableUrl(it.substringAfter('\t')) }.toSet()
    private val savedSourceLists = MutableStateFlow(listMembers.keys.toList())
    val sourceLists = savedSourceLists.asStateFlow()
    private var storedEpisodeQueue = read(EPISODE_QUEUE_KEY)?.let(::parseEpisodeQueue)

    @Synchronized
    fun episodeQueueFor(url: String): List<CatalogEpisode> =
        storedEpisodeQueue?.takeIf { it.resumeFrom == storableUrl(url) }?.episodes.orEmpty()

    @Synchronized
    fun saveEpisodeQueue(episodes: List<CatalogEpisode>, resumeFrom: String? = episodes.firstOrNull()?.videoUrl?.toString()) {
        val sanitized = episodes.takeIf { it.size <= MAX_STORED_EPISODES }
            ?.mapNotNull { episode ->
                if (episode.season < 1 || episode.number < 1) return@mapNotNull null
                val url = storableUrl(episode.videoUrl.toString()) ?: return@mapNotNull null
                val title = sanitizeWebPageTitle(episode.title) ?: return@mapNotNull null
                episode.copy(title = title, videoUrl = url.toHttpUrl())
            }
            ?.takeIf { it.size == episodes.size }
            .orEmpty()
        val snapshot = resumeFrom?.let(::storableUrl)?.takeIf { sanitized.isNotEmpty() }
            ?.let { StoredEpisodeQueue(it, sanitized) }
        if (storedEpisodeQueue == snapshot) return
        val serialized = snapshot?.episodes?.joinToString("\n", prefix = "${snapshot.resumeFrom}\n") { episode ->
            "${episode.season}\t${episode.number}\t${episode.videoUrl}\t${episode.title}"
        }.orEmpty()
        write(EPISODE_QUEUE_KEY, serialized)
        storedEpisodeQueue = snapshot
    }

    fun entry(url: String): LibraryEntry? {
        val canonical = storableUrl(url) ?: return null
        return entries.value.firstOrNull { it.url == canonical }
    }

    @Synchronized
    fun record(url: String, title: String?, source: String? = null) {
        val canonical = storableUrl(url) ?: return
        val current = libraryEntries.value
        val previous = current.firstOrNull { it.url == canonical } ?: LibraryEntry(canonical, null)
        val keepPosition = source == null || source == previous.resumeSource
        val entry = previous.copy(
            title = sanitizeWebPageTitle(title) ?: previous.title,
            watched = true,
            lastViewedAtMs = System.currentTimeMillis(),
            durationMs = if (keepPosition) previous.durationMs else 0,
            resumeSource = previous.resumeSource.takeIf { keepPosition },
            positionMs = if (keepPosition) previous.positionMs else 0,
        )
        saveEntries(listOf(entry) + current.filterNot { it.url == canonical })
    }

    @Synchronized
    fun toggleSaved(url: String, title: String?) = updateEntry(url) {
        it.copy(saved = !it.saved, title = it.title ?: sanitizeWebPageTitle(title))
    }

    @Synchronized
    fun toggleFavorite(url: String, title: String? = null) = updateEntry(url) {
        it.copy(favorite = !it.favorite, title = it.title ?: sanitizeWebPageTitle(title))
    }

    @Synchronized
    fun updateResume(url: String, source: String, positionMs: Long, durationMs: Long = 0) = updateEntry(url) {
        when {
            !it.watched -> it
            positionMs > 0 -> it.copy(resumeSource = source, positionMs = positionMs, durationMs = durationMs)
            it.resumeSource == source -> it.copy(resumeSource = null, positionMs = 0, durationMs = 0)
            else -> it
        }
    }

    private fun updateEntry(url: String, update: (LibraryEntry) -> LibraryEntry) {
        val canonical = storableUrl(url) ?: return
        val current = libraryEntries.value
        val previous = current.firstOrNull { it.url == canonical }
        val updated = update(previous ?: LibraryEntry(canonical, null))
        saveEntries(
            if (previous == null) listOf(updated) + current
            else current.map { if (it.url == canonical) updated else it },
        )
    }

    fun addSource(url: String): Boolean = addSources(listOf(url)).added == 1

    @Synchronized
    fun addSources(urls: List<String>): SourceBatchResult {
        val current = savedSources.value
        val (updated, result) = mergeSources(current, urls)
        val addedManually = updated.drop(current.size).map(SavedSource::url)
        saveSources(updated, managed = managedSources - addedManually.toSet())
        return result
    }

    @Synchronized
    fun applySourceList(list: String, urls: List<String>): SourceBatchResult {
        val previous = listMembers[list].orEmpty()
        val incoming = urls.mapNotNull(::storableUrl).toSet()
        val otherMembers = listMembers.filterKeys { it != list }.values.flatten().toSet()
        val retired = (previous - incoming - otherMembers).intersect(managedSources)
        val current = savedSources.value.filterNot { it.url in retired }
        val manuallyRemoved = previous - savedSources.value.mapTo(mutableSetOf(), SavedSource::url)
        val (updated, counts) = mergeSources(current, urls.filterNot { storableUrl(it) in manuallyRemoved })
        val accepted = updated.mapTo(mutableSetOf(), SavedSource::url)
        val updatedMembers = listMembers + (list to incoming.intersect(accepted + manuallyRemoved))
        val updatedManaged = (managedSources - retired) + (accepted - current.mapTo(mutableSetOf(), SavedSource::url))
        saveSources(updated, updatedMembers, updatedManaged)
        return counts
    }

    @Synchronized
    fun detachSourceList(list: String) {
        val remaining = listMembers - list
        val stillManaged = managedSources.intersect(remaining.values.flatten().toSet())
        saveSources(savedSources.value, remaining, stillManaged)
    }

    private fun mergeSources(current: List<SavedSource>, urls: List<String>): Pair<List<SavedSource>, SourceBatchResult> {
        val known = current.mapTo(mutableSetOf(), SavedSource::url)
        val additions = mutableListOf<SavedSource>()
        var duplicate = 0
        var invalid = 0
        var overLimit = 0
        for (url in urls) {
            val canonical = storableUrl(url)
            when {
                canonical == null -> invalid++
                !known.add(canonical) -> duplicate++
                current.size + additions.size >= MAX_SAVED_SOURCES -> overLimit++
                else -> additions.add(SavedSource(canonical))
            }
        }
        return (current + additions) to SourceBatchResult(additions.size, duplicate, invalid, overLimit)
    }

    @Synchronized
    fun setSourceEnabled(url: String, enabled: Boolean) {
        val canonical = storableUrl(url) ?: return
        saveSources(sources.value.map { if (it.url == canonical) it.copy(enabled = enabled) else it })
    }

    @Synchronized
    fun removeSource(url: String) {
        val canonical = storableUrl(url) ?: return
        saveSources(savedSources.value.filterNot { it.url == canonical })
    }

    private fun saveEntries(entries: List<LibraryEntry>) {
        val recent = entries.asSequence().filter { it.watched && !it.saved && !it.favorite }
            .take(MAX_ENTRIES).map(LibraryEntry::url).toSet()
        val updated = entries.filter { it.saved || it.favorite || it.url in recent }
        if (libraryEntries.value == updated) return
        write(ENTRIES_KEY, updated.joinToString("\n") { entry ->
            listOf(
                entry.url, marker(entry.favorite), marker(entry.saved), marker(entry.watched),
                entry.lastViewedAtMs.toString(), entry.durationMs.toString(),
                entry.resumeSource.orEmpty(), entry.positionMs.toString(), entry.title.orEmpty(),
            ).joinToString("\t")
        })
        libraryEntries.value = updated
    }

    private fun saveSources(
        updated: List<SavedSource>,
        members: Map<String, Set<String>> = listMembers,
        managed: Set<String> = managedSources,
    ) {
        if (savedSources.value == updated && listMembers == members && managedSources == managed) return
        val records = buildList {
            updated.forEach { add(if (it.enabled) it.url else "${it.url}\t0") }
            members.forEach { (list, urls) ->
                add("@list\t$list")
                urls.forEach { add("@member\t$list\t$it") }
            }
            managed.forEach { add("@managed\t$it") }
        }
        write(SOURCES_KEY, records.joinToString("\n"))
        listMembers = members
        managedSources = managed
        savedSources.value = updated
        savedSourceLists.value = members.keys.toList()
    }

    companion object {
        private const val ENTRIES_KEY = "entries_v3"
        private const val PREVIOUS_ENTRIES_KEY = "entries_v2"
        private const val LEGACY_ENTRIES_KEY = "entries_v1"
        private const val SOURCES_KEY = "sources_v2"
        private const val PREVIOUS_SOURCES_KEY = "sources_v1"
        private const val MAX_ENTRIES = 50
        private const val EPISODE_QUEUE_KEY = "episode_queue_v1"
        private const val MAX_STORED_EPISODES = 120

        internal fun storableUrl(input: String): String? =
            input.takeIf { it.length <= 2_048 }?.let(MediaUrlPolicy::parse)
                ?.takeIf { it.encodedQuery == null }?.toString()?.takeIf { it.length <= 2_048 }

        private fun marker(value: Boolean): String = if (value) "1" else "0"

        private fun parseEpisodeQueue(raw: String): StoredEpisodeQueue? {
            val resumeFrom = storableUrl(raw.substringBefore('\n')) ?: return null
            val episodes = mutableListOf<CatalogEpisode>()
            for (line in raw.lineSequence().drop(1).take(MAX_STORED_EPISODES + 1)) {
                val parts = line.split('\t', limit = 4)
                if (parts.size != 4) return null
                val season = parts[0].toIntOrNull()?.takeIf { it > 0 } ?: return null
                val number = parts[1].toIntOrNull()?.takeIf { it > 0 } ?: return null
                val url = storableUrl(parts[2]) ?: return null
                val title = sanitizeWebPageTitle(parts[3]) ?: return null
                episodes.add(CatalogEpisode(season, number, title, url.toHttpUrl()))
            }
            if (episodes.isEmpty() || episodes.size > MAX_STORED_EPISODES) return null
            return StoredEpisodeQueue(resumeFrom, episodes)
        }

        private fun parseEntry(line: String): LibraryEntry? {
            val parts = line.split('\t', limit = 7)
            if (parts.size != 7) return null
            val url = storableUrl(parts[0]) ?: return null
            val source = parts[4].takeIf(String::isNotEmpty)
            val watched = parts[3] == "1"
            val position = parts[5].toLongOrNull()?.takeIf { it > 0 && watched && source != null } ?: 0
            return LibraryEntry(
                url, sanitizeWebPageTitle(parts[6]), parts[1] == "1", parts[2] == "1", watched,
                source.takeIf { position > 0 }, position,
            )
        }

        private fun parseCurrentEntry(line: String): LibraryEntry? {
            val parts = line.split('\t', limit = 9)
            if (parts.size != 9) return null
            val entry = parseEntry((parts.take(4) + parts.drop(6)).joinToString("\t")) ?: return null
            return entry.copy(
                lastViewedAtMs = parts[4].toLongOrNull()?.takeIf { it > 0 && entry.watched } ?: 0,
                durationMs = parts[5].toLongOrNull()?.takeIf { it > entry.positionMs && entry.positionMs > 0 } ?: 0,
            )
        }

        private fun parseLegacyEntry(line: String): LibraryEntry? {
            val parts = line.split('\t', limit = 3)
            if (parts.size != 3 || parts[1] !in setOf("0", "1")) return null
            return LibraryEntry(storableUrl(parts[0]) ?: return null, sanitizeWebPageTitle(parts[2]), parts[1] == "1", saved = true, watched = true)
        }
    }
}
