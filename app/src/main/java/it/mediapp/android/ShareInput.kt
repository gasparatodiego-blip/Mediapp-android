package it.mediapp.android

import android.content.Intent
import okhttp3.HttpUrl

private const val MAX_SHARED_URL_LENGTH = 8_192

internal fun parseSharedUrl(text: CharSequence?): HttpUrl? {
    if (text == null || text.length > MAX_SHARED_URL_LENGTH) return null
    return MediaUrlPolicy.parse(text.toString())
}

internal fun sharedUrlFromIntent(intent: Intent): HttpUrl? {
    if (intent.action != Intent.ACTION_SEND || intent.type != "text/plain") return null
    val text = try {
        intent.getCharSequenceExtra(Intent.EXTRA_TEXT)
    } catch (_: RuntimeException) {
        return null
    }
    return parseSharedUrl(text)
}
