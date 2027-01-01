package com.smflix.android.presentation.home

import com.smflix.android.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun HeroBanner(items: List<Film>, index: Int, setIndex: (Int) -> Unit, onPlay: () -> Unit) {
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
