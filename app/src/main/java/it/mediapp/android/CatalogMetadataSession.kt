package it.mediapp.android

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import okhttp3.OkHttpClient

internal data class PersonalTitleReview(val rating: Int = 0, val text: String = "")

internal class CatalogMetadataSession(context: Context, val artworkClient: OkHttpClient) {
    private val settings = context.applicationContext.getSharedPreferences("catalog_metadata", Context.MODE_PRIVATE)
    val tmdb = TmdbCatalog(artworkClient)
    var token by mutableStateOf(readToken())
        private set
    var matchRevision by mutableStateOf(0)
        private set
    var platformRevision by mutableStateOf(0)
        private set

    fun saveToken(value: String): Boolean {
        val input = value.trim()
        if (!input.matches(Regex("[A-Za-z0-9._-]{20,3000}"))) return false
        val encrypted = tokenStorage { cipher ->
            cipher.init(Cipher.ENCRYPT_MODE, tokenKey(create = true))
            Base64.encodeToString(cipher.iv + cipher.doFinal(input.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
        } ?: return false
        settings.edit().putString(TOKEN_KEY, encrypted).apply()
        token = input
        return true
    }

    fun clearToken() {
        settings.edit().remove(TOKEN_KEY).apply()
        token = null
    }

    fun matchFor(result: SearchResult): TmdbIdentity? {
        val saved = settings.getString("match:${result.pageUrl}", null) ?: return null
        val kind = TmdbKind.entries.firstOrNull { it.path == saved.substringBefore(':') } ?: return null
        return saved.substringAfter(':').toIntOrNull()?.takeIf { it > 0 }?.let { TmdbIdentity(kind, it) }
    }

    fun saveMatch(result: SearchResult, identity: TmdbIdentity) {
        settings.edit().putString("match:${result.pageUrl}", "${identity.kind.path}:${identity.id}").apply()
        matchRevision += 1
    }

    fun pinnedPlatforms(result: SearchResult): Set<StreamingPlatform> {
        val pinned = settings.getStringSet(platformKey(result), null).orEmpty()
        return StreamingPlatform.entries.filterTo(mutableSetOf()) { it.name in pinned }
    }

    fun togglePinnedPlatform(result: SearchResult, platform: StreamingPlatform) {
        val pinned = pinnedPlatforms(result)
        val updated = if (platform in pinned) pinned - platform else pinned + platform
        settings.edit().putStringSet(platformKey(result), updated.mapTo(mutableSetOf()) { it.name }).apply()
        platformRevision += 1
    }

    private fun platformKey(result: SearchResult): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(result.pageUrl.toString().toByteArray(Charsets.UTF_8))
        return "platforms:${Base64.encodeToString(digest, Base64.NO_WRAP)}"
    }

    fun reviewFor(result: SearchResult): PersonalTitleReview {
        val saved = settings.getString("review:${result.pageUrl}", null) ?: return PersonalTitleReview()
        return PersonalTitleReview(saved.substringBefore('\n').toIntOrNull()?.coerceIn(0, 5) ?: 0,
            saved.substringAfter('\n', "").take(500))
    }

    fun saveReview(result: SearchResult, review: PersonalTitleReview) {
        settings.edit().putString("review:${result.pageUrl}", "${review.rating}\n${review.text.trim().take(500)}").apply()
    }

    private fun readToken(): String? {
        val saved = settings.getString(TOKEN_KEY, null) ?: return null
        return tokenStorage { cipher ->
            val bytes = Base64.decode(saved, Base64.NO_WRAP)
            if (bytes.size <= IV_BYTES) return@tokenStorage null
            cipher.init(Cipher.DECRYPT_MODE, tokenKey(create = false), GCMParameterSpec(128, bytes.copyOf(IV_BYTES)))
            cipher.doFinal(bytes.copyOfRange(IV_BYTES, bytes.size)).toString(Charsets.UTF_8)
        }
    }

    private fun tokenKey(create: Boolean): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(TOKEN_ALIAS, null) as? SecretKey)?.let { return it }
        if (!create) throw GeneralSecurityException("Missing key")
        val key = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        key.init(KeyGenParameterSpec.Builder(TOKEN_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        return key.generateKey()
    }

    private fun <T> tokenStorage(operation: (Cipher) -> T): T? = try {
        operation(Cipher.getInstance("AES/GCM/NoPadding"))
    } catch (_: GeneralSecurityException) {
        null
    } catch (_: IOException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    private companion object {
        const val TOKEN_ALIAS = "mediapp_tmdb_token"
        const val TOKEN_KEY = "tmdb_token_encrypted"
        const val IV_BYTES = 12
    }
}
