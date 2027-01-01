package com.smflix.android.presentation.home

import com.smflix.android.Ink
import com.smflix.android.Muted
import com.smflix.android.Panel
import com.smflix.android.Rose
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.weight
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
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
internal fun HomeCategorySelector(
    categories: List<String>,
    selectedCategory: String,
    onCategorySelected: (String) -> Unit,
    foreground: Color
) {
    LazyRow(
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 18.dp),
        horizontalArrangement = Arrangement.spacedBy(9.dp),
        modifier = Modifier.padding(vertical = 17.dp)
    ) {
        items(categories, key = { it }) { category ->
            Box(
                Modifier.clip(CircleShape)
                    .background(if (category == selectedCategory) Rose else Panel)
                    .clickable { onCategorySelected(category) }
                    .padding(horizontal = 16.dp, vertical = 9.dp)
            ) {
                Text(
                    category,
                    color = if (category == selectedCategory) Ink else foreground,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
internal fun HomeModeSelector(
    selectedMode: String,
    onModeSelected: (String) -> Unit
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 18.dp)
            .clip(CircleShape).background(Panel).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        listOf("Discover", "Explore").forEach { mode ->
            Box(
                Modifier.weight(1f).clip(CircleShape)
                    .background(if (selectedMode == mode) Rose else Color.Transparent)
                    .clickable { onModeSelected(mode) }
                    .padding(vertical = 10.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    mode,
                    color = if (selectedMode == mode) Ink else Muted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}
