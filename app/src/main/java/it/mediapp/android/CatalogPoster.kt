package it.mediapp.android

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.testTag
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

private const val MAX_POSTER_BYTES = 1_048_576L

@Composable
internal fun CatalogPoster(
    client: OkHttpClient,
    url: HttpUrl,
    modifier: Modifier = Modifier.fillMaxWidth().height(154.dp),
    contentScale: ContentScale = ContentScale.Fit,
) {
    val poster by produceState<ImageBitmap?>(null, client, url) {
        value = withContext(Dispatchers.IO) { readPoster(client, url) }
    }
    poster?.let {
        Image(
            bitmap = it,
            contentDescription = null,
            modifier = modifier.testTag("catalog_poster_image"),
            contentScale = contentScale,
        )
    }
}

private fun readPoster(client: OkHttpClient, url: HttpUrl): ImageBitmap? {
    if (!MediaUrlPolicy.allows(url)) return null
    val request = Request.Builder().url(url).header("Accept", "image/jpeg, image/png, image/webp").build()
    return try {
        client.newCall(request).execute().use { response ->
            val body = response.body ?: return null
            if (!response.isSuccessful || body.contentType()?.type != "image") return null
            val source = body.source()
            if (source.request(MAX_POSTER_BYTES + 1)) return null
            val data = source.readByteArray()
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
            if (bounds.outWidth !in 1..4096 || bounds.outHeight !in 1..4096) return null
            val scale = maxOf(1, maxOf(bounds.outWidth, bounds.outHeight) / 512)
            val options = BitmapFactory.Options().apply { inSampleSize = Integer.highestOneBit(scale) }
            BitmapFactory.decodeByteArray(data, 0, data.size, options)?.asImageBitmap()
        }
    } catch (_: IOException) {
        null
    }
}
