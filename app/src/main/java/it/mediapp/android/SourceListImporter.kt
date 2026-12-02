package it.mediapp.android

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

internal data class SourceBatchResult(
    val added: Int = 0,
    val duplicate: Int = 0,
    val invalid: Int = 0,
    val overLimit: Int = 0,
)

internal sealed interface SourceImportResult {
    data class Imported(val result: SourceBatchResult) : SourceImportResult
    data object InvalidUrl : SourceImportResult
    data object InvalidList : SourceImportResult
    data object Unavailable : SourceImportResult
}

internal class SourceListImporter(client: OkHttpClient) {
    private val listClient = client.newBuilder().callTimeout(15, TimeUnit.SECONDS).build()

    suspend fun importList(input: String, library: MediappLibrary): SourceImportResult {
        val url = MediaUrlPolicy.parse(input) ?: return SourceImportResult.InvalidUrl
        val request = Request.Builder().url(url)
            .header("Accept", "text/plain")
            .tag(FixedRedirectOrigin::class.java, FixedRedirectOrigin(url))
            .build()
        val downloaded = try {
            withContext(Dispatchers.IO) {
                listClient.newCall(request).execute().use { response ->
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
            return SourceImportResult.Unavailable
        } ?: return SourceImportResult.Unavailable

        val lines = downloaded.removePrefix("\uFEFF").lineSequence().map(String::trim)
            .filter { it.isNotEmpty() && !it.startsWith('#') }.toList()
        return if (lines.isEmpty()) SourceImportResult.InvalidList
        else SourceImportResult.Imported(library.addSources(lines))
    }

    private companion object {
        const val MAX_SOURCE_LIST_BYTES = 64L * 1024
    }
}
