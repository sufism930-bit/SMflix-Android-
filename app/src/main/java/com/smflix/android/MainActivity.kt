package com.smflix.android

import com.smflix.android.presentation.home.HomeScreen
import com.smflix.android.presentation.home.SectionHeader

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

private val films = listOf(
    Film("The Last Horizon", "MOVIE • SCI-FI", "2026", Color(0xFF4B365F), "A journey beyond everything.", "PG-13"),
    Film("Crimson Protocol", "SERIES • THRILLER", "2025", Color(0xFF702D42), "Every secret has a cost.", "16+"),
    Film("Neon Ronin", "ANIME • ACTION", "2026", Color(0xFF254A59), "A new legend rises in a neon city.", "PG-13"),
    Film("Echoes of Earth", "SERIES • DRAMA", "2024", Color(0xFF59604B), "The past is closer than it seems.", "PG"),
    Film("Beyond the Rift", "MOVIE • ADVENTURE", "2025", Color(0xFF46516D), "One world. A thousand possibilities.", "PG"),
    Film("Skybound Academy", "ANIME • FANTASY", "2025", Color(0xFF385B65), "A school above the clouds.", "PG")
)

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
    val fontScale = AppSettingsStore.readFontScale(settingsPrefs)
    val reduceMotion = AppSettingsStore.readReduceMotion(settingsPrefs)
    val highContrast = AppSettingsStore.readHighContrast(settingsPrefs)
    var tab by remember { mutableStateOf("Home") }
    var category by remember { mutableStateOf("Cinema") }
    var homeMode by remember { mutableStateOf("Discover") }
    var selected by remember { mutableStateOf<Film?>(null) }
    var activePlayback by remember { mutableStateOf<Film?>(null) }
    var collection by remember { mutableStateOf<String?>(null) }
    var activeProfile by remember(settingsPrefs) { mutableStateOf(AppSettingsStore.readActiveProfile(settingsPrefs)) }
    fun profileKey(base: String) = base + "_" + activeProfile.trim().lowercase().replace(Regex("[^a-z0-9]+"), "_")
    var query by remember { mutableStateOf("") }
    val recentSearches = remember(settingsPrefs, activeProfile) {
        mutableStateListOf<String>().apply {
            addAll(RecentSearchStore.read(settingsPrefs, activeProfile))
        }
    }
    val recordSearch: (String) -> Unit = { raw ->
        val updated = RecentSearchStore.record(settingsPrefs, activeProfile, recentSearches.toList(), raw)
        recentSearches.clear()
        recentSearches.addAll(updated)
    }
    val clearRecentSearches: () -> Unit = {
        RecentSearchStore.clear(settingsPrefs, activeProfile)
        recentSearches.clear()
    }
    var dark by remember(settingsPrefs) { mutableStateOf(AppSettingsStore.readDarkAppearance(settingsPrefs)) }
    var autoplay by remember(settingsPrefs) { mutableStateOf(AppSettingsStore.readHeroAutoplay(settingsPrefs)) }
    var hapticIntensity by remember(settingsPrefs) { mutableStateOf(AppSettingsStore.readHapticIntensity(settingsPrefs)) }
    var refresh by remember(settingsPrefs) { mutableStateOf(AppSettingsStore.readRefreshRate(settingsPrefs)) }
    var logo by remember(settingsPrefs) { mutableStateOf(AppSettingsStore.readLogoTheme(settingsPrefs)) }
    var hero by remember { mutableIntStateOf(0) }
    val saved = remember(settingsPrefs, activeProfile) {
        mutableStateListOf<Film>().apply {
            val titles = ProfileLibraryStore.readWatchlistTitles(
                settingsPrefs,
                activeProfile,
                if (activeProfile == "Main Profile") setOf(films[1].title, films[2].title) else emptySet()
            )
            addAll(films.filter { it.title in titles })
        }
    }
    val watched = remember(settingsPrefs, activeProfile) {
        mutableStateListOf<String>().apply {
            addAll(ProfileLibraryStore.readWatchedTitles(settingsPrefs, activeProfile))
        }
    }
    val hideWatched = settingsPrefs.getBoolean(profileKey("hide_watched_content"), settingsPrefs.getBoolean("hide_watched_content", false))
    fun watchedEntry(film: Film): String? {
        val key = TitleNormalizer.normalizedKey(film.title)
        return watched.firstOrNull { TitleNormalizer.normalizedKey(it) == key }
    }
    val markWatched: (Film) -> Unit = { film ->
        val existing = watchedEntry(film)
        if (existing != null) watched.remove(existing) else watched.add(film.title)
        ProfileLibraryStore.writeWatchedTitles(settingsPrefs, activeProfile, watched.toSet())
    }
    val toggleSaved: (Film) -> Unit = { film ->
        if (saved.contains(film)) saved.remove(film) else saved.add(film)
        ProfileLibraryStore.writeWatchlistTitles(settingsPrefs, activeProfile, saved.map { it.title }.toSet())
    }
    val removeSaved: (Film) -> Unit = { film ->
        saved.remove(film)
        settingsPrefs.edit().putStringSet(profileKey("watchlist_titles"), saved.map { it.title }.toSet()).apply()
    }
    val bg = if (highContrast) { if (dark) Color.Black else Color.White } else if (dark) Ink else Color(0xFFF4F1F3)
    val fg = if (highContrast) { if (dark) Color.White else Color.Black } else if (dark) Color.White else Color(0xFF171318)

    BackHandler(activePlayback != null || selected != null || collection != null || tab != "Home" || category != "Cinema") {
        when {
            activePlayback != null -> activePlayback = null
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
                            activePlayback != null -> SMflixPlaybackScreen(activePlayback!!) { activePlayback = null }
                            dest.second != null -> DetailScreen(dest.second!!, fg, saved.contains(dest.second!!), watchedEntry(dest.second!!) != null, { selected = null }, { markWatched(dest.second!!) }, { toggleSaved(dest.second!!) }, { activePlayback = dest.second!! }) { related ->
                                selected = related
                            }
                            dest.third != null -> CollectionScreen(dest.third!!, category, fg, { collection = null }) { selected = it }
                            dest.first == "Watchlist" -> WatchlistScreen(fg, saved.toList(), { selected = it }, removeSaved)
                            dest.first == "Settings" -> SettingsHubScreen(fg, dark, { value -> dark = value; AppSettingsStore.writeDarkAppearance(settingsPrefs, value) }, autoplay, { value -> autoplay = value; AppSettingsStore.writeHeroAutoplay(settingsPrefs, value) }, hapticIntensity, { value -> hapticIntensity = value; AppSettingsStore.writeHapticIntensity(settingsPrefs, value) }, refresh, { value -> refresh = value; AppSettingsStore.writeRefreshRate(settingsPrefs, value) }, logo, { value -> logo = value; AppSettingsStore.writeLogoTheme(settingsPrefs, value) }, appVersion, activeProfile, { activeProfile = it; AppSettingsStore.writeActiveProfile(settingsPrefs, it) }, { url -> activePlayback = Film("Direct stream", "MOVIE • DIRECT", "", Color(0xFF12C2E9), "User-provided direct media source", externalId = url) })
                            else -> HomeScreen(fg, category, { category = it }, homeMode, { homeMode = it }, query, { query = it }, hero, { hero = it },
                                { selected = it }, { collection = it }, toggleSaved, saved.toList(), recentSearches.toList(), recordSearch, clearRecentSearches, watched.toSet(), hideWatched)
                        }
                    }
                    if (selected == null && collection == null && activePlayback == null) BottomNavigation(tab, fg) { tab = it; category = "Cinema" }
                }
            }
        }
    }
    }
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
private fun DetailScreen(film: Film, fg: Color, isSaved: Boolean, isWatched: Boolean, back: () -> Unit, markWatched: () -> Unit, save: () -> Unit, play: () -> Unit, openRelated: (Film) -> Unit) {
    val isSeries = film.type.startsWith("SERIES", true)
    val context = LocalContext.current
    var detailData by remember(film.source, film.externalId) { mutableStateOf(FilmDetailData()) }
    var detailLoading by remember(film.source, film.externalId) { mutableStateOf(true) }
    var selectedSeason by remember(film.source, film.externalId) { mutableStateOf(-1) }
    LaunchedEffect(film.source, film.externalId) {
        detailLoading = true
        detailData = FilmDetailDataSource.load(context, film)
        detailLoading = false
    }
    val metaItems = listOfNotNull(
        film.year.takeIf { it.isNotBlank() && it != "—" },
        film.contentRating.takeIf { it.isNotBlank() && it != "NR" },
        film.language.takeIf { it.isNotBlank() },
        film.source.takeIf { it.isNotBlank() }
    )
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 34.dp)) {
        item {
            Box(Modifier.fillMaxWidth().height(350.dp).background(Brush.verticalGradient(listOf(film.tint, Ink)))) {
                FilmArtwork(film, Modifier.fillMaxSize(), 0)
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
                    0f to Color.Black.copy(alpha = .12f),
                    .42f to Color.Black.copy(alpha = .12f),
                    .72f to Color.Black.copy(alpha = .70f),
                    1f to Ink
                )))
                Row(
                    Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.size(40.dp).clip(CircleShape).background(Color.Black.copy(alpha = .48f)).clickable { back() }, contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.ArrowBack, "Back", tint = Color.White)
                    }
                    Text("SMFLIX • DETAILS", color = Color.White.copy(.82f), fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.8.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.size(40.dp).clip(CircleShape).background(Color.Black.copy(alpha = .48f)).clickable {
                            val shareText = buildString {
                                append(film.title)
                                if (film.year.isNotBlank()) append(" • ").append(film.year)
                                if (film.description.isNotBlank()) append("\n").append(film.description)
                                append("\n\nDiscovered on SMflix")
                            }
                            val shareIntent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(android.content.Intent.EXTRA_SUBJECT, film.title)
                                putExtra(android.content.Intent.EXTRA_TEXT, shareText)
                            }
                            context.startActivity(android.content.Intent.createChooser(shareIntent, "Share " + film.title))
                        }, contentAlignment = Alignment.Center) {
                            Icon(Icons.Default.Share, "Share title", tint = Color.White)
                        }
                        Box(Modifier.size(40.dp).clip(CircleShape).background(Color.Black.copy(alpha = .48f)).clickable { save() }, contentAlignment = Alignment.Center) {
                            Icon(if (isSaved) Icons.Default.Bookmark else Icons.Default.Add, if (isSaved) "Saved to Watchlist" else "Add to Watchlist", tint = if (isSaved) Rose else Color.White)
                        }
                    }
                }
                Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(horizontal = 20.dp, vertical = 22.dp)) {
                    Text(film.type.substringBefore(" • ").uppercase(), color = Rose, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 2.sp)
                    Text(film.title, color = Color.White, fontSize = 29.sp, fontWeight = FontWeight.Black, lineHeight = 33.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (metaItems.isNotEmpty()) Text(metaItems.joinToString("  •  "), color = Color.White.copy(.78f), fontSize = 11.sp, modifier = Modifier.padding(top = 7.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        item {
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
                Row(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = play, modifier = Modifier.weight(1f).height(48.dp), shape = CircleShape, colors = ButtonDefaults.buttonColors(containerColor = Rose, contentColor = Ink)) {
                        Icon(Icons.Default.PlayArrow, null); Spacer(Modifier.width(6.dp)); Text("Play", fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(onClick = save, modifier = Modifier.weight(1f).height(48.dp), shape = CircleShape) {
                        Icon(if (isSaved) Icons.Default.Bookmark else Icons.Default.Add, null, tint = Rose); Spacer(Modifier.width(6.dp))
                        Text(if (isSaved) "In Watchlist" else "Watchlist", color = fg, maxLines = 1)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f).clip(RoundedCornerShape(13.dp)).background(Panel).clickable { markWatched() }.padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.CheckCircle, null, tint = Rose, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(7.dp))
                            Text(if (isWatched) "Watched" else "Mark watched", color = fg, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    Box(Modifier.weight(1f).clip(RoundedCornerShape(13.dp)).background(Panel).padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
                        Text(if (isSeries) "Series" else "Movie", color = Muted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
        item {
            Column(Modifier.fillMaxWidth().padding(top = 24.dp)) {
                SectionHeader("Story", "OVERVIEW", fg)
                Text(film.description.ifBlank { "Synopsis is not available from the connected catalogue source yet." }, color = Muted, fontSize = 13.sp, lineHeight = 20.sp, modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 2.dp))
            }
        }
        item {
            Column(Modifier.fillMaxWidth().padding(top = 22.dp)) {
                SectionHeader("Title information", "DETAILS", fg)
                Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).clip(RoundedCornerShape(16.dp)).background(Panel).padding(15.dp), verticalArrangement = Arrangement.spacedBy(13.dp)) {
                    val rows = listOf("Type" to film.type, "Release year" to film.year, "Content rating" to film.contentRating, "Language" to film.language.ifBlank { "Not supplied" }, "Catalogue source" to film.source.ifBlank { "Not supplied" })
                    rows.forEachIndexed { index, pair ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(pair.first, color = Muted, fontSize = 11.sp)
                            Text(pair.second, color = fg, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.widthIn(max = 190.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (index != rows.lastIndex) Divider(color = Color.White.copy(alpha = .06f))
                    }
                }
            }
        }
        if (detailData.trailers.isNotEmpty()) item {
            Column(Modifier.fillMaxWidth().padding(top = 22.dp)) {
                SectionHeader("Trailers & clips", "WATCH PREVIEW", fg)
                LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(detailData.trailers) { trailer ->
                        Column(Modifier.width(220.dp).clip(RoundedCornerShape(14.dp)).background(Panel)
                            .clickable {
                                val trailerIntent = android.content.Intent(android.content.Intent.ACTION_VIEW,
                                    android.net.Uri.parse("https://www.youtube.com/watch?v=" + trailer.key))
                                context.startActivity(trailerIntent)
                            }.padding(13.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.PlayCircle, "Play trailer", tint = Rose, modifier = Modifier.size(25.dp))
                                Spacer(Modifier.width(9.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(trailer.type.uppercase(), color = Rose, fontSize = 8.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                                    Text(trailer.name, color = fg, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            Text("Open on YouTube", color = Muted, fontSize = 9.sp, modifier = Modifier.padding(top = 9.dp))
                        }
                    }
                }
            }
        }
        if (isSeries) item {
            Column(Modifier.fillMaxWidth().padding(top = 22.dp)) {
                SectionHeader("Episodes", "SEASONS", fg)
                when {
                    detailLoading -> CircularProgressIndicator(Modifier.padding(horizontal = 20.dp).size(18.dp), color = Rose, strokeWidth = 2.dp)
                    detailData.episodes.isEmpty() -> Text("Episode information is not available from this catalogue source.", color = Muted, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
                    else -> {
                        val grouped = detailData.episodes.groupBy { it.season }.toSortedMap()
                        val seasons = grouped.keys.toList()
                        val activeSeason = if (selectedSeason in seasons) selectedSeason else seasons.first()
                        LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(seasons) { season ->
                                val active = season == activeSeason
                                Box(Modifier.clip(CircleShape).background(if (active) Rose else Panel)
                                    .clickable { selectedSeason = season }.padding(horizontal = 16.dp, vertical = 10.dp)) {
                                    Text(if (season == 0) "Specials" else "Season " + season,
                                        color = if (active) Ink else fg, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                        grouped[activeSeason].orEmpty().forEach { episode ->
                            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 5.dp)
                                .clip(RoundedCornerShape(12.dp)).background(Panel).padding(12.dp)) {
                                Text("E" + episode.episode + " • " + episode.title, color = fg, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                if (episode.airDate.isNotBlank()) Text(episode.airDate, color = Rose, fontSize = 9.sp, modifier = Modifier.padding(top = 3.dp))
                                if (episode.overview.isNotBlank()) Text(episode.overview, color = Muted, fontSize = 10.sp, lineHeight = 15.sp, modifier = Modifier.padding(top = 5.dp))
                            }
                        }
                    }
                }
            }
        }
        item {
            Column(Modifier.fillMaxWidth().padding(top = 22.dp)) {
                SectionHeader("Cast & crew", "PEOPLE", fg)
                when {
                    detailLoading -> CircularProgressIndicator(Modifier.padding(horizontal = 20.dp).size(18.dp), color = Rose, strokeWidth = 2.dp)
                    detailData.cast.isEmpty() && detailData.crew.isEmpty() -> Text("Cast information is not available from this catalogue source.", color = Muted, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
                    else -> {
                        if (detailData.cast.isNotEmpty()) {
                            Text("CAST", color = Rose, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp))
                            detailData.cast.forEach { person ->
                                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 5.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(person.name, color = fg, fontSize = 11.sp, modifier = Modifier.weight(1f))
                                    Text(person.role, color = Muted, fontSize = 10.sp, modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.End)
                                }
                            }
                        }
                        if (detailData.crew.isNotEmpty()) {
                            Text("CREW", color = Rose, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
                            detailData.crew.forEach { person ->
                                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 5.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(person.name, color = fg, fontSize = 11.sp, modifier = Modifier.weight(1f))
                                    Text(person.role, color = Muted, fontSize = 10.sp, modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.End)
                                }
                            }
                        }
                    }
                }
            }
        }
        item {
            Column(Modifier.fillMaxWidth().padding(top = 22.dp, bottom = 8.dp)) {
                SectionHeader("More Like This", "DISCOVER", fg)
                when {
                    detailLoading -> CircularProgressIndicator(Modifier.padding(horizontal = 20.dp).size(18.dp), color = Rose, strokeWidth = 2.dp)
                    detailData.recommendations.isEmpty() -> Text("Recommendations are not available from this catalogue source yet.", color = Muted, fontSize = 11.sp, lineHeight = 17.sp, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
                    else -> LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(detailData.recommendations) { related ->
                            Column(Modifier.width(112.dp).clickable { openRelated(related) }) {
                                FilmArtwork(related, Modifier.fillMaxWidth().height(150.dp), 12)
                                Text(related.title, color = fg, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
                                Text(related.year, color = Muted, fontSize = 9.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}

// SMflix v1.0.422: persisted settings validation build
