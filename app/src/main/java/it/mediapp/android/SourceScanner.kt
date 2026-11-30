package it.mediapp.android

import java.io.IOException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

internal data class SourceScanResult(val source: SavedSource, val resolution: MediaResolution)

internal class SourceScanner(private val resolver: MediaResolver) {
    private val permits = Semaphore(3)

    suspend fun scan(sources: List<SavedSource>): List<SourceScanResult> = coroutineScope {
        sources.take(MAX_SAVED_SOURCES).map { source ->
            async {
                val url = MediappLibrary.storableUrl(source.url)?.let(MediaUrlPolicy::parse)
                val resolution = if (url == null) {
                    MediaResolution.Blocked
                } else {
                    permits.withPermit {
                        try {
                            resolver.resolve(url)
                        } catch (_: BlockedMediaRequest) {
                            MediaResolution.Blocked
                        } catch (_: IOException) {
                            MediaResolution.NetworkError
                        }
                    }
                }
                SourceScanResult(source, resolution)
            }
        }.awaitAll()
    }
}
