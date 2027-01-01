package com.smflix.android

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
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
fun BottomNavigation(selected: String, fg: Color, choose: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 34.dp, end = 34.dp, top = 7.dp, bottom = 9.dp)
        .clip(RoundedCornerShape(28.dp)).background(Color(0xE617161B)).padding(horizontal = 9.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.SpaceAround, verticalAlignment = Alignment.CenterVertically) {
        listOf("Home", "Watchlist", "Settings").forEach { item ->
            val active = selected == item
            val icon = when (item) { "Home" -> Icons.Default.Home; "Watchlist" -> Icons.Default.Bookmark; else -> Icons.Default.Settings }
            Row(Modifier.animateContentSize(tween(220)).clip(CircleShape).clickable { choose(item) }.background(if (active) Rose else Color.Transparent)
                .padding(horizontal = if (active) 18.dp else 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, item, tint = if (active) Ink else Muted, modifier = Modifier.size(18.dp))
                if (active) Text("  $item", color = Ink, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}
