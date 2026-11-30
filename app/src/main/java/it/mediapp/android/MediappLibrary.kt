package it.mediapp.android

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class LibraryEntry(val url: String, val title: String?, val favorite: Boolean)

internal data class SavedSource(val url: String)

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
        read(ENTRIES_KEY).orEmpty().lineSequence().mapNotNull(::parseEntry)
            .distinctBy(LibraryEntry::url).take(MAX_ENTRIES).toList(),
    )
    val entries = libraryEntries.asStateFlow()

    private val savedSources = MutableStateFlow(
        read(SOURCES_KEY).orEmpty().lineSequence().mapNotNull(::storableUrl)
            .distinct().take(MAX_SOURCES).map(::SavedSource).toList(),
    )
    val sources = savedSources.asStateFlow()

    @Synchronized
    fun record(url: String, title: String?) {
        val canonical = storableUrl(url) ?: return
        val current = libraryEntries.value
        val previous = current.firstOrNull { it.url == canonical }
        val entry = LibraryEntry(canonical, cleanTitle(title) ?: previous?.title, previous?.favorite == true)
        saveEntries(listOf(entry) + current.filterNot { it.url == canonical })
    }

    @Synchronized
    fun toggleFavorite(url: String) {
        val canonical = storableUrl(url) ?: return
        val current = libraryEntries.value
        val previous = current.firstOrNull { it.url == canonical }
        if (previous != null) {
            saveEntries(current.map { entry ->
                if (entry.url == canonical) entry.copy(favorite = !entry.favorite) else entry
            })
        } else if (current.count(LibraryEntry::favorite) < MAX_ENTRIES) {
            saveEntries(listOf(LibraryEntry(canonical, null, true)) + current)
        }
    }

    @Synchronized
    fun addSource(url: String): Boolean {
        val canonical = storableUrl(url) ?: return false
        val current = savedSources.value
        if (current.size >= MAX_SOURCES || current.any { it.url == canonical }) return false
        saveSources(current + SavedSource(canonical))
        return true
    }

    @Synchronized
    fun removeSource(url: String) {
        val canonical = storableUrl(url) ?: return
        saveSources(savedSources.value.filterNot { it.url == canonical })
    }

    private fun saveEntries(entries: List<LibraryEntry>) {
        val updated = if (entries.size > MAX_ENTRIES) {
            entries.toMutableList().apply { removeAt(indexOfLast { !it.favorite }) }
        } else {
            entries
        }
        if (libraryEntries.value == updated) return
        write(ENTRIES_KEY, updated.joinToString("\n") { entry ->
            "${entry.url}\t${if (entry.favorite) "1" else "0"}\t${entry.title.orEmpty()}"
        })
        libraryEntries.value = updated
    }

    private fun saveSources(updated: List<SavedSource>) {
        if (savedSources.value == updated) return
        write(SOURCES_KEY, updated.joinToString("\n", transform = SavedSource::url))
        savedSources.value = updated
    }

    companion object {
        private const val ENTRIES_KEY = "entries_v1"
        private const val SOURCES_KEY = "sources_v1"
        private const val MAX_ENTRIES = 50
        private const val MAX_SOURCES = 25

        internal fun storableUrl(input: String): String? =
            input.takeIf { it.length <= 2_048 }?.let(MediaUrlPolicy::parse)
                ?.takeIf { it.encodedQuery == null }?.toString()?.takeIf { it.length <= 2_048 }

        private fun cleanTitle(title: String?): String? = title
            ?.filterNot { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }
            ?.trim()?.take(140)?.takeIf(String::isNotBlank)

        private fun parseEntry(line: String): LibraryEntry? {
            val parts = line.split('\t', limit = 3)
            if (parts.size != 3 || parts[1] !in setOf("0", "1")) return null
            return LibraryEntry(storableUrl(parts[0]) ?: return null, cleanTitle(parts[2]), parts[1] == "1")
        }
    }
}
