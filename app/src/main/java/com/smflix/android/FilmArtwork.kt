package com.smflix.android

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.Text
import coil.compose.AsyncImage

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

