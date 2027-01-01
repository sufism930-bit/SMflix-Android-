package com.smflix.android.presentation.detail

import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smflix.android.*
import com.smflix.android.data.datasource.FilmDetailDataSource
import com.smflix.android.data.model.FilmDetailData
import com.smflix.android.presentation.home.SectionHeader

@Composable
internal fun DetailScreen(film: Film, fg: Color, isSaved: Boolean, isWatched: Boolean, back: () -> Unit, markWatched: () -> Unit, save: () -> Unit, play: () -> Unit, openRelated: (Film) -> Unit) {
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

