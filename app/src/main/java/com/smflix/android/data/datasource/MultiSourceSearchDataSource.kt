package com.smflix.android.data.datasource

import android.content.Context
import androidx.compose.ui.graphics.Color
import com.smflix.android.Film
import com.smflix.android.core.network.HttpJsonClient
import com.smflix.android.core.network.KitsuApiClient
import com.smflix.android.core.storage.ApiCredentialVault
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.URLEncoder

/**
 * Multi-provider catalogue search, isolated from Compose presentation.
 *
 * Provider order, credential checks, request limits, endpoint fallbacks,
 * result normalization and ranking preserve the legacy search behavior.
 */
object MultiSourceSearchDataSource {
    suspend fun search(context: Context, rawQuery: String): List<Film> = withContext(Dispatchers.IO) {
        val query = rawQuery.trim()
        if (query.isBlank()) return@withContext emptyList()
        val q = URLEncoder.encode(query, "UTF-8")
        val results = mutableListOf<Film>()
        fun add(title: String, type: String, year: String, description: String, language: String = "", source: String, externalId: String = "", posterUrl: String = "") {
            if (title.isBlank()) return
            results.add(Film(title.trim(), type, year.take(4).ifBlank { "—" }, Color(0xFF394052),
                description.replace(Regex("<[^>]*>"), " ").replace(Regex("\\s+"), " ").trim()
                    .ifBlank { "Catalogue information from connected provider." }.take(420),
                language = language, source = source, externalId = externalId, posterUrl = posterUrl))
        }
        val tmdbCredential = ApiCredentialVault.read(context, "tmdb").orEmpty()
            .ifBlank { ApiCredentialVault.read(context, "tmdb_v4").orEmpty() }
            .ifBlank { ApiCredentialVault.read(context, "tmdb_v3").orEmpty() }
        if (tmdbCredential.isNotBlank()) try {
            val url = "https://api.themoviedb.org/3/search/multi?query=$q&include_adult=false&page=1"
            val response = try { HttpJsonClient.publicGet(url, headers = mapOf("Authorization" to "Bearer $tmdbCredential")) }
                catch (_: Exception) { HttpJsonClient.publicGet(url + "&api_key=" + URLEncoder.encode(tmdbCredential, "UTF-8")) }
            val arr = JSONObject(response).optJSONArray("results") ?: org.json.JSONArray()
            for (i in 0 until minOf(arr.length(), 20)) {
                val item = arr.optJSONObject(i) ?: continue
                val kind = item.optString("media_type")
                if (kind != "movie" && kind != "tv") continue
                val date = item.optString(if (kind == "movie") "release_date" else "first_air_date")
                add(item.optString("title").ifBlank { item.optString("name") },
                    if (kind == "movie") "MOVIE • TMDB" else "SERIES • TMDB", date,
                    item.optString("overview"), item.optString("original_language"), "TMDB", item.optString("id"), posterUrl = item.optString("poster_path").takeIf { it.isNotBlank() }?.let { "https://image.tmdb.org/t/p/w780$it" }.orEmpty())
            }
        } catch (_: Exception) { }
        for (providerId in listOf("tvmaze", "mdblist", "omdb", "anilist", "kitsu").filter { ApiCredentialVault.enabled(context, it) }) {
            try {
                when (providerId) {
                    "tvmaze" -> {
                        val arr = org.json.JSONArray(HttpJsonClient.publicGet("https://api.tvmaze.com/search/shows?q=$q"))
                        for (i in 0 until minOf(arr.length(), 20)) {
                            val show = arr.optJSONObject(i)?.optJSONObject("show") ?: continue
                            add(show.optString("name"), "SERIES • TVMAZE", show.optString("premiered"),
                                show.optString("summary"), show.optString("language"), "TVmaze", show.optString("id"), posterUrl = show.optJSONObject("image")?.optString("original").orEmpty().ifBlank { show.optJSONObject("image")?.optString("medium").orEmpty() })
                        }
                    }
                    "mdblist" -> {
                        val key = ApiCredentialVault.read(context, "mdblist").orEmpty()
                        if (key.isNotBlank()) {
                            val root = JSONObject(HttpJsonClient.publicGet("https://api.mdblist.com/search/any?apikey=${URLEncoder.encode(key, "UTF-8")}&query=$q&limit=20"))
                            val arr = root.optJSONArray("search") ?: org.json.JSONArray()
                            for (i in 0 until minOf(arr.length(), 20)) {
                                val item = arr.optJSONObject(i) ?: continue
                                val kind = item.optString("type").lowercase()
                                val mediaType = if (kind in listOf("show", "series", "tv")) "SERIES • MDBLIST" else "MOVIE • MDBLIST"
                                add(item.optString("title"), mediaType, item.optString("year"), "MDBList catalogue metadata",
                                    source = "MDBList", externalId = item.optJSONObject("ids")?.optString("imdbid").orEmpty(), posterUrl = item.optString("poster").orEmpty())
                            }
                        }
                    }
                    "omdb" -> {
                        val key = ApiCredentialVault.read(context, "omdb").orEmpty()
                        if (key.isNotBlank()) {
                            val root = JSONObject(HttpJsonClient.publicGet("https://www.omdbapi.com/?apikey=${URLEncoder.encode(key, "UTF-8")}&s=$q"))
                            val arr = root.optJSONArray("Search") ?: org.json.JSONArray()
                            for (i in 0 until minOf(arr.length(), 10)) {
                                val item = arr.optJSONObject(i) ?: continue
                                val kind = item.optString("Type")
                                add(item.optString("Title"), if (kind == "series") "SERIES • OMDB" else "MOVIE • OMDB",
                                    item.optString("Year"), "IMDb catalogue result", source = "OMDb", externalId = item.optString("imdbID"), posterUrl = item.optString("Poster").takeIf { it.startsWith("http") }.orEmpty())
                            }
                        }
                    }
                    "anilist" -> {
                        val safeQuery = query.replace("\\", "\\\\").replace("\"", "\\\"")
                        val gql = "query { Page(page:1, perPage:20) { media(search:\"$safeQuery\", type:ANIME) { id countryOfOrigin title { romaji english } startDate { year } description(asHtml:false) genres coverImage { extraLarge large } } } }"
                        val payload = JSONObject().put("query", gql).toString()
                        val root = JSONObject(HttpJsonClient.request("https://graphql.anilist.co", "POST", body = payload))
                        val arr = root.optJSONObject("data")?.optJSONObject("Page")?.optJSONArray("media") ?: org.json.JSONArray()
                        for (i in 0 until arr.length()) {
                            val item = arr.optJSONObject(i) ?: continue
                            val title = item.optJSONObject("title")
                            val language = when (item.optString("countryOfOrigin")) { "JP" -> "ja"; "KR" -> "ko"; "CN" -> "zh"; else -> "" }
                            val genres = item.optJSONArray("genres")
                            val genreText = if (genres == null) "" else (0 until genres.length()).map { genres.optString(it) }.joinToString(" • ")
                            add(title?.optString("english").orEmpty().ifBlank { title?.optString("romaji").orEmpty() },
                                "ANIME • ANILIST", item.optJSONObject("startDate")?.optString("year").orEmpty(),
                                listOf(item.optString("description").take(320), genreText).filter { it.isNotBlank() }.joinToString(" • "),
                                language, "AniList", item.optString("id"), posterUrl = item.optJSONObject("coverImage")?.optString("extraLarge").orEmpty().ifBlank { item.optJSONObject("coverImage")?.optString("large").orEmpty() })
                        }
                    }
                    "kitsu" -> {
                        val root = JSONObject(KitsuApiClient.request("anime?filter%5Btext%5D=$q&page%5Blimit%5D=20"))
                        val arr = root.optJSONArray("data") ?: org.json.JSONArray()
                        for (i in 0 until arr.length()) {
                            val item = arr.optJSONObject(i) ?: continue
                            val attrs = item.optJSONObject("attributes") ?: continue
                            val titles = attrs.optJSONObject("titles")
                            add(attrs.optString("canonicalTitle").ifBlank { titles?.optString("en").orEmpty() },
                                "ANIME • KITSU", attrs.optString("startDate"), attrs.optString("synopsis").take(320),
                                attrs.optString("originalLanguage"), "Kitsu", item.optString("id"), posterUrl = attrs.optJSONObject("posterImage")?.optString("original").orEmpty().ifBlank { attrs.optJSONObject("posterImage")?.optString("large").orEmpty() })
                        }
                    }
                }
            } catch (_: Exception) { }
        }
        val normalizedQuery = query.lowercase().replace(Regex("[^a-z0-9]"), "")
        fun rank(film: Film): Int {
            val title = film.title.lowercase().replace(Regex("[^a-z0-9]"), "")
            val match = when { title == normalizedQuery -> 0; title.startsWith(normalizedQuery) -> 1; title.contains(normalizedQuery) -> 2; else -> 3 }
            val sourceRank = when (film.source) { "TMDB" -> 0; "AniList", "Kitsu" -> 1; else -> 2 }
            return match * 10 + sourceRank
        }
        val bestByTitle = linkedMapOf<String, Film>()
        results.forEach { film ->
            val key = film.title.lowercase().replace(Regex("[^a-z0-9]"), "")
            val old = bestByTitle[key]
            if (old == null || rank(film) < rank(old)) bestByTitle[key] = film
        }
        bestByTitle.values.sortedWith(compareBy<Film> { rank(it) }.thenByDescending { it.year.toIntOrNull() ?: 0 }.thenBy { it.title }).take(60)
    }
}
