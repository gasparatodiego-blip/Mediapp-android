package it.mediapp.android

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

internal data class SourceBatchResult(
    val added: Int = 0,
    val duplicate: Int = 0,
    val invalid: Int = 0,
    val overLimit: Int = 0,
)

internal sealed interface SourceAddResult {
    data class Saved(val counts: SourceBatchResult, val isList: Boolean) : SourceAddResult
    data object InvalidUrl : SourceAddResult
    data object InvalidList : SourceAddResult
    data object ListUnavailable : SourceAddResult
}

internal class SourceListImporter(client: OkHttpClient) {
    private val listClient = client.newBuilder().callTimeout(15, TimeUnit.SECONDS).build()
    private val updates = Mutex()

    suspend fun addFromUrl(input: String, library: MediappLibrary): SourceAddResult = updates.withLock {
        val url = MediaUrlPolicy.parse(input) ?: return SourceAddResult.InvalidUrl
        val pastebinList = url.host == "pastebin.com" &&
            url.pathSegments.size == 2 && url.pathSegments.first() == "raw"
        val listUrl = MediappLibrary.storableUrl(input)
        val tracked = listUrl in library.sourceLists.value
        return importUrl(url, listUrl, pastebinList || tracked, library)
    }

    suspend fun refreshLists(library: MediappLibrary): Int = updates.withLock {
        library.sourceLists.value.count { list ->
            val url = requireNotNull(MediaUrlPolicy.parse(list))
            importUrl(url, list, true, library) !is SourceAddResult.Saved
        }
    }

    private suspend fun importUrl(url: HttpUrl, listUrl: String?, listRequired: Boolean, library: MediappLibrary): SourceAddResult {
        val downloaded = downloadText(url, if (listRequired) 15 else 6)
        if (listRequired && downloaded == null) return SourceAddResult.ListUnavailable

        val text = downloaded.orEmpty().removePrefix("\uFEFF").trimStart()
        if (!text.startsWith("#EXTM3U", ignoreCase = true)) {
            val lines = text.lineSequence().map(String::trim)
                .filter { it.isNotEmpty() && !it.startsWith('#') }.toList()
            val valid = lines.count { MediappLibrary.storableUrl(it) != null }
            if (valid > 0 && (listRequired || valid >= lines.size - valid)) {
                return SourceAddResult.Saved(
                    if (listUrl == null) library.addSources(lines) else library.applySourceList(listUrl, lines),
                    isList = true,
                )
            }
        }
        if (listRequired) return SourceAddResult.InvalidList

        val single = listUrl ?: return SourceAddResult.InvalidUrl
        return SourceAddResult.Saved(library.addSources(listOf(single)), isList = false)
    }

    private suspend fun downloadText(url: HttpUrl, timeoutSeconds: Long): String? {
        val request = Request.Builder().url(url)
            .header("Accept", "text/plain")
            .tag(FixedRedirectOrigin::class.java, FixedRedirectOrigin(url))
            .build()
        return try {
            withContext(Dispatchers.IO) {
                val call = listClient.newCall(request)
                call.timeout().timeout(timeoutSeconds, TimeUnit.SECONDS)
                call.execute().use { response ->
                    if (!response.isSuccessful || !MediaUrlPolicy.sameOrigin(url, response.request.url)) {
                        return@withContext null
                    }
                    val body = response.body ?: return@withContext ""
                    if (body.contentType()?.let { it.type == "text" && it.subtype == "plain" } != true) {
                        return@withContext ""
                    }
                    val source = body.source()
                    if (source.request(MAX_SOURCE_LIST_BYTES + 1)) "" else source.readUtf8()
                }
            }
        } catch (_: IOException) {
            null
        }
    }

    private companion object {
        const val MAX_SOURCE_LIST_BYTES = 64L * 1024
    }
}
