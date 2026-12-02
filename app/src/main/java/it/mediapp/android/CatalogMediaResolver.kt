package it.mediapp.android

import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl

internal interface CatalogPlaybackProvider : SearchProvider {
    fun supportsItem(page: HttpUrl): Boolean
    fun canReopenItem(page: HttpUrl): Boolean = false
    suspend fun mediaForItem(page: HttpUrl): MediaResolution
}

internal class CatalogMediaResolver(providers: List<SearchProvider>) : MediaResolver {
    private val catalogProviders = providers.filterIsInstance<CatalogPlaybackProvider>()

    fun canReopenItem(page: HttpUrl): Boolean = catalogProviders.any { it.canReopenItem(page) }

    override suspend fun resolve(url: HttpUrl): MediaResolution {
        if (!MediaUrlPolicy.allows(url)) return MediaResolution.Blocked
        val provider = catalogProviders.firstOrNull { it.supportsItem(url) } ?: return MediaResolution.Unsupported
        return withTimeoutOrNull(12_000) { provider.mediaForItem(url) } ?: MediaResolution.NetworkError
    }
}
