package com.smflix.android

import com.smflix.android.data.datasource.FilmPosterDataSource
import com.smflix.android.data.datasource.ExploreCollectionDataSource

import com.smflix.android.data.datasource.RestCatalogueDataSource

import com.smflix.android.core.network.HttpJsonClient
import com.smflix.android.core.network.KitsuApiClient
import com.smflix.android.data.repository.toFilm
import com.smflix.android.data.datasource.ProviderConnectionDataSource
import com.smflix.android.data.datasource.HomeCatalogueDataSource
import com.smflix.android.data.datasource.MultiSourceSearchDataSource

import com.smflix.android.core.storage.ApiCredentialVault
import com.smflix.android.core.storage.CatalogCacheEntry
import com.smflix.android.core.storage.CatalogCacheStore

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.URLEncoder

private data class ApiProvider(
    val id: String,
    val name: String,
    val purpose: String,
    val needsKey: Boolean,
    val hint: String
)

private val apiProviders = listOf(
    ApiProvider("tvmaze", "TVmaze", "TV shows, episodes and schedules", false, "No key required"),
    ApiProvider("mdblist", "MDBList", "Movie and show search and catalogue metadata", true, "MDBList API Key"),
    ApiProvider("omdb", "OMDb", "Movie and series details, IMDb IDs and ratings", true, "OMDb API Key"),
    ApiProvider("anilist", "AniList", "Anime search, seasons, genres and scores", false, "Public GraphQL API"),
    ApiProvider("kitsu", "Kitsu", "Anime catalogue and discovery", false, "Public API")
)




@Composable
private fun TmdbCredentialCard(fg: Color) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var value by remember { mutableStateOf(
        ApiCredentialVault.read(context, "tmdb").orEmpty()
            .ifBlank { ApiCredentialVault.read(context, "tmdb_v4").orEmpty() }
            .ifBlank { ApiCredentialVault.read(context, "tmdb_v3").orEmpty() }
    ) }
    var status by remember { mutableStateOf(if (value.isBlank()) "Not configured" else if (ApiCredentialVault.isVerified(context, "tmdb")) "Verified • saved on this device" else "Saved • verify once") }
    var busy by remember { mutableStateOf(false) }
    var showKey by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(15.dp)).padding(13.dp)) {
        Text("TMDB", color = fg, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        Text("Ek hi field mein API Key (v3) ya Read Access Token (v4) paste karo. App automatically detect karega.", color = Muted, fontSize = 10.sp)
        OutlinedTextField(
            value = value,
            onValueChange = { value = it; status = "Unsaved changes" },
            modifier = Modifier.fillMaxWidth().padding(top = 9.dp),
            singleLine = true,
            label = { Text("TMDB API Key / Read Access Token") },
            visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = {
                IconButton(onClick = { showKey = !showKey }) {
                    Icon(
                        imageVector = if (showKey) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                        contentDescription = if (showKey) "Hide API key" else "Show API key",
                        tint = Rose
                    )
                }
            },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Rose, focusedLabelColor = Rose, cursorColor = Rose)
        )
        Row(Modifier.fillMaxWidth().padding(top = 7.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = {
                if (value.isBlank()) status = "Enter your TMDB credential first"
                else try {
                    ApiCredentialVault.save(context, "tmdb", value.trim())
                    status = "Saved securely on this device"
                } catch (_: Exception) { status = "Secure save failed" }
            }, modifier = Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = Rose, contentColor = Ink)) {
                Text("Save", fontSize = 10.sp)
            }
            OutlinedButton(onClick = {
                if (value.isBlank()) status = "Enter your TMDB credential first"
                else {
                    busy = true
                    status = "Verifying…"
                    scope.launch {
                        val result = ProviderConnectionDataSource.verifyTmdbCredential(value.trim())
                        busy = false
                        status = result
                        if (result.startsWith("Connected")) try {
                            ApiCredentialVault.save(context, "tmdb", value.trim())
                            ApiCredentialVault.setVerified(context, "tmdb", true)
                            status = "Verified • saved on this device"
                        } catch (_: Exception) { status = "Verified, but secure save failed" }
                    }
                }
            }, enabled = !busy, modifier = Modifier.weight(1f)) {
                if (busy) CircularProgressIndicator(Modifier.size(13.dp), strokeWidth = 2.dp)
                else Text("Verify", fontSize = 10.sp)
            }
            TextButton(onClick = {
                ApiCredentialVault.clear(context, "tmdb")
                ApiCredentialVault.clear(context, "tmdb_v3")
                ApiCredentialVault.clear(context, "tmdb_v4")
                value = ""
                status = "Credential removed"
            }) { Text("Remove", color = Rose, fontSize = 10.sp) }
        }
        Text(status, color = if (status.startsWith("Connected") || status.startsWith("Saved")) Rose else Muted, fontSize = 10.sp)
    }
}

@Composable
fun ApiManagerSection(fg: Color) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Your own API credentials stay on this device. Public sources do not need a key.", color = Muted, fontSize = 10.sp)
        TmdbCredentialCard(fg)
        apiProviders.forEach { provider ->
            var credential by remember(provider.id) { mutableStateOf(ApiCredentialVault.read(context, provider.id).orEmpty()) }
            var enabled by remember(provider.id) { mutableStateOf(ApiCredentialVault.enabled(context, provider.id)) }
            var status by remember(provider.id) {
                mutableStateOf(
                    if (provider.needsKey && credential.isBlank()) "Not configured"
                    else if (provider.needsKey && ApiCredentialVault.isVerified(context, provider.id)) "Verified • saved on this device"
                    else if (provider.needsKey) "Saved • verify once"
                    else "Public API • ready"
                )
            }
            var busy by remember(provider.id) { mutableStateOf(false) }
            var showCredential by remember(provider.id) { mutableStateOf(false) }
            Column(Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(15.dp)).padding(13.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(provider.name, color = fg, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        Text(provider.purpose, color = Muted, fontSize = 10.sp)
                    }
                    Switch(checked = enabled, onCheckedChange = {
                        enabled = it
                        ApiCredentialVault.setEnabled(context, provider.id, it)
                    })
                }
                if (provider.needsKey) {
                    OutlinedTextField(
                        value = credential,
                        onValueChange = { credential = it; status = "Unsaved changes" },
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        singleLine = true,
                        label = { Text(provider.hint) },
                        visualTransformation = if (showCredential) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showCredential = !showCredential }) {
                                Icon(
                                    imageVector = if (showCredential) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                    contentDescription = if (showCredential) "Hide API key" else "Show API key",
                                    tint = Rose
                                )
                            }
                        },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Rose, focusedLabelColor = Rose, cursorColor = Rose)
                    )
                } else {
                    Text(provider.hint, color = Rose, fontSize = 10.sp, modifier = Modifier.padding(top = 8.dp))
                }
                Row(Modifier.fillMaxWidth().padding(top = 7.dp), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    Button(onClick = {
                        if (provider.needsKey && credential.isBlank()) status = "Enter the API key first"
                        else try {
                            if (provider.needsKey) ApiCredentialVault.save(context, provider.id, credential.trim())
                            status = if (provider.needsKey) "Saved securely on this device" else "Public source enabled"
                        } catch (_: Exception) { status = "Secure save failed" }
                    }, modifier = Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = Rose, contentColor = Ink)) {
                        Text("Save", fontSize = 11.sp)
                    }
                    OutlinedButton(onClick = {
                        if (provider.needsKey && credential.isBlank()) status = "Enter the API key first"
                        else {
                            busy = true
                            status = "Verifying…"
                            scope.launch {
                                val result = ProviderConnectionDataSource.verifyProvider(provider.id, credential.trim())
                                busy = false
                                status = result
                                if (provider.needsKey && result.startsWith("Connected")) {
                                    try {
                                        ApiCredentialVault.save(context, provider.id, credential.trim())
                                        ApiCredentialVault.setVerified(context, provider.id, true)
                                        status = "Verified • saved on this device"
                                    } catch (_: Exception) { status = "Verified, but secure save failed" }
                                }
                            }
                        }
                    }, enabled = !busy, modifier = Modifier.weight(1f)) {
                        if (busy) CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                        else Text("Verify", fontSize = 11.sp)
                    }
                    TextButton(onClick = {
                        ApiCredentialVault.clear(context, provider.id)
                        credential = ""
                        status = "Credential removed"
                    }) { Text("Remove", color = Rose, fontSize = 10.sp) }
                }
                Text(status, color = if (status.startsWith("Connected") || status.startsWith("Saved")) Rose else Muted,
                    fontSize = 10.sp, modifier = Modifier.padding(top = 4.dp))
            }
        }
        Text("TMDB, TVmaze and MDBList attribution/licence notices must be retained. MDBList ratings are not displayed here. Provider access and rate limits can change.", color = Muted, fontSize = 9.sp)
    }
}


data class DetailPerson(val name: String, val role: String)
data class DetailEpisode(val title: String, val season: Int, val episode: Int, val airDate: String, val overview: String)
data class DetailTrailer(val name: String, val site: String, val key: String, val type: String)
data class FilmDetailData(val cast: List<DetailPerson> = emptyList(), val crew: List<DetailPerson> = emptyList(), val recommendations: List<Film> = emptyList(), val episodes: List<DetailEpisode> = emptyList(), val trailers: List<DetailTrailer> = emptyList())



fun readCachedHomeCatalogue(context: Context, category: String): List<Film> =
    CatalogCacheStore.read(context, category).map { entry ->
        Film(
            entry.title,
            entry.type,
            entry.year,
            Color(0xFF394052),
            entry.description,
            entry.rating,
            entry.language,
            entry.source,
            entry.externalId,
            entry.posterUrl,
        )
    }

private fun saveHomeCatalogue(context: Context, category: String, films: List<Film>) {
    CatalogCacheStore.write(
        context,
        category,
        films.map { film ->
            CatalogCacheEntry(
                title = film.title,
                type = film.type,
                year = film.year,
                description = film.description,
                rating = film.contentRating,
                language = film.language,
                source = film.source,
                externalId = film.externalId,
                posterUrl = film.posterUrl,
            )
        },
    )
}

suspend fun loadHomeCatalogue(context: Context, category: String): List<Film> {
    val unique = HomeCatalogueDataSource.load(context, category)
    if (unique.isNotEmpty()) saveHomeCatalogue(context, category, unique)
    return unique
}
suspend fun searchRestCatalogue(context: Context, query: String): List<Film> =
    RestCatalogueDataSource.search(context, query)

suspend fun resolveFilmPoster(context: Context, film: Film): String? =
    FilmPosterDataSource.resolve(context, film)


suspend fun loadExploreCollection(context: Context, name: String, category: String): List<Film> =
    ExploreCollectionDataSource.load(context, name, category)

internal suspend fun searchMultiSource(context: Context, rawQuery: String): List<Film> =
    MultiSourceSearchDataSource.search(context, rawQuery)

@Composable
fun ApiSearchPanel(query: String, searchType: String, searchYear: String, searchLanguage: String, fg: Color, openFilm: (Film) -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val repository = remember(context) { com.smflix.android.data.repository.CatalogRepositoryImpl(context) }
    val prefs = remember(context) { context.getSharedPreferences("smflix_settings", Context.MODE_PRIVATE) }
    val activeProfile = prefs.getString("active_profile", "Main Profile") ?: "Main Profile"
    var sourceResults by remember { mutableStateOf<List<Film>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf("") }
    LaunchedEffect(query, activeProfile, repository) {
        if (query.isBlank()) {
            sourceResults = emptyList()
            loading = false
            return@LaunchedEffect
        }
        loading = true
        errorMessage = ""
        delay(400)
        try {
            repository.search(query).fold(
                onSuccess = { titles -> sourceResults = titles.map { it.toFilm() } },
                onFailure = {
                    sourceResults = emptyList()
                    errorMessage = "Search temporarily unavailable. Check your connection and enabled API sources."
                }
            )
        } catch (_: Exception) {
            sourceResults = emptyList()
            errorMessage = "Search temporarily unavailable. Check your connection and enabled API sources."
        } finally {
            loading = false
        }
    }
    val profileKey = activeProfile.trim().lowercase().replace(Regex("[^a-z0-9]+"), "_")
    val watched = prefs.getStringSet("watched_titles_" + profileKey, emptySet()) ?: emptySet()
    val hideWatched = prefs.getBoolean("hide_watched_content_" + profileKey, prefs.getBoolean("hide_watched_content", false))
    val ratingEnabled = prefs.getBoolean("rating_filter_enabled", false)
    val maxRating = prefs.getString("maximum_content_rating", "PG-13") ?: "PG-13"
    val ratingLevels = listOf("G", "PG", "PG-13", "16+", "18+")
    val results = sourceResults.filter { film ->
        val ratingIndex = ratingLevels.indexOf(film.contentRating)
        val maxIndex = ratingLevels.indexOf(maxRating)
        val ratingMatches = !ratingEnabled || (ratingIndex >= 0 && maxIndex >= 0 && ratingIndex <= maxIndex)
        val typeMatches = searchType == "All" ||
            (searchType == "Movies" && film.type.startsWith("MOVIE")) ||
            (searchType == "Series" && film.type.startsWith("SERIES")) ||
            (searchType == "Anime" && film.type.startsWith("ANIME"))
        val languageMatches = when (searchLanguage) {
            "English" -> film.language.equals("en", true) || film.language.equals("English", true)
            "Japanese" -> film.language.equals("ja", true) || film.language.equals("Japanese", true)
            "Korean" -> film.language.equals("ko", true) || film.language.equals("Korean", true)
            "Other" -> film.language.isNotBlank() && film.language.lowercase() !in listOf("en", "english", "ja", "japanese", "ko", "korean")
            else -> true
        }
        (!hideWatched || film.title !in watched) && ratingMatches && typeMatches &&
            (searchYear == "All years" || film.year == searchYear) && languageMatches
    }
    Column(Modifier.fillMaxWidth()) {
        Text("LIVE CATALOGUE RESULTS • ${results.size}", color = Muted, fontSize = 9.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(start = 20.dp, top = 10.dp, bottom = 8.dp))
        when {
            loading -> Row(Modifier.fillMaxWidth().padding(24.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(18.dp), color = Rose, strokeWidth = 2.dp)
                Text("  Searching connected sources…", color = Muted, fontSize = 11.sp)
            }
            results.isEmpty() -> Text(errorMessage.ifBlank { "No matching results. Enable providers in Extensions & APIs or try another title." },
                color = Muted, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp))
            else -> results.forEach { film ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 4.dp)
                    .background(Panel, RoundedCornerShape(13.dp)).clickable { openFilm(film) }.padding(11.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(11.dp)) {
                    FilmArtwork(film, Modifier.size(width = 48.dp, height = 68.dp), 8)
                    Column(Modifier.weight(1f)) {
                        Text(film.title, color = fg, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        Text(listOf(film.type, film.year, film.language.takeIf { it.isNotBlank() }, film.source)
                            .filter { !it.isNullOrBlank() }.joinToString(" • "), color = Rose, fontSize = 9.sp, maxLines = 1)
                        if (film.description.isNotBlank()) Text(film.description, color = Muted, fontSize = 10.sp, maxLines = 2)
                    }
                    Icon(Icons.Default.ChevronRight, null, tint = Muted)
                }
            }
        }
    }
}


/** Resolve TMDB numeric IDs to IMDb IDs before asking Stremio-compatible stream add-ons. */
internal suspend fun resolveExternalStreamLookupId(context: Context, film: Film): String = withContext(Dispatchers.IO) {
    val fallback = film.externalId.trim()
    if (!film.source.equals("TMDB", true) || fallback.toLongOrNull() == null) return@withContext fallback
    val token = ApiCredentialVault.read(context, "tmdb").orEmpty()
        .ifBlank { ApiCredentialVault.read(context, "tmdb_v4").orEmpty() }
        .ifBlank { ApiCredentialVault.read(context, "tmdb_v3").orEmpty() }
    if (token.isBlank()) return@withContext fallback
    val kind = if (film.type.startsWith("SERIES", true)) "tv" else "movie"
    runCatching {
        val endpoint = "https://api.themoviedb.org/3/" + kind + "/" + fallback + "/external_ids"
        val json = try {
            JSONObject(HttpJsonClient.request(endpoint, headers = mapOf("Authorization" to "Bearer " + token)))
        } catch (_: Exception) {
            JSONObject(HttpJsonClient.request(endpoint + "?api_key=" + URLEncoder.encode(token, "UTF-8")))
        }
        json.optString("imdb_id").takeIf { it.isNotBlank() } ?: fallback
    }.getOrDefault(fallback)
}
