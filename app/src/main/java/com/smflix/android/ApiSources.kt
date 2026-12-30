package com.smflix.android

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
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
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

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

private object ApiCredentialVault {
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

private fun requestApi(url: String, method: String = "GET", headers: Map<String, String> = emptyMap(), body: String? = null): String {
    val connection = (URL(url).openConnection() as HttpURLConnection)
    try {
        connection.requestMethod = method
        connection.connectTimeout = 12000
        connection.readTimeout = 15000
        connection.setRequestProperty("Accept", "application/json")
        headers.forEach { (name, value) -> connection.setRequestProperty(name, value) }
        if (body != null) {
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        }
        val code = connection.responseCode
        val stream = if (code in 200..299) connection.inputStream else connection.errorStream
        val response = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        if (code !in 200..299) throw IllegalStateException("HTTP $code")
        return response
    } finally { connection.disconnect() }
}

private fun requestKitsu(path: String): String {
    val headers = mapOf(
        "Accept" to "application/vnd.api+json",
        "Content-Type" to "application/vnd.api+json",
        "User-Agent" to "SMflix-Android"
    )
    var lastError: Exception? = null
    // Kitsu's current client uses kitsu.app; retain kitsu.io as a compatible fallback.
    for (base in listOf("https://kitsu.app/api/edge", "https://kitsu.io/api/edge")) {
        try {
            val response = requestApi("$base/$path", headers = headers)
            val document = JSONObject(response)
            if (!document.has("data")) throw IllegalStateException("Unexpected JSON:API response")
            return response
        } catch (e: Exception) {
            lastError = e
        }
    }
    throw IllegalStateException("Kitsu endpoints unavailable: ${lastError?.message ?: "unknown error"}")
}

private suspend fun verifyProvider(context: Context, provider: ApiProvider, credential: String): String =
    withContext(Dispatchers.IO) {
        try {
            when (provider.id) {
                "tvmaze" -> {
                    requestApi("https://api.tvmaze.com/search/shows?q=office")
                    "Connected • TVmaze public API available"
                }
                "mdblist" -> {
                    val q = URLEncoder.encode("Batman", "UTF-8")
                    val json = JSONObject(requestApi("https://api.mdblist.com/search/any?apikey=${URLEncoder.encode(credential, "UTF-8")}&query=$q&limit=1"))
                    if (json.has("search")) "Connected • MDBList API key verified"
                    else "MDBList responded, but search format was unexpected"
                }
                "omdb" -> {
                    val q = URLEncoder.encode("Batman", "UTF-8")
                    val json = JSONObject(requestApi("https://www.omdbapi.com/?apikey=${URLEncoder.encode(credential, "UTF-8")}&s=$q"))
                    if (json.optString("Response") == "True") "Connected • OMDb key verified"
                    else "OMDb replied: ${json.optString("Error", "check API key")}"
                }
                "anilist" -> {
                    val payload = """{"query":"query { Media(id:1, type:ANIME) { id title { romaji } } }"}"""
                    requestApi("https://graphql.anilist.co", "POST", body = payload)
                    "Connected • AniList GraphQL available"
                }
                "kitsu" -> {
                    val document = JSONObject(requestKitsu("anime?page%5Blimit%5D=1"))
                    if (document.optJSONArray("data") != null) "Connected • Kitsu public API available"
                    else "Kitsu replied, but its JSON:API response was unexpected"
                }
                else -> "Unknown provider"
            }
        } catch (e: Exception) {
            when {
                e.message?.contains("HTTP 401") == true || e.message?.contains("HTTP 403") == true -> "Authentication failed • check the key"
                e.message?.contains("HTTP 429") == true -> "Rate limit reached • try again later"
                provider.id == "kitsu" -> "Kitsu connection failed • ${e.message ?: "check network or API availability"}"
                else -> "Connection failed • check internet or provider status"
            }
        }
    }


private suspend fun verifyTmdbCredential(credential: String): String = withContext(Dispatchers.IO) {
    val encoded = URLEncoder.encode(credential, "UTF-8")
    try {
        requestApi("https://api.themoviedb.org/3/configuration", headers = mapOf("Authorization" to "Bearer $credential"))
        "Connected • TMDB credential verified (v4)"
    } catch (_: Exception) {
        try {
            requestApi("https://api.themoviedb.org/3/configuration?api_key=$encoded")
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
                        val result = verifyTmdbCredential(value.trim())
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
                                val result = verifyProvider(context, provider, credential.trim())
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


internal fun isEpisodicFilm(film: Film): Boolean =
    film.type.startsWith("SERIES", true) ||
        (film.type.startsWith("ANIME", true) && !film.type.contains("MOVIE", true))

data class DetailPerson(val name: String, val role: String)
data class DetailEpisode(val title: String, val season: Int, val episode: Int, val airDate: String, val overview: String)
data class DetailTrailer(val name: String, val site: String, val key: String, val type: String)
data class FilmDetailData(val cast: List<DetailPerson> = emptyList(), val crew: List<DetailPerson> = emptyList(), val recommendations: List<Film> = emptyList(), val episodes: List<DetailEpisode> = emptyList(), val trailers: List<DetailTrailer> = emptyList())

suspend fun loadFilmDetailData(context: Context, film: Film): FilmDetailData = withContext(Dispatchers.IO) {
    try {
        when (film.source.uppercase()) {
            "TMDB" -> {
                val token = ApiCredentialVault.read(context, "tmdb").orEmpty().ifBlank { ApiCredentialVault.read(context, "tmdb_v4").orEmpty() }.ifBlank { ApiCredentialVault.read(context, "tmdb_v3").orEmpty() }
                if (token.isBlank() || film.externalId.toLongOrNull() == null) return@withContext FilmDetailData()
                val kind = if (isEpisodicFilm(film)) "tv" else "movie"
                suspend fun get(path: String): JSONObject {
                    val url = "https://api.themoviedb.org/3/" + path
                    val raw = try { requestApi(url, headers = mapOf("Authorization" to "Bearer " + token)) }
                    catch (_: Exception) { requestApi(url + (if (url.contains("?")) "&" else "?") + "api_key=" + URLEncoder.encode(token, "UTF-8")) }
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
            "ANILIST" -> {
                val mediaId = film.externalId.toIntOrNull() ?: return@withContext FilmDetailData()
                val payload = JSONObject().put("query",
                    "query { Media(id: $mediaId, type: ANIME) { episodes format } }").toString()
                val root = JSONObject(requestApi("https://graphql.anilist.co", "POST", body = payload))
                val media = root.optJSONObject("data")?.optJSONObject("Media") ?: return@withContext FilmDetailData()
                val episodesCount = media.optInt("episodes", 0).coerceIn(0, 500)
                val episodes = if (media.optString("format").equals("MOVIE", true)) emptyList() else
                    (1..episodesCount).map { number ->
                        DetailEpisode("Episode $number", 1, number, "", "")
                    }
                FilmDetailData(episodes = episodes)
            }
            "TVMAZE" -> {
                if (film.externalId.toLongOrNull() == null) return@withContext FilmDetailData()
                val id = film.externalId
                val castRoot = org.json.JSONArray(requestApi("https://api.tvmaze.com/shows/" + id + "/cast"))
                val cast = buildList {
                    for (i in 0 until minOf(castRoot.length(), 12)) {
                        val item = castRoot.optJSONObject(i) ?: continue
                        val person = item.optJSONObject("person")?.optString("name").orEmpty()
                        val character = item.optJSONObject("character")?.optString("name").orEmpty()
                        if (person.isNotBlank()) add(DetailPerson(person, character.ifBlank { "Cast" }))
                    }
                }
                val episodeRoot = org.json.JSONArray(requestApi("https://api.tvmaze.com/shows/" + id + "/episodes"))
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

private const val HOME_CACHE_PREFS = "smflix_home_catalogue_cache"

fun readCachedHomeCatalogue(context: Context, category: String): List<Film> {
    return try {
        val raw = context.getSharedPreferences(HOME_CACHE_PREFS, Context.MODE_PRIVATE)
            .getString("catalogue_$category", null) ?: return emptyList()
        val root = JSONObject(raw)
        val savedAt = root.optLong("savedAt", 0L)
        if (savedAt <= 0L || System.currentTimeMillis() - savedAt > 7L * 24L * 60L * 60L * 1000L) return emptyList()
        val array = root.optJSONArray("items") ?: return emptyList()
        buildList {
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val title = item.optString("title")
                if (title.isBlank()) continue
                add(Film(title, item.optString("type"), item.optString("year", "—"),
                    Color(0xFF394052), item.optString("description"), item.optString("rating", "NR"),
                    item.optString("language"), item.optString("source"), item.optString("externalId"),
                    item.optString("posterUrl")))
            }
        }
    } catch (_: Exception) { emptyList() }
}

private fun saveHomeCatalogue(context: Context, category: String, films: List<Film>) {
    if (films.isEmpty()) return
    try {
        val items = org.json.JSONArray()
        films.forEach { film ->
            items.put(JSONObject().put("title", film.title).put("type", film.type).put("year", film.year)
                .put("description", film.description).put("rating", film.contentRating)
                .put("language", film.language).put("source", film.source).put("externalId", film.externalId)
                .put("posterUrl", film.posterUrl))
        }
        val root = JSONObject().put("savedAt", System.currentTimeMillis()).put("items", items)
        context.getSharedPreferences(HOME_CACHE_PREFS, Context.MODE_PRIVATE).edit()
            .putString("catalogue_$category", root.toString()).apply()
    } catch (_: Exception) { }
}

suspend fun loadManifestProviderMeta(film: Film): MediaMeta? = withContext(Dispatchers.IO) {
    val provider = ExtensionEngine.state().providers.firstOrNull {
        it.enabled && it.format == ExtensionEngine.Format.MANIFEST && it.name == film.source
    } ?: return@withContext null
    val mediaType = when {
        film.type.startsWith("ANIME", true) -> "anime"
        film.type.startsWith("SERIES", true) -> "series"
        else -> "movie"
    }
    runCatching {
        kotlinx.coroutines.withTimeout(8_000L) {
            ManifestAdapter(provider, mediaType).getMeta(film.externalId)
        }
    }.onFailure { error ->
        UniversalProviderEngine.record(provider.id, false, null,
            "Metadata integration failed: ${error.message ?: error.javaClass.simpleName}")
    }.getOrNull()
}

private suspend fun loadManifestProviderFilms(category: String, query: String? = null): List<Film> {
    val state = ExtensionEngine.state()
    if (state.safeMode) return emptyList()
    val mediaTypes = when (category) {
        "Anime" -> listOf("anime")
        "Series" -> listOf("series")
        "Cinema" -> listOf("movie", "series")
        else -> listOf("movie")
    }
    val providers = catalogEligibleManifestProviders(state.providers)
    return providers.flatMap { provider ->
        mediaTypes.flatMap { mediaType ->
            runCatching {
                kotlinx.coroutines.withTimeout(8_000L) {
                    val adapter = ManifestAdapter(provider, mediaType)
                    val items = if (query.isNullOrBlank()) {
                        adapter.getCatalog(mediaType, "", 0)
                    } else {
                        adapter.search(query.trim())
                    }
                    items.map { item ->
                        val normalizedType = when {
                            item.type.equals("series", true) || item.type.equals("tv", true) || mediaType == "series" -> "SERIES • STREMIO"
                            item.type.equals("anime", true) || mediaType == "anime" -> "ANIME • STREMIO"
                            else -> "MOVIE • STREMIO"
                        }
                        Film(
                            title = item.title,
                            type = normalizedType,
                            year = item.year?.toString() ?: "—",
                            tint = Color(0xFF354A5C),
                            description = "Catalogue information from ${provider.name}.",
                            contentRating = item.rating?.toString() ?: "NR",
                            source = provider.name,
                            externalId = item.id,
                            posterUrl = item.poster.orEmpty()
                        )
                    }
                }
            }.onFailure { error ->
                UniversalProviderEngine.record(provider.id, false, null,
                    "Catalog integration failed: ${error.message ?: error.javaClass.simpleName}")
            }.getOrDefault(emptyList())
        }
    }.distinctBy { it.title.lowercase().replace(Regex("[^a-z0-9]"), "") }.take(48)
}

suspend fun loadHomeCatalogue(context: Context, category: String): List<Film> = withContext(Dispatchers.IO) {
    val results = if (category == "Anime") {
        try {
            val payload = JSONObject().put("query",
                "query { Page(page:1, perPage:24) { media(type:ANIME, sort:TRENDING_DESC, isAdult:false) { id format episodes title { english romaji } seasonYear startDate { year } description coverImage { extraLarge large } genres averageScore } } }").toString()
            val root = JSONObject(requestApi("https://graphql.anilist.co", "POST", body = payload))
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
                    val animeFormat = item.optString("format").uppercase()
                    val animeType = if (animeFormat == "MOVIE") "ANIME • MOVIE" else "ANIME • SERIES"
                    add(Film(title, animeType, year, Color(0xFF354A5C),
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
        else kotlinx.coroutines.coroutineScope {
            val auth = mapOf("Authorization" to "Bearer $token")
            val endpoints = listOf("movie" to "https://api.themoviedb.org/3/trending/movie/week",
                "tv" to "https://api.themoviedb.org/3/trending/tv/week")
            val jobs = endpoints.map { (kind, endpoint) ->
                async(Dispatchers.IO) {
                    try {
                        val raw = try { requestApi(endpoint, headers = auth) }
                            catch (_: Exception) { requestApi("$endpoint?api_key=" + URLEncoder.encode(token, "UTF-8")) }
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
    val profile=context.getSharedPreferences("smflix_settings",Context.MODE_PRIVATE).getString("active_profile","Main Profile")?:"Main Profile"
    val restFilms=ExtensionRestRuntime.configs(context,profile).filter{it.enabled}.flatMap { cfg ->
        runCatching { ExtensionRestRuntime.getCatalog(context,cfg,profile=profile).map { item ->
            Film(item.title,item.type?.uppercase()?.let{if(it.contains("MOVIE")) "MOVIE • REST" else if(it.contains("ANIME")) "ANIME • REST" else "SERIES • REST"}?:"MOVIE • REST",
                item.year?.toString()?:"—",Color(0xFF354A5C),"",item.rating?.toString()?:"NR",source=cfg.name,
                externalId=item.id,posterUrl=item.poster.orEmpty())
        }}.getOrDefault(emptyList())
    }
    val manifestFilms = loadManifestProviderFilms(category)
    val unique = (results+restFilms+manifestFilms).distinctBy { it.title.lowercase().replace(Regex("[^a-z0-9]"), "") }.take(60)
    if (unique.isNotEmpty()) saveHomeCatalogue(context, category, unique)
    unique
}


suspend fun searchRestCatalogue(context: Context, query: String): List<Film> = withContext(Dispatchers.IO) {
    if(query.trim().length<2) return@withContext emptyList()
    val profile=context.getSharedPreferences("smflix_settings",Context.MODE_PRIVATE).getString("active_profile","Main Profile")?:"Main Profile"
    val restResults = ExtensionRestRuntime.configs(context,profile).filter{it.enabled}.flatMap { cfg ->
        runCatching { ExtensionRestRuntime.getCatalog(context,cfg,query,profile).map { item ->
            Film(item.title,item.type?.uppercase()?.let{if(it.contains("MOVIE")) "MOVIE • REST" else if(it.contains("ANIME")) "ANIME • REST" else "SERIES • REST"}?:"MOVIE • REST",
                item.year?.toString()?:"—",Color(0xFF354A5C),"",item.rating?.toString()?:"NR",source=cfg.name,
                externalId=item.id,posterUrl=item.poster.orEmpty())
        }}.getOrDefault(emptyList())
    }
    val manifestResults = listOf("Cinema", "Series", "Anime").flatMap { kind -> loadManifestProviderFilms(kind, query) }
    (restResults + manifestResults).distinctBy{it.title.lowercase().replace(Regex("[^a-z0-9]"),"")}.take(48)
}

private data class PosterCacheEntry(val value: String?, val savedAt: Long)
private object FilmPosterCache {
    private val values = java.util.concurrent.ConcurrentHashMap<String, PosterCacheEntry>()
    private val inFlight = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.CompletableDeferred<String?>>()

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
        val promise = kotlinx.coroutines.CompletableDeferred<String?>()
        val existing = inFlight.putIfAbsent(key, promise)
        if (existing != null) return existing.await()
        try {
            val value = loader()?.takeIf { it.startsWith("https://") }
            values[key] = PosterCacheEntry(value, System.currentTimeMillis())
            promise.complete(value)
            return value
        } catch (error: Exception) {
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

suspend fun resolveFilmPoster(context: Context, film: Film): String? {
    val supplied = film.posterUrl.trim().replaceFirst(Regex("^http://"), "https://")
    if (supplied.startsWith("https://")) return supplied
    val key = posterKey(film.title, film.type, film.year)
    return FilmPosterCache.getOrLoad(key) {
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
                    val response = try { requestApi(url, headers = mapOf("Authorization" to "Bearer $tmdbToken")) }
                        catch (_: Exception) { requestApi(url + "&api_key=" + URLEncoder.encode(tmdbToken, "UTF-8")) }
                    val results = JSONObject(response).optJSONArray("results") ?: org.json.JSONArray()
                    for (i in 0 until results.length()) {
                        val item = results.optJSONObject(i) ?: continue
                        val candidate = item.optString("title").ifBlank { item.optString("name") }
                        val candidateKey = candidate.lowercase().replace(Regex("[^a-z0-9]"), "")
                        val date = item.optString("release_date").ifBlank { item.optString("first_air_date") }
                        val yearMatch = film.year.length >= 4 && date.startsWith(film.year.take(4))
                        if (candidateKey == normalized || (candidateKey.length > 4 && normalized.length > 4 &&
                                (candidateKey.contains(normalized) || normalized.contains(candidateKey)) && (film.year == "—" || yearMatch))) {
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
                        val results = JSONObject(requestApi("https://www.omdbapi.com/?apikey=${URLEncoder.encode(keyValue, "UTF-8")}&s=$query"))
                            .optJSONArray("Search") ?: org.json.JSONArray()
                        for (i in 0 until minOf(results.length(), 10)) {
                            val item = results.optJSONObject(i) ?: continue
                            if (item.optString("Title").lowercase().replace(Regex("[^a-z0-9]"), "") == normalized) {
                                val poster = item.optString("Poster")
                                if (poster.startsWith("http")) { resolved = poster.replaceFirst(Regex("^http://"), "https://"); break }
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
                        val results = JSONObject(requestApi("https://api.mdblist.com/search/any?apikey=${URLEncoder.encode(keyValue, "UTF-8")}&query=$query&limit=10"))
                            .optJSONArray("search") ?: org.json.JSONArray()
                        for (i in 0 until minOf(results.length(), 10)) {
                            val item = results.optJSONObject(i) ?: continue
                            if (item.optString("title").lowercase().replace(Regex("[^a-z0-9]"), "") == normalized) {
                                val poster = item.optString("poster")
                                if (poster.startsWith("http")) { resolved = poster.replaceFirst(Regex("^http://"), "https://"); break }
                            }
                        }
                    }
                } catch (_: Exception) { }
            }

            if (resolved == null && film.type.startsWith("SERIES")) {
                try {
                    val query = URLEncoder.encode(title, "UTF-8")
                    val results = org.json.JSONArray(requestApi("https://api.tvmaze.com/search/shows?q=$query"))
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
                    val payload = JSONObject().put("query",
                        "query { Media(search:\"$safeTitle\", type:ANIME) { title { romaji english } coverImage { extraLarge large } } }").toString()
                    val results = JSONObject(requestApi("https://graphql.anilist.co", "POST", body = payload))
                        .optJSONObject("data")?.optJSONObject("Media")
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


suspend fun loadExploreCollection(context: Context, name: String, category: String): List<Film> = withContext(Dispatchers.IO) {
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
            val root = JSONObject(requestApi("https://graphql.anilist.co", "POST", body = JSONObject().put("query", query).toString()))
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
            val raw = try { requestApi(url, headers = mapOf("Authorization" to "Bearer $token")) }
                catch (_: Exception) { requestApi(url + (if (url.contains("?")) "&" else "?") + "api_key=" + URLEncoder.encode(token, "UTF-8")) }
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

private suspend fun searchMultiSource(context: Context, rawQuery: String): List<Film> = withContext(Dispatchers.IO) {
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
        val response = try { requestApi(url, headers = mapOf("Authorization" to "Bearer $tmdbCredential")) }
            catch (_: Exception) { requestApi(url + "&api_key=" + URLEncoder.encode(tmdbCredential, "UTF-8")) }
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
    for (provider in apiProviders.filter { ApiCredentialVault.enabled(context, it.id) }) {
        try {
            when (provider.id) {
                "tvmaze" -> {
                    val arr = org.json.JSONArray(requestApi("https://api.tvmaze.com/search/shows?q=$q"))
                    for (i in 0 until minOf(arr.length(), 20)) {
                        val show = arr.optJSONObject(i)?.optJSONObject("show") ?: continue
                        add(show.optString("name"), "SERIES • TVMAZE", show.optString("premiered"),
                            show.optString("summary"), show.optString("language"), "TVmaze", show.optString("id"), posterUrl = show.optJSONObject("image")?.optString("original").orEmpty().ifBlank { show.optJSONObject("image")?.optString("medium").orEmpty() })
                    }
                }
                "mdblist" -> {
                    val key = ApiCredentialVault.read(context, "mdblist").orEmpty()
                    if (key.isNotBlank()) {
                        val root = JSONObject(requestApi("https://api.mdblist.com/search/any?apikey=${URLEncoder.encode(key, "UTF-8")}&query=$q&limit=20"))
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
                        val root = JSONObject(requestApi("https://www.omdbapi.com/?apikey=${URLEncoder.encode(key, "UTF-8")}&s=$q"))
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
                    val root = JSONObject(requestApi("https://graphql.anilist.co", "POST", body = payload))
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
                    val root = JSONObject(requestKitsu("anime?filter%5Btext%5D=$q&page%5Blimit%5D=20"))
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

@Composable
fun ApiSearchPanel(query: String, searchType: String, searchYear: String, searchLanguage: String, fg: Color, openFilm: (Film) -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("smflix_settings", Context.MODE_PRIVATE) }
    val activeProfile = prefs.getString("active_profile", "Main Profile") ?: "Main Profile"
    var sourceResults by remember { mutableStateOf<List<Film>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf("") }
    LaunchedEffect(query, activeProfile) {
        if (query.isBlank()) {
            sourceResults = emptyList()
            loading = false
            return@LaunchedEffect
        }
        loading = true
        errorMessage = ""
        delay(400)
        try {
            sourceResults = searchMultiSource(context, query)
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
internal fun catalogEligibleManifestProviders(
    providers: List<ExtensionEngine.Provider>
): List<ExtensionEngine.Provider> = providers
    .filter {
        it.enabled && it.format == ExtensionEngine.Format.MANIFEST &&
            ExtensionEngine.Category.CATALOGS in it.categories
    }
    .sortedBy { it.priority }

internal fun resolveEpisodeAwareLookupId(film: Film, resolvedId: String = film.externalId.trim()): String {
    val providerId = if (film.source.equals("AniList", true) &&
        resolvedId == film.externalId.trim() && resolvedId.toLongOrNull() != null
    ) "anilist:$resolvedId" else resolvedId
    val season = film.seasonNumber
    val episode = film.episodeNumber
    if (season == null || episode == null || season < 0 || episode < 1) return providerId
    val suffix = ":$season:$episode"
    return if (providerId.endsWith(suffix)) providerId else providerId + suffix
}


/** Resolve secondary Stremio-compatible IDs for anime when AniList IDs are unsupported. */
internal suspend fun resolvePlaybackExternalLookupIds(context: Context, film: Film): List<String> =
    withContext(Dispatchers.IO) {
        val values = linkedSetOf<String>()
        val primary = resolveExternalStreamLookupId(context, film)
        if (primary.isNotBlank()) values += primary
        val alreadyExternal = primary.startsWith("tt", true) ||
            primary.startsWith("tmdb:", true) || (!primary.startsWith("anilist:", true) && primary.toLongOrNull() == null)
        if (!alreadyExternal && film.title.isNotBlank()) {
            val token = ApiCredentialVault.read(context, "tmdb").orEmpty()
                .ifBlank { ApiCredentialVault.read(context, "tmdb_v4").orEmpty() }
                .ifBlank { ApiCredentialVault.read(context, "tmdb_v3").orEmpty() }
            if (token.isNotBlank()) runCatching {
                val kind = if (isEpisodicFilm(film)) "tv" else "movie"
                val query = URLEncoder.encode(film.title, "UTF-8")
                val year = film.year.toIntOrNull()
                val yearParam = year?.let {
                    if (kind == "tv") "&first_air_date_year=$it" else "&year=$it"
                }.orEmpty()
                val searchUrl = "https://api.themoviedb.org/3/search/$kind?query=$query$yearParam"
                val searchJson = try {
                    JSONObject(requestApi(searchUrl, headers = mapOf("Authorization" to "Bearer $token")))
                } catch (_: Exception) {
                    JSONObject(requestApi("$searchUrl&api_key=${URLEncoder.encode(token, "UTF-8")}"))
                }
                val results = searchJson.optJSONArray("results")
                val tmdbId = results?.optJSONObject(0)?.optLong("id", 0L)?.takeIf { it > 0L }
                if (tmdbId != null) {
                    val externalUrl = "https://api.themoviedb.org/3/$kind/$tmdbId/external_ids"
                    val externalJson = try {
                        JSONObject(requestApi(externalUrl, headers = mapOf("Authorization" to "Bearer $token")))
                    } catch (_: Exception) {
                        JSONObject(requestApi("$externalUrl?api_key=${URLEncoder.encode(token, "UTF-8")}"))
                    }
                    externalJson.optString("imdb_id").takeIf { it.startsWith("tt") }?.let { values += resolveEpisodeAwareLookupId(film, it) }
                    values += resolveEpisodeAwareLookupId(film, "tmdb:$tmdbId")
                }
            }
        }
        values.toList()
    }

internal suspend fun resolveExternalStreamLookupId(context: Context, film: Film): String = withContext(Dispatchers.IO) {
    val fallback = film.externalId.trim()
    if (!film.source.equals("TMDB", true) || fallback.toLongOrNull() == null) {
        return@withContext resolveEpisodeAwareLookupId(film, fallback)
    }
    val token = ApiCredentialVault.read(context, "tmdb").orEmpty()
        .ifBlank { ApiCredentialVault.read(context, "tmdb_v4").orEmpty() }
        .ifBlank { ApiCredentialVault.read(context, "tmdb_v3").orEmpty() }
    if (token.isBlank()) return@withContext resolveEpisodeAwareLookupId(film, fallback)
    val kind = if (isEpisodicFilm(film)) "tv" else "movie"
    runCatching {
        val endpoint = "https://api.themoviedb.org/3/" + kind + "/" + fallback + "/external_ids"
        val json = try {
            JSONObject(requestApi(endpoint, headers = mapOf("Authorization" to "Bearer " + token)))
        } catch (_: Exception) {
            JSONObject(requestApi(endpoint + "?api_key=" + URLEncoder.encode(token, "UTF-8")))
        }
        resolveEpisodeAwareLookupId(film, json.optString("imdb_id").takeIf { it.isNotBlank() } ?: fallback)
    }.getOrDefault(resolveEpisodeAwareLookupId(film, fallback))
}
