package com.smflix.android.data.datasource

import android.content.Context
import androidx.compose.ui.graphics.Color
import com.smflix.android.core.storage.ApiCredentialVault
import com.smflix.android.data.model.DetailEpisode
import com.smflix.android.data.model.DetailPerson
import com.smflix.android.data.model.DetailTrailer
import com.smflix.android.Film
import com.smflix.android.data.model.FilmDetailData
import com.smflix.android.core.network.HttpJsonClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.URLEncoder

/**
 * Loads supplementary metadata for the detail screen.
 *
 * This keeps provider-specific HTTP and JSON parsing out of the UI source file
 * while preserving existing provider selection, limits and fallback behavior.
 */
object FilmDetailDataSource {
    suspend fun load(context: Context, film: Film): FilmDetailData = withContext(Dispatchers.IO) {
        try {
            when (film.source.uppercase()) {
                "TMDB" -> {
                    val token = ApiCredentialVault.read(context, "tmdb").orEmpty().ifBlank { ApiCredentialVault.read(context, "tmdb_v4").orEmpty() }.ifBlank { ApiCredentialVault.read(context, "tmdb_v3").orEmpty() }
                    if (token.isBlank() || film.externalId.toLongOrNull() == null) return@withContext FilmDetailData()
                    val kind = if (film.type.startsWith("SERIES", true)) "tv" else "movie"
                    suspend fun get(path: String): JSONObject {
                        val url = "https://api.themoviedb.org/3/" + path
                        val raw = try { HttpJsonClient.publicGet(url, headers = mapOf("Authorization" to "Bearer " + token)) }
                        catch (_: Exception) { HttpJsonClient.publicGet(url + (if (url.contains("?")) "&" else "?") + "api_key=" + URLEncoder.encode(token, "UTF-8")) }
                        return JSONObject(raw)
                    }
                    val credits = get(kind + "/" + film.externalId + "/credits")
                    val videos = try { get(kind + "/" + film.externalId + "/videos").optJSONArray("results") ?: org.json.JSONArray() } catch (_: Exception) { org.json.JSONArray() }
                    val trailers = buildList {
                        for (i in 0 until minOf(videos.length(), 20)) {
                            val video = videos.optJSONObject(i) ?: continue
                            val site = video.optString("site")
                            val key = video.optString("key")
                            val type = video.optString("type")
                            if (site.equals("YouTube", true) && key.isNotBlank() && type in listOf("Trailer", "Teaser", "Clip")) {
                                add(DetailTrailer(video.optString("name").ifBlank { type }, site, key, type))
                            }
                        }
                    }.sortedBy { if (it.type == "Trailer") 0 else if (it.type == "Teaser") 1 else 2 }
                    val castArray = credits.optJSONArray("cast")
                    val crewArray = credits.optJSONArray("crew")
                    val cast = buildList {
                        for (i in 0 until minOf(castArray?.length() ?: 0, 12)) {
                            val item = castArray?.optJSONObject(i) ?: continue
                            val name = item.optString("name")
                            if (name.isNotBlank()) add(DetailPerson(name, item.optString("character").ifBlank { "Cast" }))
                        }
                    }
                    val crew = buildList {
                        for (i in 0 until minOf(crewArray?.length() ?: 0, 8)) {
                            val item = crewArray?.optJSONObject(i) ?: continue
                            val job = item.optString("job")
                            val name = item.optString("name")
                            if (name.isNotBlank() && job in listOf("Director", "Writer", "Screenplay", "Producer")) add(DetailPerson(name, job))
                        }
                    }.distinctBy { it.name to it.role }
                    val relatedRoot = try { get(kind + "/" + film.externalId + "/recommendations") } catch (_: Exception) { JSONObject() }
                    val relatedArray = relatedRoot.optJSONArray("results")
                    val related = buildList {
                        for (i in 0 until minOf(relatedArray?.length() ?: 0, 12)) {
                            val item = relatedArray?.optJSONObject(i) ?: continue
                            val title = item.optString("title").ifBlank { item.optString("name") }
                            if (title.isBlank()) continue
                            val date = item.optString("release_date").ifBlank { item.optString("first_air_date") }
                            val poster = item.optString("poster_path")
                            add(Film(title, if (kind == "tv") "SERIES • TMDB" else "MOVIE • TMDB", date.take(4).ifBlank { "—" }, Color(0xFF394052),
                                item.optString("overview").take(420), language = item.optString("original_language"), source = "TMDB",
                                externalId = item.optString("id"), posterUrl = poster.takeIf { it.isNotBlank() && it != "null" }?.let { "https://image.tmdb.org/t/p/w500" + it }.orEmpty()))
                        }
                    }
                    val episodes = if (kind == "tv") try {
                        val seasons = get("tv/" + film.externalId).optJSONArray("seasons") ?: org.json.JSONArray()
                        buildList {
                            for (i in 0 until minOf(seasons.length(), 5)) {
                                val seasonNo = seasons.optJSONObject(i)?.optInt("season_number", -1) ?: -1
                                if (seasonNo < 0) continue
                                val eps = get("tv/" + film.externalId + "/season/" + seasonNo).optJSONArray("episodes") ?: continue
                                for (j in 0 until minOf(eps.length(), 40)) {
                                    val ep = eps.optJSONObject(j) ?: continue
                                    val name = ep.optString("name")
                                    if (name.isNotBlank()) add(DetailEpisode(name, seasonNo, ep.optInt("episode_number"), ep.optString("air_date"), ep.optString("overview").take(220)))
                                }
                            }
                        }
                    } catch (_: Exception) { emptyList() } else emptyList()
                    FilmDetailData(cast, crew, related, episodes, trailers)
                }
                "TVMAZE" -> {
                    if (film.externalId.toLongOrNull() == null) return@withContext FilmDetailData()
                    val id = film.externalId
                    val castRoot = org.json.JSONArray(HttpJsonClient.publicGet("https://api.tvmaze.com/shows/" + id + "/cast"))
                    val cast = buildList {
                        for (i in 0 until minOf(castRoot.length(), 12)) {
                            val item = castRoot.optJSONObject(i) ?: continue
                            val person = item.optJSONObject("person")?.optString("name").orEmpty()
                            val character = item.optJSONObject("character")?.optString("name").orEmpty()
                            if (person.isNotBlank()) add(DetailPerson(person, character.ifBlank { "Cast" }))
                        }
                    }
                    val episodeRoot = org.json.JSONArray(HttpJsonClient.publicGet("https://api.tvmaze.com/shows/" + id + "/episodes"))
                    val episodes = buildList {
                        for (i in 0 until minOf(episodeRoot.length(), 100)) {
                            val item = episodeRoot.optJSONObject(i) ?: continue
                            val name = item.optString("name")
                            if (name.isNotBlank()) add(DetailEpisode(name, item.optInt("season"), item.optInt("number"), item.optString("airdate"), item.optString("summary").replace(Regex("<[^>]*>"), " ").take(220)))
                        }
                    }
                    FilmDetailData(cast = cast, episodes = episodes)
                }
                else -> FilmDetailData()
            }
        } catch (_: Exception) { FilmDetailData() }
    }
}
