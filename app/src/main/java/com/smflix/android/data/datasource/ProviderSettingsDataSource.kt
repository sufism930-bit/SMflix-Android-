package com.smflix.android.data.datasource

import android.content.Context
import com.smflix.android.core.storage.ApiCredentialVault

/**
 * Coordinates provider credential/settings operations independently of Compose.
 *
 * Existing encrypted preference keys, verification messages, provider IDs and
 * public-provider behavior are intentionally retained for compatibility.
 */
data class ApiProviderConfig(
    val id: String,
    val name: String,
    val purpose: String,
    val needsKey: Boolean,
    val hint: String,
)

object ProviderSettingsDataSource {
    val providers = listOf(
        ApiProviderConfig("tvmaze", "TVmaze", "TV shows, episodes and schedules", false, "No key required"),
        ApiProviderConfig("mdblist", "MDBList", "Movie and show search and catalogue metadata", true, "MDBList API Key"),
        ApiProviderConfig("omdb", "OMDb", "Movie and series details, IMDb IDs and ratings", true, "OMDb API Key"),
        ApiProviderConfig("anilist", "AniList", "Anime search, seasons, genres and scores", false, "Public GraphQL API"),
        ApiProviderConfig("kitsu", "Kitsu", "Anime catalogue and discovery", false, "Public API"),
    )

    fun readCredential(context: Context, providerId: String): String =
        ApiCredentialVault.read(context, providerId).orEmpty()

    fun isVerified(context: Context, providerId: String): Boolean =
        ApiCredentialVault.isVerified(context, providerId)

    fun isEnabled(context: Context, providerId: String): Boolean =
        ApiCredentialVault.enabled(context, providerId)

    fun setEnabled(context: Context, providerId: String, enabled: Boolean) {
        ApiCredentialVault.setEnabled(context, providerId, enabled)
    }

    fun saveProvider(
        context: Context,
        providerId: String,
        needsKey: Boolean,
        credential: String,
    ): String {
        if (needsKey && credential.isBlank()) return "Enter the API key first"
        return try {
            if (needsKey) ApiCredentialVault.save(context, providerId, credential.trim())
            if (needsKey) "Saved securely on this device" else "Public source enabled"
        } catch (_: Exception) {
            "Secure save failed"
        }
    }

    suspend fun verifyProvider(
        context: Context,
        providerId: String,
        credential: String,
        needsKey: Boolean,
    ): String {
        if (needsKey && credential.isBlank()) return "Enter the API key first"
        val result = ProviderConnectionDataSource.verifyProvider(providerId, credential.trim())
        if (needsKey && result.startsWith("Connected")) {
            return try {
                ApiCredentialVault.save(context, providerId, credential.trim())
                ApiCredentialVault.setVerified(context, providerId, true)
                "Verified • saved on this device"
            } catch (_: Exception) {
                "Verified, but secure save failed"
            }
        }
        return result
    }

    fun removeProvider(context: Context, providerId: String) {
        ApiCredentialVault.clear(context, providerId)
    }

    fun readTmdbCredential(context: Context): String =
        ApiCredentialVault.read(context, "tmdb").orEmpty()
            .ifBlank { ApiCredentialVault.read(context, "tmdb_v4").orEmpty() }
            .ifBlank { ApiCredentialVault.read(context, "tmdb_v3").orEmpty() }

    fun saveTmdbCredential(context: Context, credential: String): String {
        if (credential.isBlank()) return "Enter your TMDB credential first"
        return try {
            ApiCredentialVault.save(context, "tmdb", credential.trim())
            "Saved securely on this device"
        } catch (_: Exception) {
            "Secure save failed"
        }
    }

    suspend fun verifyTmdbCredential(context: Context, credential: String): String {
        if (credential.isBlank()) return "Enter your TMDB credential first"
        val result = ProviderConnectionDataSource.verifyTmdbCredential(credential.trim())
        if (result.startsWith("Connected")) {
            return try {
                ApiCredentialVault.save(context, "tmdb", credential.trim())
                ApiCredentialVault.setVerified(context, "tmdb", true)
                "Verified • saved on this device"
            } catch (_: Exception) {
                "Verified, but secure save failed"
            }
        }
        return result
    }

    fun removeTmdbCredential(context: Context) {
        ApiCredentialVault.clear(context, "tmdb")
        ApiCredentialVault.clear(context, "tmdb_v3")
        ApiCredentialVault.clear(context, "tmdb_v4")
    }
}
