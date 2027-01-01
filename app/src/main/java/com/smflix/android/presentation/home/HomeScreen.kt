package com.smflix.android.presentation.home

import com.smflix.android.domain.usecase.ContentRatingPolicy

import com.smflix.android.presentation.search.ApiSearchPanel
import com.smflix.android.presentation.settings.SettingsHubScreen

import com.smflix.android.core.common.TitleNormalizer
import com.smflix.android.core.storage.AppSettingsStore
import com.smflix.android.core.storage.ProfileLibraryStore
import com.smflix.android.core.storage.RecentSearchStore

import com.smflix.android.data.datasource.FilmDetailDataSource
import com.smflix.android.data.model.FilmDetailData

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import coil.compose.AsyncImage
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay


import com.smflix.android.*

private fun ratingAllowed(rating: String, maximum: String): Boolean =
    ContentRatingPolicy.isAllowed(rating, maximum)

@Composable
fun HomeScreen(fg: Color, category: String, setCategory: (String) -> Unit, homeMode: String, setHomeMode: (String) -> Unit, query: String, setQuery: (String) -> Unit,
                       hero: Int, setHero: (Int) -> Unit, openFilm: (Film) -> Unit, openCollection: (String) -> Unit,
                       toggleSave: (Film) -> Unit, saved: List<Film>, recentSearches: List<String>, onSearchSubmit: (String) -> Unit, clearRecentSearches: () -> Unit, watchedTitles: Set<String>, hideWatched: Boolean) {
    val categories = listOf("Cinema", "Anime")
    var searchType by remember { mutableStateOf("All") }
    var searchYear by remember { mutableStateOf("All years") }
    var searchLanguage by remember { mutableStateOf("All languages") }
    val context = LocalContext.current
    val settings = context.getSharedPreferences("smflix_settings", android.content.Context.MODE_PRIVATE)
    val activeProfileForSearch = settings.getString("active_profile","Main Profile") ?: "Main Profile"
    var remoteCatalogue by remember(category) { mutableStateOf(readCachedHomeCatalogue(context, category).takeIf { it.isNotEmpty() }) }
    LaunchedEffect(category, activeProfileForSearch) {
        val fresh = loadHomeCatalogue(context, category)
        if (fresh.isNotEmpty()) remoteCatalogue = fresh
    }
    var restSearchResults by remember { mutableStateOf(emptyList<Film>()) }
    LaunchedEffect(query, activeProfileForSearch) {
        restSearchResults = emptyList()
        if(query.trim().length>=2) {
            delay(350)
            restSearchResults = searchRestCatalogue(context,query)
        }
    }
    val catalogue = (remoteCatalogue.orEmpty()+restSearchResults).distinctBy{it.title.lowercase().replace(Regex("[^a-z0-9]"),"")}
    val ratingEnabled = settings.getBoolean("rating_filter_enabled", false)
    val ratingMaximum = settings.getString("maximum_content_rating", "PG-13") ?: "PG-13"
    val recommendationsEnabled = settings.getBoolean("personal_recommendations", true)
    val useWatchlistSignals = settings.getBoolean("watchlist_recommendations", true)
    val visibleFilms = catalogue.filter { (!hideWatched || watchedTitles.none { watchedTitle -> TitleNormalizer.normalizedKey(watchedTitle) == TitleNormalizer.normalizedKey(it.title) }) && (!ratingEnabled || ratingAllowed(it.contentRating, ratingMaximum)) }
    val recommendations = if (recommendationsEnabled) RecommendationEngine.recommend(
        catalogue = visibleFilms,
        signalCatalogue = catalogue,
        watchlist = saved,
        watchedTitles = watchedTitles,
        recentSearches = recentSearches,
        useWatchlistSignals = useWatchlistSignals
    ) else emptyList()
    val base = when (category) {
        "Anime" -> catalogue.filter { it.type.startsWith("ANIME") }
        else -> visibleFilms.filter { !it.type.startsWith("ANIME") }
    }
    val sectionFilms = base
    val searchMatches = if (query.isBlank()) base else visibleFilms.filter {
        it.title.contains(query, true) || it.type.contains(query, true) || it.year.contains(query)
    }
    val filtered = searchMatches.filter { film ->
        val typeMatches = searchType == "All" ||
            (searchType == "Movies" && film.type.startsWith("MOVIE")) ||
            (searchType == "Series" && film.type.startsWith("SERIES")) ||
            (searchType == "Anime" && film.type.startsWith("ANIME"))
        val yearMatches = searchYear == "All years" || film.year == searchYear
        val languageMatches = when (searchLanguage) {
            "English" -> film.language.equals("en", true) || film.language.equals("English", true)
            "Japanese" -> film.language.equals("ja", true) || film.language.equals("Japanese", true)
            "Korean" -> film.language.equals("ko", true) || film.language.equals("Korean", true)
            "Other" -> film.language.isNotBlank() && film.language.lowercase() !in listOf("en", "english", "ja", "japanese", "ko", "korean")
            else -> true
        }
        typeMatches && yearMatches && languageMatches
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
        item {
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(28.dp).clip(RoundedCornerShape(9.dp)).background(Brush.linearGradient(listOf(Burgundy, Rose))), contentAlignment = Alignment.Center) {
                            Text("S", color = Color.White, fontWeight = FontWeight.Black)
                        }
                        Spacer(Modifier.width(9.dp))
                        Text("SMflix", color = fg, fontSize = 27.sp, fontWeight = FontWeight.Black)
                    }
                    Text("YOUR CINEMATIC UNIVERSE", color = Muted, fontSize = 8.sp, letterSpacing = 2.sp)
                }
                Icon(Icons.Default.Person, "Profile", tint = Rose, modifier = Modifier.size(25.dp))
            }
        }
        item {
            Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp).clip(RoundedCornerShape(18.dp)).background(Panel).padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Search, null, tint = Muted)
                Spacer(Modifier.width(10.dp))
                BasicTextField(query, setQuery, Modifier.weight(1f), singleLine = true, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { onSearchSubmit(query) }), textStyle = androidx.compose.ui.text.TextStyle(color = fg, fontSize = 14.sp),
                    decorationBox = { inner -> if (query.isEmpty()) Text("Search movies, series, anime…", color = Muted, fontSize = 14.sp); inner() })
                if (query.isNotEmpty()) Icon(Icons.Default.Close, "Clear", tint = Muted, modifier = Modifier.clickable { setQuery("") })
                Icon(Icons.Default.Search, "Save search", tint = Rose, modifier = Modifier.padding(start = 10.dp).clickable { onSearchSubmit(query) })
            }
        }
        if (query.isBlank() && recentSearches.isNotEmpty()) {
            item {
                Column(Modifier.fillMaxWidth().padding(top = 12.dp)) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("RECENT SEARCHES", color = Muted, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.4.sp)
                        Text("CLEAR", color = Rose, fontSize = 9.sp, fontWeight = FontWeight.Bold, modifier = Modifier.clickable { clearRecentSearches() })
                    }
                    LazyRow(contentPadding = PaddingValues(horizontal = 18.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                        items(recentSearches, key = { it }) { term ->
                            Row(Modifier.clip(CircleShape).background(Panel).clickable { setQuery(term) }.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.History, null, tint = Muted, modifier = Modifier.size(13.dp))
                                Text("  $term", color = fg, fontSize = 11.sp)
                            }
                        }
                    }
                }
            }
        }
        if (query.isNotBlank()) {
            item {
                Column(Modifier.fillMaxWidth().padding(top = 12.dp)) {
                    Text("TYPE", color = Muted, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.4.sp,
                        modifier = Modifier.padding(start = 20.dp, bottom = 8.dp))
                    LazyRow(contentPadding = PaddingValues(horizontal = 18.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(listOf("All", "Movies", "Series", "Anime"), key = { it }) { type ->
                            Box(Modifier.clip(CircleShape).background(if (searchType == type) Rose else Panel)
                                .clickable { searchType = type }.padding(horizontal = 14.dp, vertical = 8.dp)) {
                                Text(type, color = if (searchType == type) Ink else fg, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                    Text("YEAR", color = Muted, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.4.sp,
                        modifier = Modifier.padding(start = 20.dp, top = 12.dp, bottom = 8.dp))
                    LazyRow(contentPadding = PaddingValues(horizontal = 18.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(listOf("All years") + (2026 downTo 1980).map { it.toString() }, key = { it }) { year ->
                            Box(Modifier.clip(CircleShape).background(if (searchYear == year) Rose else Panel)
                                .clickable { searchYear = year }.padding(horizontal = 13.dp, vertical = 8.dp)) {
                                Text(year, color = if (searchYear == year) Ink else fg, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                    Text("LANGUAGE", color = Muted, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.4.sp,
                        modifier = Modifier.padding(start = 20.dp, top = 12.dp, bottom = 8.dp))
                    LazyRow(contentPadding = PaddingValues(horizontal = 18.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(listOf("All languages", "English", "Japanese", "Korean", "Other"), key = { it }) { language ->
                            Box(Modifier.clip(CircleShape).background(if (searchLanguage == language) Rose else Panel)
                                .clickable { searchLanguage = language }.padding(horizontal = 13.dp, vertical = 8.dp)) {
                                Text(language, color = if (searchLanguage == language) Ink else fg, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
        }
        item {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 18.dp),
                horizontalArrangement = Arrangement.spacedBy(9.dp),
                modifier = Modifier.padding(vertical = 17.dp)
            ) {
                items(categories, key = { it }) { c ->
                    Box(Modifier.clip(CircleShape).background(if (c == category) Rose else Panel).clickable { setCategory(c) }.padding(horizontal = 16.dp, vertical = 9.dp)) {
                        Text(c, color = if (c == category) Ink else fg, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
        if (remoteCatalogue == null && query.isBlank()) item { EmptyState("Loading catalogue", "Fetching real titles and posters from connected sources…", fg) }
        if (remoteCatalogue != null && catalogue.isEmpty() && query.isBlank()) item { EmptyState("Catalogue unavailable", if (category == "Anime") "AniList could not be reached. Check your internet connection." else "Connect and save a TMDB credential in Extensions & APIs to load real movie and series posters.", fg) }
        if (homeMode == "Discover" && query.isBlank() && sectionFilms.isNotEmpty()) item { HeroBanner(sectionFilms, hero, setHero) { sectionFilms.getOrNull(hero % sectionFilms.size)?.let(openFilm) } }
        item {
            Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp).clip(CircleShape).background(Panel).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf("Discover", "Explore").forEach { mode ->
                    Box(Modifier.weight(1f).clip(CircleShape).background(if (homeMode == mode) Rose else Color.Transparent)
                        .clickable { setHomeMode(mode) }.padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
                        Text(mode, color = if (homeMode == mode) Ink else Muted, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
        if (homeMode == "Explore") {
            item { SectionHeader("Smart Collections", "CURATED", fg) }
            item { ExplorePosterStrip(listOf("4K Ultra HD", "Dual Audio", "Top Rated 9+", "Weekend Binge"), catalogue, fg, openCollection) }
            item { SectionHeader("Genres", "BROWSE", fg) }
            item { ExplorePosterStrip(listOf("Action", "Adventure", "Comedy", "Drama", "Fantasy", "Sci-Fi", "Thriller", "Romance"), catalogue, fg, openCollection) }
            item { SectionHeader("Years", "BROWSE", fg) }
            item { ExplorePosterStrip((2026 downTo 1980).map { if (category == "Anime") "$it Anime" else it.toString() }, catalogue, fg, openCollection) }
            item { SectionHeader("Universes", "COLLECTIONS", fg) }
            items(universes, key = { it }) { name -> ExploreUniverseTile(name, catalogue, fg) { openCollection(name) } }
            item { SectionHeader("All Titles", "BROWSE", fg) }
            if (filtered.isEmpty()) item { EmptyState("No titles found", "Try another title, genre or year.", fg) }
            else item { FilmRow(filtered, fg, openFilm, toggleSave, saved) }
        } else {
            if (query.isBlank()) {
                if (filtered.isEmpty()) item { EmptyState("No titles found", "Try another title, genre or year.", fg) }
                if (sectionFilms.isNotEmpty()) {
                    item { SectionHeader("Trending Now", "EXPLORE", fg) }
                    item { FilmRow(sectionFilms, fg, openFilm, toggleSave, saved) }
                    item { SectionHeader("Fresh Releases", "SEE ALL", fg) }
                    item { FilmRow(sectionFilms.sortedByDescending { it.year.toIntOrNull() ?: 0 }, fg, openFilm, toggleSave, saved) }
                } else {
                    item { EmptyState("No titles found", "Try another section or search.", fg) }
                }
            } else {
                item { ApiSearchPanel(query, searchType, searchYear, searchLanguage, fg, openFilm) }
            }
        }
    }
}



@Composable
internal fun SectionHeader(title: String, action: String, fg: Color) {
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 23.dp, bottom = 12.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(title, color = fg, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        Text(action, color = Rose, fontSize = 9.sp, letterSpacing = 1.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun FilmRow(list: List<Film>, fg: Color, open: (Film) -> Unit, save: (Film) -> Unit, saved: List<Film>) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 18.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        items(list, key = { it.title }) { film ->
            Column(Modifier.width(126.dp)) {
                Box(Modifier.fillMaxWidth().height(174.dp).clip(RoundedCornerShape(15.dp)).background(Brush.linearGradient(listOf(film.tint, Panel))).clickable { open(film) }) {
                    FilmArtwork(film, Modifier.fillMaxSize(), 15)
                    Box(Modifier.align(Alignment.BottomStart).padding(8.dp).clip(RoundedCornerShape(5.dp)).background(Color.Black.copy(.55f)).padding(horizontal = 6.dp, vertical = 4.dp)) { Text(film.year, color = Color.White, fontSize = 9.sp) }
                    Box(Modifier.align(Alignment.TopEnd).padding(7.dp).size(25.dp).clip(CircleShape).background(Color.Black.copy(.65f)).clickable { save(film) }, contentAlignment = Alignment.Center) {
                        Icon(if (saved.contains(film)) Icons.Default.Bookmark else Icons.Default.Add, null, tint = if (saved.contains(film)) Rose else Color.White, modifier = Modifier.size(15.dp))
                    }
                }
                Text(film.title, color = fg, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, modifier = Modifier.padding(top = 7.dp))
                Text(film.type, color = Muted, fontSize = 8.sp, maxLines = 1)
            }
        }
    }
}

@Composable
private fun FolderRow(title: String, subtitle: String, fg: Color, click: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 5.dp).clip(RoundedCornerShape(15.dp)).background(Panel).clickable { click() }.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Default.Folder, null, tint = Rose, modifier = Modifier.size(26.dp))
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(title, color = fg, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            Text(subtitle, color = Muted, fontSize = 10.sp)
        }
        Icon(Icons.Default.ChevronRight, null, tint = Muted)
    }
}
@Composable
private fun FolderTile(title: String, subtitle: String, fg: Color, click: () -> Unit) {
    Column(Modifier.width(132.dp).clip(RoundedCornerShape(15.dp)).background(Panel).clickable { click() }.padding(13.dp)) {
        Icon(Icons.Default.Folder, null, tint = Rose)
        Text(title, color = fg, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp))
        Text(subtitle, color = Muted, fontSize = 9.sp)
    }
}
