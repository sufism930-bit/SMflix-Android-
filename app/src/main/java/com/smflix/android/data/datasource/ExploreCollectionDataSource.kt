package com.smflix.android.data.datasource

import android.content.Context
import androidx.compose.ui.graphics.Color
import com.smflix.android.Film
import com.smflix.android.core.network.HttpJsonClient
import com.smflix.android.core.storage.ApiCredentialVault
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.URLEncoder

/** Loads curated Explore collections without coupling catalogue networking to the UI source file. */
object ExploreCollectionDataSource {
    suspend fun load(context: Context, name: String, category: String): List<Film> = withContext(Dispatchers.IO) {
        val token = ApiCredentialVault.read(context, "tmdb").orEmpty()
            .ifBlank { ApiCredentialVault.read(context, "tmdb_v4").orEmpty() }
            .ifBlank { ApiCredentialVault.read(context, "tmdb_v3").orEmpty() }
        val isAnime = category == "Anime" || name.endsWith(" Anime")
        val year = Regex("(19|20)\\d{2}").find(name)?.value
        val genreIds = mapOf("Action" to 28, "Adventure" to 12, "Comedy" to 35, "Drama" to 18,
            "Fantasy" to 14, "Sci-Fi" to 878, "Thriller" to 53, "Romance" to 10749)
        val universeQueries = mapOf("Marvel / MCU" to listOf("Avengers", "Iron Man", "Guardians of the Galaxy"),
            "DC Universe" to listOf("Batman", "Superman", "Wonder Woman"), "Star Wars" to listOf("Star Wars"),
            "Harry Potter" to listOf("Harry Potter", "Fantastic Beasts"), "MonsterVerse" to listOf("Godzilla", "Kong"),
            "Dragon Ball" to listOf("Dragon Ball"), "Naruto" to listOf("Naruto"),
            "One Piece" to listOf("One Piece"), "Demon Slayer" to listOf("Demon Slayer"))
        val results = mutableListOf<Film>()
        fun addTmdb(item: org.json.JSONObject, kind: String) {
            val title = item.optString("title").ifBlank { item.optString("name") }
            val poster = item.optString("poster_path")
            if (title.isBlank() || poster.isBlank() || poster == "null") return
            val date = item.optString("release_date").ifBlank { item.optString("first_air_date") }
            results.add(Film(title, if (kind == "movie") "MOVIE • TMDB" else "SERIES • TMDB",
                date.take(4).ifBlank { "—" }, Color(0xFF394052),
                item.optString("overview").ifBlank { "Catalogue information from TMDB." }.take(420),
                language = item.optString("original_language"), source = "TMDB",
                externalId = item.optString("id"), posterUrl = "https://image.tmdb.org/t/p/w500$poster"))
        }
        if (isAnime) {
            try {
                val query = if (year != null)
                    "query { Page(page:1, perPage:30) { media(type:ANIME, sort:POPULARITY_DESC, isAdult:false, seasonYear:$year) { id title { english romaji } startDate { year } description coverImage { extraLarge large } genres } } }"
                else if (genreIds.containsKey(name))
                    "query { Page(page:1, perPage:30) { media(type:ANIME, sort:POPULARITY_DESC, isAdult:false, genre: \"$name\") { id title { english romaji } startDate { year } description coverImage { extraLarge large } genres } } }"
                else "query { Page(page:1, perPage:30) { media(type:ANIME, sort:TRENDING_DESC, isAdult:false) { id title { english romaji } startDate { year } description coverImage { extraLarge large } genres } } }"
                val root = JSONObject(HttpJsonClient.request("https://graphql.anilist.co", "POST", body = JSONObject().put("query", query).toString()))
                val arr = root.optJSONObject("data")?.optJSONObject("Page")?.optJSONArray("media") ?: org.json.JSONArray()
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    val titles = item.optJSONObject("title")
                    val title = titles?.optString("english").orEmpty().ifBlank { titles?.optString("romaji").orEmpty() }
                    val itemYear = item.optJSONObject("startDate")?.optInt("year", 0) ?: 0
                    val genres = item.optJSONArray("genres")
                    if (year != null && itemYear.toString() != year) continue
                    if (genreIds.containsKey(name) && (genres == null || (0 until genres.length()).none { genres.optString(it).equals(name, true) })) continue
                    val cover = item.optJSONObject("coverImage")?.optString("extraLarge").orEmpty()
                        .ifBlank { item.optJSONObject("coverImage")?.optString("large").orEmpty() }
                    if (title.isNotBlank() && cover.startsWith("http")) results.add(Film(title, "ANIME • ANILIST",
                        itemYear.takeIf { it > 0 }?.toString() ?: "—", Color(0xFF354A5C),
                        item.optString("description").replace(Regex("<[^>]*>"), " ").take(420),
                        source = "AniList", externalId = item.optString("id"), posterUrl = cover))
                }
            } catch (_: Exception) { }
        } else if (token.isNotBlank() && ApiCredentialVault.enabled(context, "tmdb")) {
            suspend fun tmdb(path: String): org.json.JSONArray {
                val url = "https://api.themoviedb.org/3/$path"
                val raw = try { HttpJsonClient.publicGet(url, headers = mapOf("Authorization" to "Bearer $token")) }
                    catch (_: Exception) { HttpJsonClient.publicGet(url + (if (url.contains("?")) "&" else "?") + "api_key=" + URLEncoder.encode(token, "UTF-8")) }
                return JSONObject(raw).optJSONArray("results") ?: org.json.JSONArray()
            }
            try {
                val gid = genreIds[name]
                when {
                    year != null -> {
                        val y = year
                        val movies = tmdb("discover/movie?include_adult=false&sort_by=popularity.desc&primary_release_year=$y")
                        for (i in 0 until minOf(movies.length(), 30)) addTmdb(movies.optJSONObject(i) ?: continue, "movie")
                        val shows = tmdb("discover/tv?include_adult=false&sort_by=popularity.desc&first_air_date_year=$y")
                        for (i in 0 until minOf(shows.length(), 20)) addTmdb(shows.optJSONObject(i) ?: continue, "tv")
                    }
                    gid != null -> {
                        val movies = tmdb("discover/movie?include_adult=false&sort_by=popularity.desc&with_genres=$gid")
                        for (i in 0 until minOf(movies.length(), 24)) addTmdb(movies.optJSONObject(i) ?: continue, "movie")
                        val tvId = mapOf(28 to 10759, 12 to 10759, 35 to 35, 18 to 18, 14 to 10765, 878 to 10765, 53 to 9648, 10749 to 10766)[gid] ?: gid
                        val shows = tmdb("discover/tv?include_adult=false&sort_by=popularity.desc&with_genres=$tvId")
                        for (i in 0 until minOf(shows.length(), 20)) addTmdb(shows.optJSONObject(i) ?: continue, "tv")
                    }
                    universeQueries[name] != null -> {
                        for (term in universeQueries[name]!!) {
                            val q = URLEncoder.encode(term, "UTF-8")
                            val arr = tmdb("search/multi?query=$q&include_adult=false")
                            for (i in 0 until minOf(arr.length(), 12)) {
                                val item = arr.optJSONObject(i) ?: continue
                                val kind = item.optString("media_type")
                                if (kind == "movie" || kind == "tv") addTmdb(item, kind)
                            }
                        }
                    }
                    else -> {
                        val endpoint = when (name) {
                            "Top Rated 9+" -> "movie/top_rated?include_adult=false"
                            "Weekend Binge" -> "trending/all/week?include_adult=false"
                            else -> "movie/popular?include_adult=false"
                        }
                        val arr = tmdb(endpoint)
                        for (i in 0 until minOf(arr.length(), 30)) {
                            val item = arr.optJSONObject(i) ?: continue
                            addTmdb(item, item.optString("media_type").ifBlank { "movie" })
                        }
                        val tv = tmdb("tv/popular?include_adult=false")
                        for (i in 0 until minOf(tv.length(), 12)) addTmdb(tv.optJSONObject(i) ?: continue, "tv")
                    }
                }
            } catch (_: Exception) { }
        }
        results.distinctBy { it.title.lowercase().replace(Regex("[^a-z0-9]"), "") }.take(60)
    }
}
