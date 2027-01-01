package com.smflix.android

import com.smflix.android.presentation.home.HomeScreen
import com.smflix.android.presentation.collection.CollectionScreen
import com.smflix.android.presentation.detail.DetailScreen
import com.smflix.android.presentation.player.SMflixPlaybackScreen

import com.smflix.android.domain.usecase.ContentRatingPolicy

import com.smflix.android.presentation.search.ApiSearchPanel
import com.smflix.android.presentation.settings.SettingsHubScreen

import com.smflix.android.core.common.TitleNormalizer
import com.smflix.android.core.storage.AppSettingsStore
import com.smflix.android.core.storage.ProfileLibraryStore
import com.smflix.android.core.storage.RecentSearchStore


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
        AddonRuntimeCoordinator.initialize()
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


// SMflix v1.0.422: persisted settings validation build
