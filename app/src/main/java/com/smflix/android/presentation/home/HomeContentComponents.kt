package com.smflix.android.presentation.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bookmark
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
import com.smflix.android.*

@Composable
internal fun SectionHeader(title: String, action: String, fg: Color) {
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 23.dp, bottom = 12.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(title, color = fg, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        Text(action, color = Rose, fontSize = 9.sp, letterSpacing = 1.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
internal fun FilmRow(list: List<Film>, fg: Color, open: (Film) -> Unit, save: (Film) -> Unit, saved: List<Film>) {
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
