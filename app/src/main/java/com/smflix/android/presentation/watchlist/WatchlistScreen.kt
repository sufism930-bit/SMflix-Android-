package com.smflix.android

import com.smflix.android.presentation.home.SectionHeader

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun WatchlistScreen(fg: Color, saved: List<Film>, open: (Film) -> Unit, remove: (Film) -> Unit) {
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
internal fun EmptyState(title: String, subtitle: String, fg: Color) {
    Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(Icons.Default.Movie, null, tint = Rose, modifier = Modifier.size(38.dp))
        Text(title, color = fg, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 12.dp))
        Text(subtitle, color = Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp))
    }
}
