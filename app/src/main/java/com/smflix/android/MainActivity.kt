package com.smflix.android

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val Ink = Color(0xFF050507)
private val Panel = Color(0xFF151419)
private val Muted = Color(0xFF9B969F)
private val Rose = Color(0xFFF2A7B8)
private val Burgundy = Color(0xFF7C1D34)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { SMflixApp() }
    }
}

private data class Film(val title: String, val type: String, val year: String, val tint: Color)

private val sampleFilms = listOf(
    Film("The Last Horizon", "MOVIE • SCI-FI", "2026", Color(0xFF4B365F)),
    Film("Crimson Protocol", "SERIES • THRILLER", "2025", Color(0xFF702D42)),
    Film("Neon Ronin", "ANIME • ACTION", "2026", Color(0xFF254A59)),
    Film("Echoes of Earth", "SERIES • DRAMA", "2024", Color(0xFF59604B)),
    Film("Beyond the Rift", "MOVIE • ADVENTURE", "2025", Color(0xFF46516D))
)

@Composable
private fun SMflixApp() {
    var tab by remember { mutableStateOf("Home") }
    var category by remember { mutableStateOf("For You") }
    var selected by remember { mutableStateOf<Film?>(null) }
    var query by remember { mutableStateOf("") }
    var darkMode by remember { mutableStateOf(true) }
    var autoplay by remember { mutableStateOf(true) }
    var haptics by remember { mutableStateOf(true) }
    val background = if (darkMode) Ink else Color(0xFFF4F1F3)
    val foreground = if (darkMode) Color.White else Color(0xFF171318)

    MaterialTheme {
        Surface(Modifier.fillMaxSize(), color = background) {
            Column(Modifier.fillMaxSize()) {
                AnimatedContent(
                    targetState = selected,
                    transitionSpec = {
                        (slideInHorizontally(tween(260)) { it / 5 } + fadeIn(tween(220))) togetherWith
                            (slideOutHorizontally(tween(180)) { -it / 6 } + fadeOut(tween(160)))
                    },
                    label = "screen-transition"
                ) { film ->
                    if (film != null) {
                        DetailScreen(film, foreground, onBack = { selected = null })
                    } else {
                        when (tab) {
                            "Watchlist" -> WatchlistScreen(foreground, onFilm = { selected = it })
                            "Settings" -> SettingsScreen(
                                foreground, darkMode, { darkMode = it },
                                autoplay, { autoplay = it }, haptics, { haptics = it }
                            )
                            else -> HomeScreen(
                                foreground, category, { category = it }, query, { query = it },
                                onFilm = { selected = it }
                            )
                        }
                    }
                }
                if (selected == null) BottomNavigation(tab, foreground) { tab = it }
            }
        }
    }
}

@Composable
private fun HomeScreen(
    foreground: Color,
    category: String,
    onCategory: (String) -> Unit,
    query: String,
    onQuery: (String) -> Unit,
    onFilm: (Film) -> Unit
) {
    val categories = listOf("For You", "Movies", "Series", "Anime", "Universes")
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 18.dp)
    ) {
        item {
            Row(
                Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 22.dp, bottom = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text("SMflix", color = Rose, fontSize = 27.sp, fontWeight = FontWeight.Black)
                    Text("YOUR CINEMATIC UNIVERSE", color = Muted, fontSize = 8.sp, letterSpacing = 2.sp)
                }
                Box(Modifier.size(38.dp).clip(CircleShape).background(Panel), contentAlignment = Alignment.Center) {
                    Text("S", color = Rose, fontWeight = FontWeight.Bold)
                }
            }
        }
        item {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 18.dp).clip(RoundedCornerShape(18.dp))
                    .background(Panel).padding(horizontal = 14.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Default.Search, null, tint = Muted)
                Spacer(Modifier.width(10.dp))
                BasicTextField(
                    value = query, onValueChange = onQuery, singleLine = true,
                    modifier = Modifier.weight(1f), textStyle = androidx.compose.ui.text.TextStyle(color = foreground, fontSize = 14.sp),
                    decorationBox = { inner ->
                        if (query.isEmpty()) Text("Search movies, series, anime…", color = Muted, fontSize = 14.sp)
                        inner()
                    }
                )
            }
        }
        item {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 18.dp), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                categories.forEach { item ->
                    val active = item == category
                    Box(
                        Modifier.clip(RoundedCornerShape(30.dp))
                            .background(if (active) Rose else Panel)
                            .clickable { onCategory(item) }.padding(horizontal = 16.dp, vertical = 9.dp)
                    ) { Text(item, color = if (active) Ink else foreground, fontSize = 12.sp, fontWeight = FontWeight.SemiBold) }
                }
            }
        }
        item { HeroBanner(onPlay = { onFilm(sampleFilms[0]) }) }
        item { SectionHeader(if (query.isBlank()) "Continue Watching" else "Search Results", "VIEW ALL", foreground) }
        val filtered = if (query.isBlank()) sampleFilms else sampleFilms.filter { it.title.contains(query, true) || it.type.contains(query, true) }
        if (filtered.isEmpty()) {
            item { Text("No titles found. Try another search.", color = Muted, modifier = Modifier.padding(20.dp)) }
        } else {
            item { FilmRow(filtered, foreground, onFilm) }
        }
        item { SectionHeader("Trending Now", "EXPLORE", foreground) }
        item { FilmRow(sampleFilms.reversed(), foreground, onFilm) }
        item { SectionHeader("New & Popular Anime", "SEE ALL", foreground) }
        item { FilmRow(sampleFilms.filter { it.type.contains("ANIME") } + sampleFilms.take(2), foreground, onFilm) }
        if (category == "Universes") {
            item { SectionHeader("Explore Universes", "COLLECTIONS", foreground) }
            item { UniverseRow(foreground) }
        }
    }
}

@Composable
private fun HeroBanner(onPlay: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().padding(horizontal = 18.dp).height(232.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(Brush.linearGradient(listOf(Color(0xFF452039), Color(0xFF171725), Color(0xFF101014))))
    ) {
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xDD050507)))))
        Column(Modifier.align(Alignment.BottomStart).padding(20.dp)) {
            Text("SMFLIX ORIGINAL", color = Rose, fontSize = 9.sp, letterSpacing = 2.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(5.dp))
            Text("THE LAST HORIZON", color = Color.White, fontSize = 23.sp, fontWeight = FontWeight.ExtraBold)
            Text("A journey beyond everything.", color = Color.White.copy(alpha = .72f), fontSize = 11.sp)
            Spacer(Modifier.height(12.dp))
            Row(
                Modifier.clip(RoundedCornerShape(30.dp)).background(Rose).clickable { onPlay() }.padding(horizontal = 17.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Default.PlayArrow, null, tint = Ink, modifier = Modifier.size(17.dp))
                Text("  Explore title", color = Ink, fontWeight = FontWeight.Bold, fontSize = 11.sp)
            }
        }
    }
}

@Composable
private fun SectionHeader(title: String, action: String, foreground: Color) {
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 23.dp, bottom = 12.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(title, color = foreground, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        Text(action, color = Rose, fontSize = 9.sp, letterSpacing = 1.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun FilmRow(films: List<Film>, foreground: Color, onFilm: (Film) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 18.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        films.forEach { film ->
            Column(Modifier.width(126.dp).clickable { onFilm(film) }) {
                Box(Modifier.fillMaxWidth().height(158.dp).clip(RoundedCornerShape(15.dp)).background(Brush.linearGradient(listOf(film.tint, Panel)))) {
                    Text("SM", color = Color.White.copy(alpha = .16f), fontSize = 42.sp, fontWeight = FontWeight.Black, modifier = Modifier.align(Alignment.Center))
                    Box(Modifier.align(Alignment.BottomStart).padding(9.dp).clip(RoundedCornerShape(5.dp)).background(Color.Black.copy(alpha = .55f)).padding(horizontal = 6.dp, vertical = 4.dp)) {
                        Text(film.year, color = Color.White, fontSize = 9.sp)
                    }
                }
                Spacer(Modifier.height(7.dp))
                Text(film.title, color = foreground, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                Text(film.type, color = Muted, fontSize = 8.sp, maxLines = 1)
            }
        }
    }
}

@Composable
private fun UniverseRow(foreground: Color) {
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 18.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        listOf("MARVEL", "DC", "STAR WARS", "HARRY POTTER", "MONSTERVERSE", "NARUTO", "ONE PIECE").forEachIndexed { index, name ->
            Box(Modifier.width(145.dp).height(76.dp).clip(RoundedCornerShape(14.dp)).background(listOf(Burgundy, Color(0xFF273A59), Color(0xFF51402B))[index % 3]), contentAlignment = Alignment.Center) {
                Text(name, color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun WatchlistScreen(foreground: Color, onFilm: (Film) -> Unit) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 24.dp)) {
        item {
            Text("Your Watchlist", color = foreground, fontSize = 25.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 20.dp, top = 28.dp, bottom = 6.dp))
            Text("Everything you saved, in one place.", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(start = 20.dp, bottom = 20.dp))
        }
        items(sampleFilms) { film ->
            Row(Modifier.fillMaxWidth().clickable { onFilm(film) }.padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(width = 68.dp, height = 86.dp).clip(RoundedCornerShape(12.dp)).background(film.tint), contentAlignment = Alignment.Center) {
                    Text("SM", color = Color.White.copy(alpha = .35f), fontWeight = FontWeight.Black)
                }
                Column(Modifier.weight(1f).padding(start = 14.dp)) {
                    Text(film.title, color = foreground, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Text(film.type + "  •  " + film.year, color = Muted, fontSize = 10.sp)
                }
                Icon(Icons.Default.Bookmark, null, tint = Rose)
            }
        }
    }
}

@Composable
private fun SettingsScreen(
    foreground: Color, dark: Boolean, onDark: (Boolean) -> Unit,
    autoplay: Boolean, onAutoplay: (Boolean) -> Unit,
    haptics: Boolean, onHaptics: (Boolean) -> Unit
) {
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 26.dp)) {
        Text("Settings", color = foreground, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Text("Personalise your SMflix experience.", color = Muted, fontSize = 12.sp)
        Spacer(Modifier.height(24.dp))
        SettingToggle("OLED dark appearance", "Deep black interface", dark, onDark, foreground)
        SettingToggle("Hero autoplay", "Automatically advance featured titles", autoplay, onAutoplay, foreground)
        SettingToggle("Haptic feedback", "Touch feedback for supported actions", haptics, onHaptics, foreground)
        Spacer(Modifier.height(18.dp))
        Text("PLAYBACK & DISPLAY", color = Rose, fontSize = 10.sp, letterSpacing = 1.5.sp, fontWeight = FontWeight.Bold)
        SettingInfo("Refresh rate", "Auto • Uses the display's supported refresh rate", foreground)
        SettingInfo("App version", "1.0.0 • Native Android foundation", foreground)
    }
}

@Composable
private fun SettingToggle(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit, foreground: Color) {
    Row(Modifier.fillMaxWidth().padding(vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = foreground, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            Text(subtitle, color = Muted, fontSize = 10.sp)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun SettingInfo(title: String, value: String, foreground: Color) {
    Column(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
        Text(title, color = foreground, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        Text(value, color = Muted, fontSize = 10.sp)
    }
}

@Composable
private fun DetailScreen(film: Film, foreground: Color, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Text("‹   BACK", color = Rose, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.clickable { onBack() }.padding(20.dp))
        Box(Modifier.fillMaxWidth().height(330.dp).padding(horizontal = 18.dp).clip(RoundedCornerShape(24.dp)).background(Brush.linearGradient(listOf(film.tint, Panel))), contentAlignment = Alignment.Center) {
            Text("SM", color = Color.White.copy(alpha = .18f), fontSize = 90.sp, fontWeight = FontWeight.Black)
        }
        Text(film.title, color = foreground, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.padding(start = 20.dp, top = 18.dp))
        Text(film.type + "  •  " + film.year, color = Rose, fontSize = 10.sp, modifier = Modifier.padding(start = 20.dp, top = 5.dp))
        Text("Discover stories, worlds and characters. Full catalogue metadata and playback integration will be connected in the next implementation phase.", color = Muted, fontSize = 13.sp, modifier = Modifier.padding(20.dp))
        Row(Modifier.padding(horizontal = 20.dp).clip(RoundedCornerShape(30.dp)).background(Rose).clickable { }.padding(horizontal = 22.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.PlayArrow, null, tint = Ink)
            Text("  Play", color = Ink, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun BottomNavigation(selected: String, foreground: Color, onSelect: (String) -> Unit) {
    Row(
        Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 34.dp, end = 34.dp, top = 8.dp, bottom = 10.dp)
            .clip(RoundedCornerShape(28.dp)).background(Color(0xFF17161B)).padding(horizontal = 12.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.SpaceAround, verticalAlignment = Alignment.CenterVertically
    ) {
        listOf("Home", "Watchlist", "Settings").forEach { item ->
            val active = selected == item
            val icon = when (item) {
                "Home" -> Icons.Default.Home
                "Watchlist" -> Icons.Default.Bookmark
                else -> Icons.Default.Settings
            }
            Column(
                Modifier.clip(RoundedCornerShape(18.dp)).clickable { onSelect(item) }
                    .background(if (active) Burgundy.copy(alpha = .55f) else Color.Transparent)
                    .padding(horizontal = 17.dp, vertical = 7.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(icon, contentDescription = item, tint = if (active) Rose else Muted, modifier = Modifier.size(18.dp))
                Text(item, color = if (active) Color.White else Muted, fontSize = 9.sp, fontWeight = if (active) FontWeight.Bold else FontWeight.Normal)
            }
        }
    }
}
