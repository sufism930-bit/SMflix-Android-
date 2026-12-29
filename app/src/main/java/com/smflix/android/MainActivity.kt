package com.smflix.android

import android.os.Bundle
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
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

val Ink = Color(0xFF050507)
val Panel = Color(0xFF151419)
val Muted = Color(0xFF9B969F)
val Rose = Color(0xFFF2A7B8)
val Burgundy = Color(0xFF7C1D34)

data class Film(val title: String, val type: String, val year: String, val tint: Color, val description: String, val contentRating: String = "NR", val language: String = "", val source: String = "", val externalId: String = "", val posterUrl: String = "")
private val films = listOf(
    Film("The Last Horizon", "MOVIE • SCI-FI", "2026", Color(0xFF4B365F), "A journey beyond everything.", "PG-13"),
    Film("Crimson Protocol", "SERIES • THRILLER", "2025", Color(0xFF702D42), "Every secret has a cost.", "16+"),
    Film("Neon Ronin", "ANIME • ACTION", "2026", Color(0xFF254A59), "A new legend rises in a neon city.", "PG-13"),
    Film("Echoes of Earth", "SERIES • DRAMA", "2024", Color(0xFF59604B), "The past is closer than it seems.", "PG"),
    Film("Beyond the Rift", "MOVIE • ADVENTURE", "2025", Color(0xFF46516D), "One world. A thousand possibilities.", "PG"),
    Film("Skybound Academy", "ANIME • FANTASY", "2025", Color(0xFF385B65), "A school above the clouds.", "PG")
)
private val universes = listOf("Marvel / MCU", "DC Universe", "Star Wars", "Harry Potter", "MonsterVerse", "Dragon Ball", "Naruto", "One Piece", "Demon Slayer")

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = android.graphics.Color.rgb(5, 5, 7)
        window.navigationBarColor = android.graphics.Color.rgb(5, 5, 7)
        val appVersion = packageManager.getPackageInfo(packageName, 0).versionName ?: "Unknown"
        setContent { SMflixApp(appVersion) }
    }
}

@Composable
private fun SMflixApp(appVersion: String) {
    val appContext = LocalContext.current
    val settingsPrefs = remember(appContext) { appContext.getSharedPreferences("smflix_settings", android.content.Context.MODE_PRIVATE) }
    val systemDensity = androidx.compose.ui.platform.LocalDensity.current
    val fontScale = when (settingsPrefs.getString("accessibility_font_scale", "1.0×")) {
        "0.9×" -> 0.9f
        "1.05×" -> 1.05f
        "1.1×" -> 1.1f
        "1.15×" -> 1.15f
        else -> 1.0f
    }
    val reduceMotion = settingsPrefs.getBoolean("reduce_animations", false)
    val highContrast = settingsPrefs.getString("accessibility_contrast", "Standard") == "High contrast"
    var tab by remember { mutableStateOf("Home") }
    var category by remember { mutableStateOf("Cinema") }
    var homeMode by remember { mutableStateOf("Discover") }
    var selected by remember { mutableStateOf<Film?>(null) }
    var collection by remember { mutableStateOf<String?>(null) }
    var activeProfile by remember(settingsPrefs) { mutableStateOf(settingsPrefs.getString("active_profile", "Main Profile") ?: "Main Profile") }
    fun profileKey(base: String) = base + "_" + activeProfile.trim().lowercase().replace(Regex("[^a-z0-9]+"), "_")
    var query by remember { mutableStateOf("") }
    val recentSearches = remember(settingsPrefs, activeProfile) {
        mutableStateListOf<String>().apply {
            val key = profileKey("recent_searches")
            val legacy = if (activeProfile == "Main Profile") settingsPrefs.getString("recent_searches", "") else ""
            val stored = settingsPrefs.getString(key, legacy ?: "") ?: ""
            addAll(stored.split("\n").filter { it.isNotBlank() }.take(8))
            if (activeProfile == "Main Profile" && !settingsPrefs.contains(key) && stored.isNotBlank()) settingsPrefs.edit().putString(key, stored).apply()
        }
    }
    val recordSearch: (String) -> Unit = { raw ->
        val term = raw.trim()
        if (term.isNotEmpty()) {
            recentSearches.removeAll { it.equals(term, ignoreCase = true) }
            recentSearches.add(0, term)
            while (recentSearches.size > 8) recentSearches.removeAt(recentSearches.lastIndex)
            settingsPrefs.edit().putString(profileKey("recent_searches"), recentSearches.joinToString("\n")).apply()
        }
    }
    val clearRecentSearches: () -> Unit = {
        recentSearches.clear()
        settingsPrefs.edit().remove(profileKey("recent_searches")).apply()
    }
    var dark by remember(settingsPrefs) { mutableStateOf(settingsPrefs.getBoolean("dark_appearance", true)) }
    var autoplay by remember(settingsPrefs) { mutableStateOf(settingsPrefs.getBoolean("hero_autoplay", true)) }
    var hapticIntensity by remember(settingsPrefs) { mutableStateOf(settingsPrefs.getString("haptic_intensity", "Strong") ?: "Strong") }
    var refresh by remember(settingsPrefs) { mutableStateOf(settingsPrefs.getString("refresh_rate", "Auto") ?: "Auto") }
    var logo by remember(settingsPrefs) { mutableStateOf(settingsPrefs.getString("logo_theme", "Burgundy") ?: "Burgundy") }
    var hero by remember { mutableIntStateOf(0) }
    val saved = remember(settingsPrefs, activeProfile) {
        mutableStateListOf<Film>().apply {
            val key = profileKey("watchlist_titles")
            val legacy = if (activeProfile == "Main Profile") settingsPrefs.getStringSet("watchlist_titles", null) else null
            val titles = settingsPrefs.getStringSet(key, legacy) ?: if (activeProfile == "Main Profile") setOf(films[1].title, films[2].title) else emptySet()
            addAll(films.filter { it.title in titles })
            if (!settingsPrefs.contains(key)) settingsPrefs.edit().putStringSet(key, titles).apply()
        }
    }
    val watched = remember(settingsPrefs, activeProfile) {
        mutableStateListOf<String>().apply { addAll(settingsPrefs.getStringSet(profileKey("watched_titles"), emptySet()) ?: emptySet()) }
    }
    val hideWatched = settingsPrefs.getBoolean(profileKey("hide_watched_content"), settingsPrefs.getBoolean("hide_watched_content", false))
    fun watchedEntry(film: Film): String? {
        val key = normalizedTitleKey(film.title)
        return watched.firstOrNull { normalizedTitleKey(it) == key }
    }
    val markWatched: (Film) -> Unit = { film ->
        val existing = watchedEntry(film)
        if (existing != null) watched.remove(existing) else watched.add(film.title)
        settingsPrefs.edit().putStringSet(profileKey("watched_titles"), watched.toSet()).apply()
    }
    val toggleSaved: (Film) -> Unit = { film ->
        if (saved.contains(film)) saved.remove(film) else saved.add(film)
        settingsPrefs.edit().putStringSet(profileKey("watchlist_titles"), saved.map { it.title }.toSet()).apply()
    }
    val removeSaved: (Film) -> Unit = { film ->
        saved.remove(film)
        settingsPrefs.edit().putStringSet(profileKey("watchlist_titles"), saved.map { it.title }.toSet()).apply()
    }
    val bg = if (highContrast) { if (dark) Color.Black else Color.White } else if (dark) Ink else Color(0xFFF4F1F3)
    val fg = if (highContrast) { if (dark) Color.White else Color.Black } else if (dark) Color.White else Color(0xFF171318)

    BackHandler(selected != null || collection != null || tab != "Home" || category != "Cinema") {
        when {
            selected != null -> selected = null
            collection != null -> collection = null
            tab != "Home" -> tab = "Home"
            else -> category = "Cinema"
        }
    }
    LaunchedEffect(autoplay, hero, tab, selected, collection) {
        if (autoplay && tab == "Home" && selected == null && collection == null) {
            delay(5000)
            hero = (hero + 1) % 3
        }
    }
    androidx.compose.runtime.CompositionLocalProvider(
        androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(systemDensity.density, systemDensity.fontScale * fontScale)
    ) {
    MaterialTheme(colorScheme = darkColorScheme(background = bg, surface = Panel, primary = Rose, onBackground = fg, onSurface = fg)) {
        Surface(Modifier.fillMaxSize(), color = bg) {
            Box(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxWidth().height(280.dp).background(Brush.verticalGradient(listOf(Burgundy.copy(alpha = .2f), bg))))
                Column(Modifier.fillMaxSize()) {
                    AnimatedContent(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        targetState = Triple(tab, selected, collection),
                        transitionSpec = {
                            if (reduceMotion) fadeIn(tween(1)) togetherWith fadeOut(tween(1))
                            else (slideInHorizontally(tween(250)) { it / 6 } + fadeIn(tween(200))) togetherWith
                                (slideOutHorizontally(tween(170)) { -it / 7 } + fadeOut(tween(150)))
                        }, label = "screen"
                    ) { dest ->
                        when {
                            dest.second != null -> DetailScreen(dest.second!!, fg, saved.contains(dest.second!!), watchedEntry(dest.second!!) != null, { selected = null }, { markWatched(dest.second!!) }) {
                                toggleSaved(dest.second!!)
                            }
                            dest.third != null -> CollectionScreen(dest.third!!, category, fg, { collection = null }) { selected = it }
                            dest.first == "Watchlist" -> WatchlistScreen(fg, saved.toList(), { selected = it }, removeSaved)
                            dest.first == "Settings" -> SettingsHubScreen(fg, dark, { value -> dark = value; settingsPrefs.edit().putBoolean("dark_appearance", value).apply() }, autoplay, { value -> autoplay = value; settingsPrefs.edit().putBoolean("hero_autoplay", value).apply() }, hapticIntensity, { value -> hapticIntensity = value; settingsPrefs.edit().putString("haptic_intensity", value).apply() }, refresh, { value -> refresh = value; settingsPrefs.edit().putString("refresh_rate", value).apply() }, logo, { value -> logo = value; settingsPrefs.edit().putString("logo_theme", value).apply() }, appVersion, activeProfile, { activeProfile = it; settingsPrefs.edit().putString("active_profile", it).apply() })
                            else -> HomeScreen(fg, category, { category = it }, homeMode, { homeMode = it }, query, { query = it }, hero, { hero = it },
                                { selected = it }, { collection = it }, toggleSaved, saved.toList(), recentSearches.toList(), recordSearch, clearRecentSearches, watched.toSet(), hideWatched)
                        }
                    }
                    if (selected == null && collection == null) BottomNavigation(tab, fg) { tab = it; category = "Cinema" }
                }
            }
        }
    }
    }
}

private fun ratingAllowed(rating: String, maximum: String): Boolean {
    val levels = listOf("G", "PG", "PG-13", "16+", "18+")
    val ratingIndex = levels.indexOf(rating)
    val maximumIndex = levels.indexOf(maximum)
    return ratingIndex >= 0 && maximumIndex >= 0 && ratingIndex <= maximumIndex
}

@Composable
private fun HomeScreen(fg: Color, category: String, setCategory: (String) -> Unit, homeMode: String, setHomeMode: (String) -> Unit, query: String, setQuery: (String) -> Unit,
                       hero: Int, setHero: (Int) -> Unit, openFilm: (Film) -> Unit, openCollection: (String) -> Unit,
                       toggleSave: (Film) -> Unit, saved: List<Film>, recentSearches: List<String>, onSearchSubmit: (String) -> Unit, clearRecentSearches: () -> Unit, watchedTitles: Set<String>, hideWatched: Boolean) {
    val categories = listOf("Cinema", "Anime")
    var searchType by remember { mutableStateOf("All") }
    var searchYear by remember { mutableStateOf("All years") }
    var searchLanguage by remember { mutableStateOf("All languages") }
    val context = LocalContext.current
    val settings = context.getSharedPreferences("smflix_settings", android.content.Context.MODE_PRIVATE)
    var remoteCatalogue by remember(category) { mutableStateOf(readCachedHomeCatalogue(context, category).takeIf { it.isNotEmpty() }) }
    LaunchedEffect(category) {
        val fresh = loadHomeCatalogue(context, category)
        if (fresh.isNotEmpty()) remoteCatalogue = fresh
    }
    val catalogue = remoteCatalogue.orEmpty()
    val ratingEnabled = settings.getBoolean("rating_filter_enabled", false)
    val ratingMaximum = settings.getString("maximum_content_rating", "PG-13") ?: "PG-13"
    val recommendationsEnabled = settings.getBoolean("personal_recommendations", true)
    val useWatchlistSignals = settings.getBoolean("watchlist_recommendations", true)
    val visibleFilms = catalogue.filter { (!hideWatched || watchedTitles.none { watchedTitle -> normalizedTitleKey(watchedTitle) == normalizedTitleKey(it.title) }) && (!ratingEnabled || ratingAllowed(it.contentRating, ratingMaximum)) }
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
private fun HeroBanner(items: List<Film>, index: Int, setIndex: (Int) -> Unit, onPlay: () -> Unit) {
    if (items.isEmpty()) return
    val film = items[index % items.size]
    Box(Modifier.fillMaxWidth().padding(horizontal = 18.dp).height(330.dp).clip(RoundedCornerShape(24.dp))
        .background(Brush.linearGradient(listOf(film.tint, Panel, Ink)))) {
        FilmArtwork(film, Modifier.fillMaxSize(), 24)
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Black.copy(.08f), Color.Transparent, Ink.copy(.96f)))))
        Column(Modifier.align(Alignment.BottomStart).padding(20.dp)) {
            Text(film.type, color = Rose, fontSize = 9.sp, letterSpacing = 2.sp, fontWeight = FontWeight.Bold)
            Text(film.title, color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2)
            Text("${film.year} • Discover your next title", color = Color.White.copy(.72f), fontSize = 11.sp)
            Row(Modifier.padding(top = 13.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.clip(CircleShape).background(Rose).clickable { onPlay() }.padding(horizontal = 17.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.PlayArrow, null, tint = Ink)
                    Text("  Explore title", color = Ink, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                }
                Spacer(Modifier.width(10.dp))
                Icon(Icons.Default.SkipNext, "Next feature", tint = Color.White, modifier = Modifier.clip(CircleShape).background(Color.White.copy(.13f)).clickable { setIndex((index + 1) % items.size) }.padding(10.dp))
            }
            Row(Modifier.padding(top = 15.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                repeat(items.size.coerceAtMost(6)) { i -> Box(Modifier.width(if (i == index % items.size) 27.dp else 6.dp).height(5.dp).clip(CircleShape).background(if (i == index % items.size) Rose else Color.White.copy(.35f)).clickable { setIndex(i) }) }
            }
        }
    }
}

@Composable
private fun SectionHeader(title: String, action: String, fg: Color) {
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

@Composable
private fun ExplorePosterStrip(names: List<String>, catalogue: List<Film>, fg: Color, open: (String) -> Unit) {
    LazyRow(contentPadding = PaddingValues(horizontal = 18.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        items(names, key = { it }) { name ->
            val year = Regex("(19|20)\\d{2}").find(name)?.value
            val preview = when {
                year != null -> catalogue.firstOrNull { it.year == year }
                name in listOf("Action", "Adventure", "Comedy", "Drama", "Fantasy", "Sci-Fi", "Thriller", "Romance") ->
                    catalogue.firstOrNull { it.title.contains(name, true) || it.description.contains(name, true) }
                else -> null
            }
            Column(Modifier.width(112.dp).clickable { open(name) }) {
                Box(Modifier.fillMaxWidth().height(142.dp).clip(RoundedCornerShape(13.dp)).background(Panel)) {
                    if (preview != null) FilmArtwork(preview, Modifier.fillMaxSize(), 13)
                    else Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Burgundy, Panel, Ink))), contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.CollectionsBookmark, null, tint = Rose, modifier = Modifier.size(28.dp))
                    }
                    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(.78f)))))
                    Text(name, color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.align(Alignment.BottomStart).padding(8.dp), maxLines = 2)
                }
            }
        }
    }
}

@Composable
private fun ExploreUniverseTile(name: String, catalogue: List<Film>, fg: Color, click: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 5.dp).clip(RoundedCornerShape(15.dp))
        .background(Panel).clickable { click() }.padding(9.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(58.dp, 68.dp).clip(RoundedCornerShape(9.dp))
            .background(Brush.linearGradient(listOf(Burgundy, Panel, Ink)))) {
            UniverseMotionMark(name, Modifier.fillMaxSize())
        }
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(name, color = fg, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            Text("Films • Series • Related titles", color = Muted, fontSize = 10.sp)
        }
        Icon(Icons.Default.ChevronRight, null, tint = Muted)
    }
}
 
@Composable
private fun UniverseMotionMark(name: String, modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "universe-cinematic-panels")
    val phase by transition.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = androidx.compose.animation.core.infiniteRepeatable(
            animation = tween(3000, easing = androidx.compose.animation.core.LinearEasing)
        ), label = "cinematic-phase"
    )
    val primary = when (name) {
        "Marvel / MCU" -> Color(0xFFFF3B30)
        "DC Universe" -> Color(0xFF287BFF)
        "Star Wars" -> Color(0xFF9BDFFF)
        "Harry Potter" -> Color(0xFFFFC857)
        "MonsterVerse" -> Color(0xFF9BBE62)
        "Dragon Ball" -> Color(0xFFFF8126)
        "Naruto" -> Color(0xFFFF8B35)
        "One Piece" -> Color(0xFF36C7C5)
        else -> Color(0xFFFF593F)
    }
    val secondary = when (name) {
        "Marvel / MCU" -> Color(0xFFFFD2A1)
        "DC Universe" -> Color(0xFFC8D8FF)
        "Star Wars" -> Color(0xFFFFF0B5)
        "Harry Potter" -> Color(0xFFFFE9A6)
        "MonsterVerse" -> Color(0xFFD5E8A1)
        "Dragon Ball" -> Color(0xFFFFD65C)
        "Naruto" -> Color(0xFFFFD0A0)
        "One Piece" -> Color(0xFFFFD16C)
        else -> Color(0xFFFFC3A5)
    }
    val logo = when (name) {
        "Marvel / MCU" -> "MARVEL"
        "DC Universe" -> "DC"
        "Star Wars" -> "STAR WARS"
        "Harry Potter" -> "HP"
        "MonsterVerse" -> "MONSTER"
        "Dragon Ball" -> "DB"
        "Naruto" -> "NARUTO"
        "One Piece" -> "ONE PIECE"
        else -> "DEMON"
    }
    val reveal = ((phase - .66f) / .34f).coerceIn(0f, 1f)
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val center = androidx.compose.ui.geometry.Offset(w * .5f, h * .5f)
        val flash = when {
            phase in .57f.. .66f -> 1f - kotlin.math.abs(phase - .615f) / .045f
            else -> 0f
        }.coerceIn(0f, 1f)
        // Three moving comic panels sweep through the existing icon viewport.
        for (i in 0..2) {
            val travel = (phase * 1.75f + i * .43f) % 1.55f
            val left = (travel - .28f) * w
            val top = h * (.08f + (i % 2) * .12f)
            val panelAlpha = (1f - reveal) * .88f
            drawRect(primary.copy(alpha = panelAlpha), androidx.compose.ui.geometry.Offset(left, top),
                androidx.compose.ui.geometry.Size(w * .42f, h * .72f))
            drawRect(secondary.copy(alpha = panelAlpha * .24f),
                androidx.compose.ui.geometry.Offset(left + w * .06f, top + h * .08f),
                androidx.compose.ui.geometry.Size(w * .30f, h * .56f))
            for (line in 0..3) {
                val y = top + h * (.15f + line * .14f)
                drawLine(Color.White.copy(alpha = panelAlpha * .34f),
                    androidx.compose.ui.geometry.Offset(left + w * .04f, y),
                    androidx.compose.ui.geometry.Offset(left + w * .36f, y + h * .035f), w * .012f)
            }
        }
        // Universe-specific energy/emblem language during the panel-to-mark reveal.
        when (name) {
            "Marvel / MCU" -> {
                for (i in 0..5) {
                    val x = w * (.12f + i * .15f)
                    drawLine(secondary.copy(alpha = .72f * (1f - reveal)), androidx.compose.ui.geometry.Offset(x, h*.12f),
                        androidx.compose.ui.geometry.Offset(x + w*.12f, h*.88f), w*.018f)
                }
                drawCircle(primary.copy(alpha = .75f * reveal), w*.34f, center,
                    style = androidx.compose.ui.graphics.drawscope.Stroke(w*.035f))
            }
            "DC Universe" -> {
                val bolt = androidx.compose.ui.graphics.Path().apply {
                    moveTo(w*.58f,h*.08f); lineTo(w*.34f,h*.48f); lineTo(w*.54f,h*.45f); lineTo(w*.37f,h*.92f)
                }
                drawPath(bolt, secondary.copy(alpha = .95f * (1f - reveal * .45f)),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(w*.075f, cap = androidx.compose.ui.graphics.StrokeCap.Round))
                drawCircle(primary.copy(alpha=.45f*reveal), w*.34f, center, style=androidx.compose.ui.graphics.drawscope.Stroke(w*.025f))
            }
            "Star Wars" -> {
                drawLine(Color.White.copy(alpha=.3f*(1f-reveal)), androidx.compose.ui.geometry.Offset(w*.12f,h*.76f),
                    androidx.compose.ui.geometry.Offset(w*.88f,h*.24f), w*.19f)
                drawLine(secondary.copy(alpha=.95f*(1f-reveal)), androidx.compose.ui.geometry.Offset(w*.12f,h*.76f),
                    androidx.compose.ui.geometry.Offset(w*.88f,h*.24f), w*.055f)
                for (i in 0..5) drawCircle(Color.White.copy(alpha=.75f*(1f-reveal)),
                    w*.018f, androidx.compose.ui.geometry.Offset(w*((i*37%91+5)/100f),h*((i*53%83+8)/100f)))
            }
            "Harry Potter" -> {
                drawCircle(secondary.copy(alpha=.85f*(1f-reveal)), w*.24f, center,
                    style=androidx.compose.ui.graphics.drawscope.Stroke(w*.025f))
                for (i in 0..7) {
                    val angle = i * .785f + phase * 6.283f
                    val x = w*.5f + kotlin.math.cos(angle)*w*.34f
                    val y = h*.5f + kotlin.math.sin(angle)*h*.34f
                    drawLine(secondary.copy(alpha=.9f*(1f-reveal)), androidx.compose.ui.geometry.Offset(x-w*.035f,y),
                        androidx.compose.ui.geometry.Offset(x+w*.035f,y), w*.022f)
                    drawLine(secondary.copy(alpha=.9f*(1f-reveal)), androidx.compose.ui.geometry.Offset(x,y-h*.035f),
                        androidx.compose.ui.geometry.Offset(x,y+h*.035f), w*.022f)
                }
            }
            "MonsterVerse" -> {
                for (i in 0..2) drawArc(primary.copy(alpha=.8f*(1f-reveal)), 205f+i*48f+phase*45f, 105f, false,
                    androidx.compose.ui.geometry.Offset(w*(.12f+i*.04f),h*(.18f+i*.04f)),
                    androidx.compose.ui.geometry.Size(w*(.76f-i*.08f),h*(.64f-i*.08f)),
                    style=androidx.compose.ui.graphics.drawscope.Stroke(w*.045f))
                drawCircle(secondary.copy(alpha=.45f), w*.07f, center)
            }
            "Dragon Ball" -> {
                for (i in 0..3) drawCircle(primary.copy(alpha=.55f*(1f-reveal)), w*(.20f+i*.055f), center,
                    style=androidx.compose.ui.graphics.drawscope.Stroke(w*.025f))
                for (i in 0..4) {
                    val angle = phase*6.283f+i*1.256f
                    drawCircle(secondary, w*.035f, androidx.compose.ui.geometry.Offset(
                        w*.5f+kotlin.math.cos(angle)*w*.32f,h*.5f+kotlin.math.sin(angle)*h*.32f))
                }
            }
            "Naruto" -> {
                drawArc(primary.copy(alpha=.9f*(1f-reveal)), 25f+phase*220f, 285f, false,
                    androidx.compose.ui.geometry.Offset(w*.16f,h*.23f), androidx.compose.ui.geometry.Size(w*.68f,h*.54f),
                    style=androidx.compose.ui.graphics.drawscope.Stroke(w*.055f))
                for (i in 0..3) drawLine(secondary.copy(alpha=.75f*(1f-reveal)),
                    androidx.compose.ui.geometry.Offset(w*(.22f+i*.15f),h*.18f),
                    androidx.compose.ui.geometry.Offset(w*(.38f+i*.13f),h*.82f),w*.018f)
            }
            "One Piece" -> {
                drawCircle(secondary.copy(alpha=.9f*(1f-reveal)), w*.23f, center,
                    style=androidx.compose.ui.graphics.drawscope.Stroke(w*.035f))
                drawArc(primary.copy(alpha=.95f*(1f-reveal)), 195f+phase*90f, 250f, false,
                    androidx.compose.ui.geometry.Offset(w*.12f,h*.25f), androidx.compose.ui.geometry.Size(w*.76f,h*.50f),
                    style=androidx.compose.ui.graphics.drawscope.Stroke(w*.045f))
                drawLine(secondary.copy(alpha=.9f*(1f-reveal)), androidx.compose.ui.geometry.Offset(w*.18f,h*.18f),
                    androidx.compose.ui.geometry.Offset(w*.82f,h*.82f),w*.025f)
            }
            else -> {
                for (i in 0..4) {
                    val x = w*(.12f+i*.19f)
                    drawLine(primary.copy(alpha=.95f*(1f-reveal)), androidx.compose.ui.geometry.Offset(x,h*.86f),
                        androidx.compose.ui.geometry.Offset(x+w*.10f,h*(.18f+(i%2)*.12f)),w*.055f)
                }
                drawCircle(secondary.copy(alpha=.7f*(1f-reveal)), w*.28f, center,
                    style=androidx.compose.ui.graphics.drawscope.Stroke(w*.025f))
            }
        }
        if (flash > 0f) drawRect(Color.White.copy(alpha = flash * .72f))
        drawCircle(primary.copy(alpha = .10f + .16f * reveal), w * (.22f + .12f * reveal), center)
        drawCircle(secondary.copy(alpha = .8f * reveal), w * .27f, center,
            style = androidx.compose.ui.graphics.drawscope.Stroke(w * .025f))
    }
    Text(logo, color = Color.White.copy(alpha = reveal), fontSize = when (name) {
        "Marvel / MCU" -> 9.sp
        "Star Wars", "One Piece" -> 7.sp
        "MonsterVerse" -> 6.sp
        "Naruto", "Demon Slayer" -> 7.sp
        else -> 12.sp
    }, fontWeight = FontWeight.Black, letterSpacing = .2.sp, maxLines = 1,
        modifier = Modifier.fillMaxSize().wrapContentHeight(Alignment.CenterVertically),
        textAlign = androidx.compose.ui.text.style.TextAlign.Center)
}
@Composable
private fun CollectionScreen(name: String, category: String, fg: Color, back: () -> Unit, open: (Film) -> Unit) {
    val context = LocalContext.current
    var results by remember(name, category) { mutableStateOf<List<Film>>(emptyList()) }
    var loading by remember(name, category) { mutableStateOf(true) }
    LaunchedEffect(name, category) {
        loading = true
        results = loadExploreCollection(context, name, category)
        loading = false
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            Row(Modifier.fillMaxWidth().padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.ArrowBack, "Back", tint = Rose, modifier = Modifier.clickable { back() })
                Text(name, color = fg, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.padding(start = 14.dp))
            }
            Text("Explore stories from $name", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
        }
        if (loading) item { Row(Modifier.fillMaxWidth().padding(30.dp), horizontalArrangement = Arrangement.Center) { CircularProgressIndicator(color = Rose, strokeWidth = 2.dp) } }
        else if (results.isEmpty()) item { EmptyState("No matching titles", "Connect the relevant catalogue source or try another collection.", fg) }
        else items(results, key = { it.title + it.source }) { film ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp).clip(RoundedCornerShape(14.dp)).background(Panel).clickable { open(film) }.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                FilmArtwork(film, Modifier.size(58.dp, 76.dp), 10)
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    Text(film.title, color = fg, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    Text(film.type + " • " + film.year, color = Muted, fontSize = 9.sp)
                }
                Icon(Icons.Default.ChevronRight, null, tint = Muted)
            }
        }
    }
}

@Composable
private fun WatchlistScreen(fg: Color, saved: List<Film>, open: (Film) -> Unit, remove: (Film) -> Unit) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 30.dp)) {
        item {
            Text("Your Vault", color = fg, fontSize = 26.sp, fontWeight = FontWeight.Black, modifier = Modifier.padding(start = 20.dp, top = 24.dp, bottom = 5.dp))
            Text("Everything you saved, in one place.", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(start = 20.dp, bottom = 18.dp))
            Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatTile(saved.size.toString(), "SAVED", Modifier.weight(1f))
                StatTile("0", "WATCHING", Modifier.weight(1f))
                StatTile("0", "DOWNLOADED", Modifier.weight(1f))
            }
            SectionHeader("Saved titles", "YOUR COLLECTION", fg)
        }
        if (saved.isEmpty()) item { EmptyState("Your vault is empty", "Tap the bookmark on any title to save it here.", fg) }
        else items(saved, key = { it.title }) { film ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 6.dp).clip(RoundedCornerShape(16.dp)).background(Panel).clickable { open(film) }.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                FilmArtwork(film, Modifier.size(66.dp, 86.dp), 10)
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(film.title, color = fg, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Text(film.type + " • " + film.year, color = Muted, fontSize = 9.sp)
                    Text("Saved to your vault", color = Rose, fontSize = 10.sp, modifier = Modifier.padding(top = 8.dp))
                }
                Icon(Icons.Default.DeleteOutline, "Remove", tint = Muted, modifier = Modifier.clickable { remove(film) }.padding(8.dp))
            }
        }
    }
}
@Composable
private fun StatTile(value: String, label: String, modifier: Modifier) {
    Column(modifier.clip(RoundedCornerShape(14.dp)).background(Panel).padding(vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, color = Rose, fontSize = 18.sp, fontWeight = FontWeight.Black)
        Text(label, color = Muted, fontSize = 8.sp, fontWeight = FontWeight.Bold)
    }
}
@Composable
private fun EmptyState(title: String, subtitle: String, fg: Color) {
    Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(Icons.Default.Movie, null, tint = Rose, modifier = Modifier.size(38.dp))
        Text(title, color = fg, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 12.dp))
        Text(subtitle, color = Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp))
    }
}

@Composable
private fun SettingsScreen(fg: Color, dark: Boolean, setDark: (Boolean) -> Unit, autoplay: Boolean, setAutoplay: (Boolean) -> Unit,
                           hapticIntensity: String, setHapticIntensity: (String) -> Unit, refresh: String, setRefresh: (String) -> Unit,
                           logo: String, setLogo: (String) -> Unit, appVersion: String) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var apiToken by remember { mutableStateOf(ApiTokenVault.read(context)) }
    var apiStatus by remember { mutableStateOf(if (apiToken.isNullOrBlank()) "No API token saved" else "Saved token found • not verified yet") }
    var verifying by remember { mutableStateOf(false) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 20.dp, vertical = 24.dp)) {
        item {
            Text("Settings", color = fg, fontSize = 27.sp, fontWeight = FontWeight.Black)
            Text("Personalise your SMflix experience.", color = Muted, fontSize = 12.sp)
            SettingsHeading("APPEARANCE")
            SettingToggle("OLED dark appearance", "Deep black interface", dark, setDark, fg)
        }
        item { SettingsHeading("BRAND"); SettingChoice("Logo theme", "Choose your brand accent", listOf("Burgundy", "Ocean", "Violet", "Crimson", "Silver"), logo, setLogo, fg) }
        item { SettingsHeading("PLAYBACK"); SettingToggle("Hero autoplay", "Automatically advance featured titles", autoplay, setAutoplay, fg) }
        item {
            SettingsHeading("DISPLAY")
            SettingChoice("Refresh rate", "Requests a supported display mode", listOf("Auto", "60 Hz", "120 Hz"), refresh, setRefresh, fg)
            Text("120 Hz is available only when the device and Android system support it.", color = Muted, fontSize = 10.sp, modifier = Modifier.padding(vertical = 5.dp))
        }
        item {
            SettingsHeading("FEEDBACK")
            SettingChoice("Haptic intensity", "Touch feedback preference", listOf("Off", "Light", "Strong"), hapticIntensity, setHapticIntensity, fg)
        }
        item { SettingsHeading("API CONFIGURATION"); ApiManagerSection(fg) }
        item {
            SettingsHeading("ABOUT")
            SettingInfo("App version", "$appVersion • Native Android", fg)
            SettingInfo("SMflix", "Your cinematic universe", fg)
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Panel).padding(14.dp)) {
                Text("DATA & ATTRIBUTION", color = Rose, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
                Text("This product uses the TMDB API but is not endorsed or certified by TMDB.", color = fg, fontSize = 11.sp, modifier = Modifier.padding(top = 8.dp))
                Text("TMDB provides movie and television metadata. TMDB name and logo are trademarks of their respective owner.", color = Muted, fontSize = 10.sp, modifier = Modifier.padding(top = 4.dp))
                Text("TVmaze data is provided by TVmaze and is licensed under CC BY-SA. Attribution is required when reusing TVmaze data; adaptations must follow the applicable share-alike terms.", color = fg, fontSize = 11.sp, modifier = Modifier.padding(top = 10.dp))
                Text("Other catalogue sources: OMDb, AniList and Kitsu. Each provider's API terms, attribution rules and rate limits apply.", color = Muted, fontSize = 10.sp, modifier = Modifier.padding(top = 8.dp))
            }
        }
    }
}

private suspend fun verifyTmdbToken(token: String): String = withContext(Dispatchers.IO) {
    var connection: HttpURLConnection? = null
    try {
        connection = (URL("https://api.themoviedb.org/3/configuration").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 12000
            readTimeout = 12000
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Accept", "application/json")
        }
        when (connection.responseCode) {
            200 -> "Connected • TMDB token is valid."
            401, 403 -> "Invalid token or access denied. Check your TMDB Read Access Token."
            429 -> "TMDB rate limit reached. Please try again later."
            else -> "TMDB verification failed (HTTP ${connection.responseCode})."
        }
    } catch (_: Exception) {
        "Could not reach TMDB. Check your internet connection and try again."
    } finally {
        connection?.disconnect()
    }
}

private object ApiTokenVault {
    private const val PREFS = "smflix_api_secure"
    private const val TOKEN_KEY = "tmdb_token_encrypted"
    private const val KEY_ALIAS = "smflix_tmdb_token_key"

    private fun secretKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = store.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    fun save(context: android.content.Context, token: String) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val encrypted = cipher.iv + cipher.doFinal(token.toByteArray(Charsets.UTF_8))
        val encoded = Base64.encodeToString(encrypted, Base64.NO_WRAP)
        context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE).edit().putString(TOKEN_KEY, encoded).apply()
    }

    fun read(context: android.content.Context): String? {
        return try {
            val encoded = context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE).getString(TOKEN_KEY, null)
            if (encoded.isNullOrBlank()) null else {
                val bytes = Base64.decode(encoded, Base64.NO_WRAP)
                val iv = bytes.copyOfRange(0, 12)
                val encrypted = bytes.copyOfRange(12, bytes.size)
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, iv))
                String(cipher.doFinal(encrypted), Charsets.UTF_8)
            }
        } catch (_: Exception) { null }
    }

    fun clear(context: android.content.Context) {
        context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE).edit().remove(TOKEN_KEY).apply()
    }
}
@Composable
private fun SettingsHeading(title: String) {
    Text(title, color = Rose, fontSize = 10.sp, letterSpacing = 1.6.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 23.dp, bottom = 8.dp))
}
@Composable
private fun SettingToggle(title: String, subtitle: String, checked: Boolean, change: (Boolean) -> Unit, fg: Color) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Panel).padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text(title, color = fg, fontWeight = FontWeight.SemiBold, fontSize = 13.sp); Text(subtitle, color = Muted, fontSize = 10.sp) }
        Switch(checked, change)
    }
}
@Composable
private fun SettingChoice(title: String, subtitle: String, options: List<String>, selected: String, change: (String) -> Unit, fg: Color) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Panel).padding(14.dp)) {
        Text(title, color = fg, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        Text(subtitle, color = Muted, fontSize = 10.sp, modifier = Modifier.padding(top = 2.dp, bottom = 10.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            options.forEach { option ->
                Box(Modifier.clip(CircleShape).background(if (option == selected) Rose else Color(0xFF201D24)).clickable { change(option) }.padding(horizontal = 11.dp, vertical = 8.dp)) {
                    Text(option, color = if (option == selected) Ink else fg, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
@Composable
private fun SettingInfo(title: String, value: String, fg: Color) {
    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp)) { Text(title, color = fg, fontSize = 13.sp, fontWeight = FontWeight.SemiBold); Text(value, color = Muted, fontSize = 10.sp) }
}

private fun normalizedTitleKey(value: String): String =
    value.lowercase().replace(Regex("[^a-z0-9]"), "")

@Composable
fun FilmArtwork(film: Film, modifier: Modifier = Modifier, radius: Int = 14) {
    val context = LocalContext.current
    val suppliedPoster = film.posterUrl.trim().replaceFirst(Regex("^http://"), "https://")
    var resolvedPoster by remember(film.title, film.type, film.year, film.posterUrl) { mutableStateOf(suppliedPoster) }
    var fallbackAttempted by remember(film.title, film.type, film.year, film.posterUrl) { mutableStateOf(suppliedPoster.isBlank()) }
    LaunchedEffect(film.title, film.type, film.year, film.posterUrl, fallbackAttempted) {
        if (fallbackAttempted && resolvedPoster.isBlank()) {
            resolvedPoster = resolveFilmPoster(context, film.copy(posterUrl = "")).orEmpty()
        }
    }
    Box(modifier.clip(RoundedCornerShape(radius.dp)).background(Brush.linearGradient(listOf(film.tint, Panel, Ink))), contentAlignment = Alignment.Center) {
        if (resolvedPoster.isNotBlank()) {
            AsyncImage(
                model = coil.request.ImageRequest.Builder(context)
                    .data(resolvedPoster)
                    .memoryCacheKey(resolvedPoster)
                    .diskCacheKey(resolvedPoster)
                    .crossfade(120)
                    .build(),
                contentDescription = film.title,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
                onError = {
                    if (!fallbackAttempted) {
                        fallbackAttempted = true
                        resolvedPoster = ""
                    } else {
                        resolvedPoster = ""
                    }
                }
            )
        } else {
            Text("SM", color = Color.White.copy(.18f), fontSize = 34.sp, fontWeight = FontWeight.Black)
        }
    }
}

@Composable
private fun DetailScreen(film: Film, fg: Color, isSaved: Boolean, isWatched: Boolean, back: () -> Unit, markWatched: () -> Unit, save: () -> Unit) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 30.dp)) {
        item {
            Row(Modifier.fillMaxWidth().padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.ArrowBack, "Back", tint = Rose, modifier = Modifier.clickable { back() })
                Text("DETAILS", color = Muted, fontSize = 10.sp, letterSpacing = 2.sp, modifier = Modifier.padding(start = 12.dp))
            }
            FilmArtwork(film, Modifier.fillMaxWidth().padding(horizontal = 18.dp).height(310.dp), 24)
            Text(film.title, color = fg, fontSize = 27.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.padding(start = 20.dp, top = 18.dp))
            Text(film.type + " • " + film.source.takeIf { it.isNotBlank() }?.let { "$it • " }.orEmpty() + film.year, color = Rose, fontSize = 10.sp, modifier = Modifier.padding(start = 20.dp, top = 5.dp))
            Text(film.description, color = Muted, fontSize = 13.sp, modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp))
            BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
                if (maxWidth < 390.dp) {
                    Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                            Button(onClick = { }, modifier = Modifier.weight(0.85f).height(52.dp), shape = CircleShape,
                                colors = ButtonDefaults.buttonColors(containerColor = Rose, contentColor = Ink)) {
                                Icon(Icons.Default.PlayArrow, null); Spacer(Modifier.width(5.dp)); Text("Play", maxLines = 1)
                            }
                            OutlinedButton(onClick = save, modifier = Modifier.weight(1.15f).height(52.dp), shape = CircleShape) {
                                Icon(if (isSaved) Icons.Default.Bookmark else Icons.Default.Add, null, tint = Rose)
                                Spacer(Modifier.width(5.dp)); Text(if (isSaved) "Saved" else "Watchlist", color = fg, maxLines = 1)
                            }
                        }
                        OutlinedButton(onClick = markWatched, modifier = Modifier.fillMaxWidth().height(48.dp), shape = CircleShape) {
                            Icon(Icons.Default.CheckCircle, null, tint = Rose)
                            Spacer(Modifier.width(7.dp)); Text(if (isWatched) "Mark as unwatched" else "Mark as watched", color = fg, maxLines = 1)
                        }
                    }
                } else {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { }, modifier = Modifier.weight(0.9f).height(50.dp), shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(containerColor = Rose, contentColor = Ink)) {
                            Icon(Icons.Default.PlayArrow, null); Spacer(Modifier.width(3.dp)); Text("Play", maxLines = 1)
                        }
                        OutlinedButton(onClick = save, modifier = Modifier.weight(1.15f).height(50.dp), shape = CircleShape) {
                            Icon(if (isSaved) Icons.Default.Bookmark else Icons.Default.Add, null, tint = Rose)
                            Spacer(Modifier.width(3.dp)); Text(if (isSaved) "Saved" else "Watchlist", color = fg, maxLines = 1)
                        }
                        OutlinedButton(onClick = markWatched, modifier = Modifier.weight(1.25f).height(50.dp), shape = CircleShape) {
                            Icon(Icons.Default.CheckCircle, null, tint = Rose)
                            Spacer(Modifier.width(3.dp)); Text(if (isWatched) "Unwatched" else "Mark watched", color = fg, maxLines = 1)
                        }
                    }
                }
            }
            SectionHeader("About this title", "INFO", fg)
            Text("Catalogue metadata and playback sources will be connected in a later integration phase.", color = Muted, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 20.dp))
        }
    }
}

@Composable
private fun BottomNavigation(selected: String, fg: Color, choose: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 34.dp, end = 34.dp, top = 7.dp, bottom = 9.dp)
        .clip(RoundedCornerShape(28.dp)).background(Color(0xE617161B)).padding(horizontal = 9.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.SpaceAround, verticalAlignment = Alignment.CenterVertically) {
        listOf("Home", "Watchlist", "Settings").forEach { item ->
            val active = selected == item
            val icon = when (item) { "Home" -> Icons.Default.Home; "Watchlist" -> Icons.Default.Bookmark; else -> Icons.Default.Settings }
            Row(Modifier.animateContentSize(tween(220)).clip(CircleShape).clickable { choose(item) }.background(if (active) Rose else Color.Transparent)
                .padding(horizontal = if (active) 18.dp else 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, item, tint = if (active) Ink else Muted, modifier = Modifier.size(18.dp))
                if (active) Text("  $item", color = Ink, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

// SMflix v1.0.422: persisted settings validation build
