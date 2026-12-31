package com.smflix.android.presentation.search

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smflix.android.Film
import com.smflix.android.FilmArtwork
import com.smflix.android.Muted
import com.smflix.android.Panel
import com.smflix.android.Rose
import com.smflix.android.data.repository.CatalogRepositoryImpl
import com.smflix.android.data.repository.toFilm
import kotlinx.coroutines.delay

@Composable
fun ApiSearchPanel(query: String, searchType: String, searchYear: String, searchLanguage: String, fg: Color, openFilm: (Film) -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val repository = remember(context) { CatalogRepositoryImpl(context) }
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
