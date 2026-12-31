package com.smflix.android.core.storage

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Device-local encrypted API credential storage.
 *
 * Compatibility is intentional: preference file, keys, Android Keystore alias,
 * AES/GCM payload format, and legacy TMDB fallback keys are preserved so
 * existing installations keep reading credentials without a data migration.
 */
object ApiCredentialVault {
    private const val PREFS = "smflix_api_secure"
    private const val ALIAS = "smflix_tmdb_token_key"

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true).build())
        return generator.generateKey()
    }

    fun save(context: Context, provider: String, value: String) {
        val previous = read(context, provider)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val blob = cipher.iv + cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        val editor = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("provider_${provider}", Base64.encodeToString(blob, Base64.NO_WRAP))
        if (previous != value) editor.remove("verified_${provider}")
        editor.apply()
    }

    fun isVerified(context: Context, provider: String): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("verified_${provider}", false)

    fun setVerified(context: Context, provider: String, verified: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean("verified_${provider}", verified).apply()
    }

    fun read(context: Context, provider: String): String? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        var encoded = prefs.getString("provider_" + provider, null)
        // Preserve credentials saved by earlier SMflix builds as the v4 Read Access Token.
        if (provider == "tmdb_v4" && encoded.isNullOrBlank()) {
            encoded = prefs.getString("provider_tmdb", null)
            if (encoded.isNullOrBlank()) encoded = prefs.getString("tmdb_token_encrypted", null)
        }
        if (encoded.isNullOrBlank()) return null
        return try {
            val bytes = Base64.decode(encoded, Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
            String(cipher.doFinal(bytes.copyOfRange(12, bytes.size)), Charsets.UTF_8)
        } catch (_: Exception) { null }
    }

    fun clear(context: Context, provider: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove("provider_${provider}")
            .remove("verified_${provider}")
            .apply()
        if (provider == "tmdb") context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove("provider_tmdb_v3").remove("provider_tmdb_v4").remove("tmdb_token_encrypted").apply()
        if (provider == "tmdb") context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove("provider_tmdb").apply()
    }

    fun enabled(context: Context, provider: String): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("enabled_${provider}", true)

    fun setEnabled(context: Context, provider: String, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean("enabled_${provider}", enabled).apply()
    }
}
