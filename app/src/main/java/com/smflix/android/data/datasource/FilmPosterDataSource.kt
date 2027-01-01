package com.smflix.android.data.datasource

import android.content.Context
import com.smflix.android.Film
import com.smflix.android.core.network.HttpJsonClient
import com.smflix.android.core.storage.ApiCredentialVault
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

/**
 * Resolves missing catalogue artwork through the configured metadata providers.
 * Keeps the existing in-memory TTL cache and coalesces concurrent lookups by title.
 */
object FilmPosterDataSource {
    private data class PosterCacheEntry(val value: String?, val savedAt: Long)

    private object PosterCache {
        private val values = ConcurrentHashMap<String, PosterCacheEntry>()
        private val inFlight = ConcurrentHashMap<String, CompletableDeferred<String?>>()

        fun getFresh(key: String): Pair<Boolean, String?> {
            val entry = values[key] ?: return false to null
            val ttl = if (entry.value.isNullOrBlank()) 5L * 60L * 1000L else 24L * 60L * 60L * 1000L
            if (System.currentTimeMillis() - entry.savedAt > ttl) {
                values.remove(key, entry)
                return false to null
            }
            return true to entry.value
        }

        suspend fun getOrLoad(key: String, loader: suspend () -> String?): String? {
            val cached = getFresh(key)
            if (cached.first) return cached.second
            val promise = CompletableDeferred<String?>()
            val existing = inFlight.putIfAbsent(key, promise)
            if (existing != null) return existing.await()
            try {
                val value = loader()?.takeIf { it.startsWith("https://") }
                values[key] = PosterCacheEntry(value, System.currentTimeMillis())
                promise.complete(value)
                return value
            } catch (_: Exception) {
                values[key] = PosterCacheEntry(null, System.currentTimeMillis())
                promise.complete(null)
                return null
            } finally {
                inFlight.remove(key, promise)
            }
        }
    }

    private fun posterKey(title: String, type: String, year: String): String =
        listOf(title, type.substringBefore(" • "), year).joinToString("|") { it.trim().lowercase() }

    suspend fun resolve(context: Context, film: Film): String? {
        val supplied = film.posterUrl.trim().replaceFirst(Regex("^http://"), "https://")
        if (supplied.startsWith("https://")) return supplied
        val key = posterKey(film.title, film.type, film.year)
        return PosterCache.getOrLoad(key) {
            withContext(Dispatchers.IO) {
                val title = film.title.trim()
                if (title.isBlank()) return@withContext null
                val normalized = title.lowercase().replace(Regex("[^a-z0-9]"), "")
                var resolved: String? = null

                val tmdbToken = ApiCredentialVault.read(context, "tmdb").orEmpty()
                    .ifBlank { ApiCredentialVault.read(context, "tmdb_v4").orEmpty() }
                    .ifBlank { ApiCredentialVault.read(context, "tmdb_v3").orEmpty() }
                if (tmdbToken.isNotBlank() && ApiCredentialVault.enabled(context, "tmdb")) {
                    try {
                        val query = URLEncoder.encode(title, "UTF-8")
                        val media = if (film.type.startsWith("SERIES")) "tv" else "movie"
                        val endpoint = if (film.type.startsWith("ANIME")) "multi" else media
                        val url = "https://api.themoviedb.org/3/search/$endpoint?query=$query&include_adult=false&page=1"
                        val response = try {
                            HttpJsonClient.publicGet(url, headers = mapOf("Authorization" to "Bearer $tmdbToken"))
                        } catch (_: Exception) {
                            HttpJsonClient.publicGet(url + "&api_key=" + URLEncoder.encode(tmdbToken, "UTF-8"))
                        }
                        val results = JSONObject(response).optJSONArray("results") ?: org.json.JSONArray()
                        for (i in 0 until results.length()) {
                            val item = results.optJSONObject(i) ?: continue
                            val candidate = item.optString("title").ifBlank { item.optString("name") }
                            val candidateKey = candidate.lowercase().replace(Regex("[^a-z0-9]"), "")
                            val date = item.optString("release_date").ifBlank { item.optString("first_air_date") }
                            val yearMatch = film.year.length >= 4 && date.startsWith(film.year.take(4))
                            if (candidateKey == normalized || (candidateKey.length > 4 && normalized.length > 4 &&
                                    (candidateKey.contains(normalized) || normalized.contains(candidateKey)) &&
                                    (film.year == "—" || yearMatch))) {
                                val path = item.optString("poster_path")
                                if (path.isNotBlank() && path != "null") {
                                    resolved = "https://image.tmdb.org/t/p/w500$path"
                                    break
                                }
                            }
                        }
                    } catch (_: Exception) { }
                }

                if (resolved == null && ApiCredentialVault.enabled(context, "omdb")) {
                    try {
                        val keyValue = ApiCredentialVault.read(context, "omdb").orEmpty()
                        if (keyValue.isNotBlank()) {
                            val query = URLEncoder.encode(title, "UTF-8")
                            val results = JSONObject(HttpJsonClient.publicGet(
                                "https://www.omdbapi.com/?apikey=${URLEncoder.encode(keyValue, "UTF-8")}&s=$query"
                            )).optJSONArray("Search") ?: org.json.JSONArray()
                            for (i in 0 until minOf(results.length(), 10)) {
                                val item = results.optJSONObject(i) ?: continue
                                if (item.optString("Title").lowercase().replace(Regex("[^a-z0-9]"), "") == normalized) {
                                    val poster = item.optString("Poster")
                                    if (poster.startsWith("http")) {
                                        resolved = poster.replaceFirst(Regex("^http://"), "https://")
                                        break
                                    }
                                }
                            }
                        }
                    } catch (_: Exception) { }
                }

                if (resolved == null && ApiCredentialVault.enabled(context, "mdblist")) {
                    try {
                        val keyValue = ApiCredentialVault.read(context, "mdblist").orEmpty()
                        if (keyValue.isNotBlank()) {
                            val query = URLEncoder.encode(title, "UTF-8")
                            val results = JSONObject(HttpJsonClient.publicGet(
                                "https://api.mdblist.com/search/any?apikey=${URLEncoder.encode(keyValue, "UTF-8")}&query=$query&limit=10"
                            )).optJSONArray("search") ?: org.json.JSONArray()
                            for (i in 0 until minOf(results.length(), 10)) {
                                val item = results.optJSONObject(i) ?: continue
                                if (item.optString("title").lowercase().replace(Regex("[^a-z0-9]"), "") == normalized) {
                                    val poster = item.optString("poster")
                                    if (poster.startsWith("http")) {
                                        resolved = poster.replaceFirst(Regex("^http://"), "https://")
                                        break
                                    }
                                }
                            }
                        }
                    } catch (_: Exception) { }
                }

                if (resolved == null && film.type.startsWith("SERIES")) {
                    try {
                        val query = URLEncoder.encode(title, "UTF-8")
                        val results = org.json.JSONArray(HttpJsonClient.publicGet("https://api.tvmaze.com/search/shows?q=$query"))
                        for (i in 0 until minOf(results.length(), 10)) {
                            val show = results.optJSONObject(i)?.optJSONObject("show") ?: continue
                            if (show.optString("name").lowercase().replace(Regex("[^a-z0-9]"), "") == normalized) {
                                resolved = show.optJSONObject("image")?.optString("original").orEmpty()
                                    .ifBlank { show.optJSONObject("image")?.optString("medium").orEmpty() }
                                    .replaceFirst(Regex("^http://"), "https://")
                                if (resolved.isNullOrBlank()) resolved = null
                                if (resolved != null) break
                            }
                        }
                    } catch (_: Exception) { }
                }

                if (resolved == null && film.type.startsWith("ANIME")) {
                    try {
                        val safeTitle = title.replace("\\", "\\\\").replace("\"", "\\\"")
                        val payload = JSONObject().put(
                            "query",
                            "query { Media(search:\"$safeTitle\", type:ANIME) { title { romaji english } coverImage { extraLarge large } } }"
                        ).toString()
                        val results = JSONObject(HttpJsonClient.request(
                            "https://graphql.anilist.co", method = "POST", body = payload
                        )).optJSONObject("data")?.optJSONObject("Media")
                        val names = results?.optJSONObject("title")
                        val match = listOf(names?.optString("english"), names?.optString("romaji"))
                            .filterNotNull().any { it.lowercase().replace(Regex("[^a-z0-9]"), "") == normalized }
                        if (match) resolved = results?.optJSONObject("coverImage")?.optString("extraLarge").orEmpty()
                            .ifBlank { results?.optJSONObject("coverImage")?.optString("large").orEmpty() }
                    } catch (_: Exception) { }
                }
                resolved?.takeIf { it.startsWith("http") }?.replaceFirst(Regex("^http://"), "https://")
            }
        }
    }
}
