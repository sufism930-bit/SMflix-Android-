package com.smflix.android.presentation.collection

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smflix.android.*

@Composable
internal fun CollectionScreen(name: String, category: String, fg: Color, back: () -> Unit, open: (Film) -> Unit) {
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

