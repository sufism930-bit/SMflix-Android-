package com.smflix.android.presentation.home

import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.CollectionsBookmark
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smflix.android.*

internal val universes = listOf("Marvel / MCU", "DC Universe", "Star Wars", "Harry Potter", "MonsterVerse", "Dragon Ball", "Naruto", "One Piece", "Demon Slayer")

@Composable
internal fun ExplorePosterStrip(names: List<String>, catalogue: List<Film>, fg: Color, open: (String) -> Unit) {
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
internal fun ExploreUniverseTile(name: String, catalogue: List<Film>, fg: Color, click: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 5.dp)
            .clip(RoundedCornerShape(15.dp)).background(Panel).clickable { click() }
    ) {
        UniverseCinematicBackdrop(name, Modifier.matchParentSize())
        Row(Modifier.fillMaxWidth().padding(9.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(58.dp, 68.dp).clip(RoundedCornerShape(9.dp))
                    .background(Brush.linearGradient(listOf(Burgundy.copy(alpha = .82f), Panel, Ink))),
                contentAlignment = Alignment.Center
            ) {
                val mark = when (name) {
                    "Marvel / MCU" -> "M"
                    "DC Universe" -> "DC"
                    "Star Wars" -> "SW"
                    "Harry Potter" -> "HP"
                    "MonsterVerse" -> "MV"
                    "Dragon Ball" -> "DB"
                    "Naruto" -> "N"
                    "One Piece" -> "OP"
                    else -> "DS"
                }
                Text(mark, color = Color.White.copy(alpha = .94f), fontSize = if (mark.length > 1) 17.sp else 25.sp,
                    fontWeight = FontWeight.Black, letterSpacing = if (mark == "SW") (-1).sp else 0.sp)
            }
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text(name, color = fg, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                Text("Films • Series • Related titles", color = Muted, fontSize = 10.sp)
            }
            Icon(Icons.Default.ChevronRight, null, tint = Muted)
        }
    }
}

@Composable
private fun UniverseCinematicBackdrop(name: String, modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "universe-full-panel-cinema")
    val phase by transition.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = androidx.compose.animation.core.infiniteRepeatable(
            animation = tween(5600, easing = androidx.compose.animation.core.LinearEasing)
        ), label = "full-panel-phase"
    )
    val accent = when (name) {
        "Marvel / MCU" -> Color(0xFFB51F32)
        "DC Universe" -> Color(0xFF2455A4)
        "Star Wars" -> Color(0xFF557DAD)
        "Harry Potter" -> Color(0xFFB28A43)
        "MonsterVerse" -> Color(0xFF60784A)
        "Dragon Ball" -> Color(0xFFB85B1C)
        "Naruto" -> Color(0xFFB85A2D)
        "One Piece" -> Color(0xFF267C83)
        else -> Color(0xFF9D382F)
    }
    val warm = when (name) {
        "Star Wars" -> Color(0xFFE2D5B2)
        "Harry Potter" -> Color(0xFFE8C77D)
        "MonsterVerse" -> Color(0xFFB6C49A)
        "One Piece" -> Color(0xFF79C8C8)
        else -> Color(0xFFFFB18A)
    }
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val center = androidx.compose.ui.geometry.Offset(w * .58f, h * .5f)
        val drift = phase * w * 1.35f
        val atmosphere = Brush.linearGradient(
            listOf(Color(0xFF08090D), accent.copy(alpha = .22f), Color(0xFF09090D)),
            start = androidx.compose.ui.geometry.Offset(w * (phase - .35f), 0f),
            end = androidx.compose.ui.geometry.Offset(w * (phase + .75f), h)
        )
        drawRect(atmosphere)
        drawCircle(
            brush = Brush.radialGradient(listOf(accent.copy(alpha = .30f), accent.copy(alpha = .08f), Color.Transparent),
                center = androidx.compose.ui.geometry.Offset(w * (.68f - phase * .12f), h * .45f), radius = w * .62f),
            radius = w * .62f,
            center = androidx.compose.ui.geometry.Offset(w * (.68f - phase * .12f), h * .45f)
        )

        // A restrained moving key-light gives every panel cinematic depth.
        val lightX = ((phase * 1.45f) % 1.55f - .25f) * w
        drawLine(Color.White.copy(alpha = .045f),
            androidx.compose.ui.geometry.Offset(lightX, -h * .25f),
            androidx.compose.ui.geometry.Offset(lightX + w * .34f, h * 1.25f),
            strokeWidth = w * .16f)
        drawLine(warm.copy(alpha = .10f),
            androidx.compose.ui.geometry.Offset(lightX + w * .08f, -h * .2f),
            androidx.compose.ui.geometry.Offset(lightX + w * .42f, h * 1.2f),
            strokeWidth = w * .035f)

        when (name) {
            "Marvel / MCU" -> {
                // Original cinematic comic-page montage: layered panels, hard cuts and a metallic red light sweep.
                for (i in 0..4) {
                    val x = ((i * .29f + phase * 1.25f) % 1.65f - .35f) * w
                    val top = h * (if (i % 2 == 0) .08f else .22f)
                    val panelW = w * (if (i % 2 == 0) .22f else .16f)
                    drawRect(Color(0xFF08090D).copy(alpha = .42f),
                        androidx.compose.ui.geometry.Offset(x, top), androidx.compose.ui.geometry.Size(panelW, h * .68f))
                    drawRect(accent.copy(alpha = .25f),
                        androidx.compose.ui.geometry.Offset(x + panelW * .12f, top + h * .06f),
                        androidx.compose.ui.geometry.Size(panelW * .76f, h * .54f))
                    drawLine(Color.White.copy(alpha = .22f),
                        androidx.compose.ui.geometry.Offset(x, top + h * .02f),
                        androidx.compose.ui.geometry.Offset(x + panelW, top + h * .02f), w * .004f)
                }
                val sweep = ((phase * 1.8f) % 1.4f - .2f) * w
                drawLine(Color.White.copy(alpha = .34f),
                    androidx.compose.ui.geometry.Offset(sweep, 0f),
                    androidx.compose.ui.geometry.Offset(sweep + w * .48f, h), w * .025f)
                drawLine(accent.copy(alpha = .32f),
                    androidx.compose.ui.geometry.Offset(sweep - w * .08f, 0f),
                    androidx.compose.ui.geometry.Offset(sweep + w * .40f, h), w * .10f)
            }
            "DC Universe" -> {
                val bolt = androidx.compose.ui.graphics.Path().apply {
                    moveTo(w * .72f, -h * .1f); lineTo(w * .57f, h * .38f)
                    lineTo(w * .67f, h * .35f); lineTo(w * .43f, h * 1.08f)
                }
                drawPath(bolt, Color(0xFFBFD8FF).copy(alpha = .62f * (1f - phase * .35f)),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(w * .018f))
                drawPath(bolt, Color(0xFF6FA8FF).copy(alpha = .30f),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(w * .07f))
                drawRect(Brush.horizontalGradient(listOf(Color.Transparent, Color(0xFF1E3D70).copy(alpha = .28f), Color.Transparent)))
            }
            "Star Wars" -> {
                for (i in 0..23) {
                    val x = ((i * 47 % 101) / 100f) * w
                    val y = ((i * 29 % 89) / 100f) * h
                    val speed = .4f + (i % 4) * .22f
                    val travel = (x + phase * w * speed * 2.2f) % (w * 1.2f)
                    drawCircle(Color.White.copy(alpha = .35f + (i % 3) * .12f), w * .0028f,
                        androidx.compose.ui.geometry.Offset(travel, y))
                    if (i % 4 == 0) drawLine(Color.White.copy(alpha = .18f),
                        androidx.compose.ui.geometry.Offset(travel, y),
                        androidx.compose.ui.geometry.Offset(travel - w * (.04f + phase * .04f), y), w * .003f)
                }
                drawLine(Color(0xFFE7E4D8).copy(alpha = .5f),
                    androidx.compose.ui.geometry.Offset(w * .38f, h * .18f),
                    androidx.compose.ui.geometry.Offset(w * .92f, h * .82f), w * .012f)
            }
            "Harry Potter" -> {
                drawCircle(warm.copy(alpha = .14f), w * .24f, center)
                for (i in 0..17) {
                    val angle = i * .91f + phase * 6.283f
                    val radius = w * (.10f + (i % 5) * .055f)
                    val x = w * .68f + kotlin.math.cos(angle) * radius
                    val y = h * .52f + kotlin.math.sin(angle) * radius * .55f
                    val pulse = .45f + .45f * kotlin.math.sin(phase * 6.283f + i)
                    drawCircle(warm.copy(alpha = .22f + pulse * .42f), w * (.0025f + (i % 3) * .0012f),
                        androidx.compose.ui.geometry.Offset(x, y))
                }
                drawArc(warm.copy(alpha = .34f), 205f + phase * 70f, 125f, false,
                    androidx.compose.ui.geometry.Offset(w * .48f, h * .12f),
                    androidx.compose.ui.geometry.Size(w * .46f, h * .76f),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(w * .006f))
            }
            "MonsterVerse" -> {
                // Fog layers and a distant colossal ridge, kept abstract rather than cartoon-like.
                for (i in 0..3) {
                    val y = h * (.52f + i * .12f)
                    drawLine(Color(0xFFB8C5A0).copy(alpha = .09f - i * .012f),
                        androidx.compose.ui.geometry.Offset(-w * .1f, y + kotlin.math.sin(phase * 6.283f + i) * h * .035f),
                        androidx.compose.ui.geometry.Offset(w * 1.1f, y - h * .025f), h * (.10f - i * .012f))
                }
                val ridge = androidx.compose.ui.graphics.Path().apply {
                    moveTo(0f, h * .83f); lineTo(w * .16f, h * .59f); lineTo(w * .25f, h * .68f)
                    lineTo(w * .39f, h * .43f); lineTo(w * .52f, h * .65f); lineTo(w * .69f, h * .38f)
                    lineTo(w * .82f, h * .61f); lineTo(w, h * .48f); lineTo(w, h); lineTo(0f, h); close()
                }
                drawPath(ridge, Color(0xFF080B0A).copy(alpha = .72f))
                drawCircle(warm.copy(alpha = .12f), w * .13f,
                    androidx.compose.ui.geometry.Offset(w * (.78f - phase * .06f), h * .35f))
            }
            "Dragon Ball" -> {
                val energyX = w * (.62f + kotlin.math.sin(phase * 6.283f) * .045f)
                val energyY = h * .5f
                for (i in 0..3) {
                    drawCircle(warm.copy(alpha = .22f - i * .035f), w * (.12f + i * .075f),
                        androidx.compose.ui.geometry.Offset(energyX, energyY),
                        style = androidx.compose.ui.graphics.drawscope.Stroke(w * (.006f + i * .002f)))
                }
                for (i in 0..9) {
                    val angle = phase * 6.283f + i * .628f
                    val x = energyX + kotlin.math.cos(angle) * w * (.18f + (i % 3) * .035f)
                    val y = energyY + kotlin.math.sin(angle) * h * (.24f + (i % 2) * .04f)
                    drawLine(warm.copy(alpha = .48f), androidx.compose.ui.geometry.Offset(x, y),
                        androidx.compose.ui.geometry.Offset(x - w * .035f, y - h * .05f), w * .006f)
                }
            }
            "Naruto" -> {
                for (i in 0..4) {
                    val x = w * (.35f + i * .16f) - phase * w * .18f
                    drawArc(accent.copy(alpha = .28f - i * .025f), 190f + phase * 95f + i * 16f,
                        145f, false, androidx.compose.ui.geometry.Offset(x - w * .22f, h * .10f),
                        androidx.compose.ui.geometry.Size(w * .48f, h * .82f),
                        style = androidx.compose.ui.graphics.drawscope.Stroke(w * (.018f + i * .004f)))
                }
                for (i in 0..12) {
                    val x = ((i * 31 % 100) / 100f) * w
                    val y = h * (.18f + ((i * 17 % 70) / 100f))
                    val driftY = (y - phase * h * (.18f + (i % 3) * .08f) + h) % h
                    drawCircle(warm.copy(alpha = .35f), w * .0035f, androidx.compose.ui.geometry.Offset(x, driftY))
                }
            }
            "One Piece" -> {
                for (i in 0..4) {
                    val y = h * (.52f + i * .095f)
                    val offset = kotlin.math.sin(phase * 6.283f + i * .8f) * h * .035f
                    drawArc(Color(0xFF8BC9C8).copy(alpha = .20f - i * .025f),
                        0f, 180f, false, androidx.compose.ui.geometry.Offset(-w * .1f, y + offset),
                        androidx.compose.ui.geometry.Size(w * 1.2f, h * .32f),
                        style = androidx.compose.ui.graphics.drawscope.Stroke(w * .009f))
                }
                drawCircle(warm.copy(alpha = .24f), h * .22f,
                    androidx.compose.ui.geometry.Offset(w * (.76f - phase * .05f), h * .30f))
            }
            else -> {
                // Demon Slayer: layered flame-like silk ribbons and ember trails.
                for (i in 0..6) {
                    val x = w * (.18f + i * .14f) + kotlin.math.sin(phase * 6.283f + i) * w * .045f
                    drawArc(if (i % 2 == 0) accent.copy(alpha = .34f) else warm.copy(alpha = .28f),
                        205f + phase * 90f + i * 13f, 120f, false,
                        androidx.compose.ui.geometry.Offset(x - w * .16f, h * .08f),
                        androidx.compose.ui.geometry.Size(w * .34f, h * .82f),
                        style = androidx.compose.ui.graphics.drawscope.Stroke(w * .014f))
                }
                for (i in 0..11) {
                    val x = ((i * 23 % 100) / 100f) * w
                    val y = (h * ((i * 19 % 90) / 100f) - phase * h * .20f + h) % h
                    drawCircle(warm.copy(alpha = .46f), w * .003f, androidx.compose.ui.geometry.Offset(x, y))
                }
            }
        }

        // Soft vignette protects text contrast while the artwork moves behind the whole card.
        drawRect(Brush.horizontalGradient(listOf(Color.Black.copy(alpha = .34f), Color.Transparent, Color.Black.copy(alpha = .22f))))
        val flash = if (phase in .48f.. .53f) (1f - kotlin.math.abs(phase - .505f) / .025f).coerceIn(0f, 1f) else 0f
        if (flash > 0f) drawRect(Color.White.copy(alpha = flash * .07f))
    }
}
