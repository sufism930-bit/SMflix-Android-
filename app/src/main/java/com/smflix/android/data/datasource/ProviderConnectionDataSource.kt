package com.smflix.android.data.datasource

import com.smflix.android.core.network.HttpJsonClient
import com.smflix.android.core.network.KitsuApiClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.URLEncoder

/**
 * Owns connectivity checks for metadata providers.
 *
 * Kept separate from Compose so presentation code only coordinates user input
 * and displays the returned status. Existing endpoints and response messages
 * are intentionally preserved during the architecture migration.
 */
object ProviderConnectionDataSource {
    suspend fun verifyProvider(providerId: String, credential: String): String =
        withContext(Dispatchers.IO) {
            try {
                when (providerId) {
                    "tvmaze" -> {
                        HttpJsonClient.publicGet("https://api.tvmaze.com/search/shows?q=office")
                        "Connected • TVmaze public API available"
                    }
                    "mdblist" -> {
                        val q = URLEncoder.encode("Batman", "UTF-8")
                        val json = JSONObject(HttpJsonClient.publicGet("https://api.mdblist.com/search/any?apikey=${URLEncoder.encode(credential, "UTF-8")}&query=$q&limit=1"))
                        if (json.has("search")) "Connected • MDBList API key verified"
                        else "MDBList responded, but search format was unexpected"
                    }
                    "omdb" -> {
                        val q = URLEncoder.encode("Batman", "UTF-8")
                        val json = JSONObject(HttpJsonClient.publicGet("https://www.omdbapi.com/?apikey=${URLEncoder.encode(credential, "UTF-8")}&s=$q"))
                        if (json.optString("Response") == "True") "Connected • OMDb key verified"
                        else "OMDb replied: ${json.optString("Error", "check API key")}"
                    }
                    "anilist" -> {
                        val payload = """{"query":"query { Media(id:1, type:ANIME) { id title { romaji } } }"}"""
                        HttpJsonClient.request("https://graphql.anilist.co", "POST", body = payload)
                        "Connected • AniList GraphQL available"
                    }
                    "kitsu" -> {
                        val document = JSONObject(KitsuApiClient.request("anime?page%5Blimit%5D=1"))
                        if (document.optJSONArray("data") != null) "Connected • Kitsu public API available"
                        else "Kitsu replied, but its JSON:API response was unexpected"
                    }
                    else -> "Unknown provider"
                }
            } catch (e: Exception) {
                when {
                    e.message?.contains("HTTP 401") == true || e.message?.contains("HTTP 403") == true -> "Authentication failed • check the key"
                    e.message?.contains("HTTP 429") == true -> "Rate limit reached • try again later"
                    providerId == "kitsu" -> "Kitsu connection failed • ${e.message ?: "check network or API availability"}"
                    else -> "Connection failed • check internet or provider status"
                }
            }
        }

    suspend fun verifyTmdbCredential(credential: String): String = withContext(Dispatchers.IO) {
        val encoded = URLEncoder.encode(credential, "UTF-8")
        try {
            HttpJsonClient.publicGet("https://api.themoviedb.org/3/configuration", headers = mapOf("Authorization" to "Bearer $credential"))
            "Connected • TMDB credential verified (v4)"
        } catch (_: Exception) {
            try {
                HttpJsonClient.publicGet("https://api.themoviedb.org/3/configuration?api_key=$encoded")
                "Connected • TMDB credential verified (v3)"
            } catch (e: Exception) {
                when {
                    e.message?.contains("HTTP 401") == true || e.message?.contains("HTTP 403") == true -> "Invalid credential • check your TMDB key"
                    e.message?.contains("HTTP 429") == true -> "TMDB rate limit reached • try again later"
                    else -> "Connection failed • check internet or TMDB status"
                }
            }
        }
    }
}
