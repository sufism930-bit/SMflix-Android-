package com.smflix.android.data.datasource

import android.content.Context
import androidx.compose.ui.graphics.Color
import com.smflix.android.ExtensionRestRuntime
import com.smflix.android.Film
import com.smflix.android.core.network.HttpJsonClient
import com.smflix.android.core.storage.ApiCredentialVault
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.URLEncoder

/**
 * Loads home catalogue entries from the existing TMDB, AniList and REST providers.
 *
 * Provider endpoints, limits, fallback authentication, mapping and profile-specific
 * REST configuration are kept unchanged while this work moves networking out of
 * the Compose-oriented API source file.
 */
object HomeCatalogueDataSource {
    suspend fun load(context: Context, category: String): List<Film> = withContext(Dispatchers.IO) {
        val results = if (category == "Anime") {
            try {
                val payload = JSONObject().put("query",
                    "query { Page(page:1, perPage:24) { media(type:ANIME, sort:TRENDING_DESC, isAdult:false) { id title { english romaji } seasonYear startDate { year } description coverImage { extraLarge large } genres averageScore } } }").toString()
                val root = JSONObject(HttpJsonClient.request("https://graphql.anilist.co", "POST", body = payload))
                val media = root.optJSONObject("data")?.optJSONObject("Page")?.optJSONArray("media") ?: org.json.JSONArray()
                buildList {
                    for (i in 0 until media.length()) {
                        val item = media.optJSONObject(i) ?: continue
                        val titles = item.optJSONObject("title")
                        val title = titles?.optString("english").orEmpty().ifBlank { titles?.optString("romaji").orEmpty() }
                        val cover = item.optJSONObject("coverImage")?.optString("extraLarge").orEmpty()
                            .ifBlank { item.optJSONObject("coverImage")?.optString("large").orEmpty() }
                        if (title.isBlank() || !cover.startsWith("http")) continue
                        val year = item.optInt("seasonYear", item.optJSONObject("startDate")?.optInt("year") ?: 0)
                            .takeIf { it > 0 }?.toString() ?: "—"
                        val description = item.optString("description").replace(Regex("<[^>]*>"), " ")
                            .replace(Regex("\\s+"), " ").trim()
                        add(Film(title, "ANIME • ANILIST", year, Color(0xFF354A5C),
                            description.ifBlank { "Anime catalogue information from AniList." }.take(420),
                            language = "", source = "AniList", externalId = item.optString("id"), posterUrl = cover))
                    }
                }
            } catch (_: Exception) { emptyList() }
        } else {
            val token = ApiCredentialVault.read(context, "tmdb").orEmpty()
                .ifBlank { ApiCredentialVault.read(context, "tmdb_v4").orEmpty() }
                .ifBlank { ApiCredentialVault.read(context, "tmdb_v3").orEmpty() }
            if (token.isBlank() || !ApiCredentialVault.enabled(context, "tmdb")) emptyList()
            else coroutineScope {
                val auth = mapOf("Authorization" to "Bearer $token")
                val endpoints = listOf("movie" to "https://api.themoviedb.org/3/trending/movie/week",
                    "tv" to "https://api.themoviedb.org/3/trending/tv/week")
                val jobs = endpoints.map { (kind, endpoint) ->
                    async(Dispatchers.IO) {
                        try {
                            val raw = try { HttpJsonClient.publicGet(endpoint, headers = auth) }
                                catch (_: Exception) { HttpJsonClient.publicGet("$endpoint?api_key=" + URLEncoder.encode(token, "UTF-8")) }
                            val items = JSONObject(raw).optJSONArray("results") ?: org.json.JSONArray()
                            buildList {
                                for (i in 0 until minOf(items.length(), 24)) {
                                    val item = items.optJSONObject(i) ?: continue
                                    val poster = item.optString("poster_path")
                                    if (poster.isBlank() || poster == "null") continue
                                    val title = item.optString("title").ifBlank { item.optString("name") }
                                    if (title.isBlank()) continue
                                    val date = item.optString("release_date").ifBlank { item.optString("first_air_date") }
                                    add(Film(title, if (kind == "movie") "MOVIE • TMDB" else "SERIES • TMDB",
                                        date.take(4).ifBlank { "—" }, if (kind == "movie") Color(0xFF4B365F) else Color(0xFF702D42),
                                        item.optString("overview").ifBlank { "Catalogue information from TMDB." }.take(420),
                                        language = item.optString("original_language"), source = "TMDB", externalId = item.optString("id"),
                                        posterUrl = "https://image.tmdb.org/t/p/w500$poster"))
                                }
                            }
                        } catch (_: Exception) { emptyList() }
                    }
                }
                jobs.flatMap { it.await() }
            }
        }
        val profile = context.getSharedPreferences("smflix_settings", Context.MODE_PRIVATE)
            .getString("active_profile", "Main Profile") ?: "Main Profile"
        val restFilms = ExtensionRestRuntime.configs(context, profile).filter { it.enabled }.flatMap { cfg ->
            runCatching {
                ExtensionRestRuntime.getCatalog(context, cfg, profile = profile).map { item ->
                    Film(item.title, item.type?.uppercase()?.let {
                        if (it.contains("MOVIE")) "MOVIE • REST" else if (it.contains("ANIME")) "ANIME • REST" else "SERIES • REST"
                    } ?: "MOVIE • REST",
                        item.year?.toString() ?: "—", Color(0xFF354A5C), "",
                        item.rating?.toString() ?: "NR", source = cfg.name,
                        externalId = item.id, posterUrl = item.poster.orEmpty())
                }
            }.getOrDefault(emptyList())
        }
        (results + restFilms)
            .distinctBy { it.title.lowercase().replace(Regex("[^a-z0-9]"), "") }
            .take(60)
    }
}
