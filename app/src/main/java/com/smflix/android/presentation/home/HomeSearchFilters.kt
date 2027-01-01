package com.smflix.android.presentation.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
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
import com.smflix.android.Ink
import com.smflix.android.Muted
import com.smflix.android.Panel
import com.smflix.android.Rose

@Composable
internal fun HomeSearchFilters(
    searchType: String,
    setSearchType: (String) -> Unit,
    searchYear: String,
    setSearchYear: (String) -> Unit,
    searchLanguage: String,
    setSearchLanguage: (String) -> Unit,
    fg: Color
) {
    Column(Modifier.fillMaxWidth().padding(top = 12.dp)) {
        Text(
            "TYPE",
            color = Muted,
            fontSize = 9.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.4.sp,
            modifier = Modifier.padding(start = 20.dp, bottom = 8.dp)
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = 18.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(listOf("All", "Movies", "Series", "Anime"), key = { it }) { type ->
                Box(
                    Modifier.clip(CircleShape)
                        .background(if (searchType == type) Rose else Panel)
                        .clickable { setSearchType(type) }
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    Text(
                        type,
                        color = if (searchType == type) Ink else fg,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
        Text(
            "YEAR",
            color = Muted,
            fontSize = 9.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.4.sp,
            modifier = Modifier.padding(start = 20.dp, top = 12.dp, bottom = 8.dp)
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = 18.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(listOf("All years") + (2026 downTo 1980).map { it.toString() }, key = { it }) { year ->
                Box(
                    Modifier.clip(CircleShape)
                        .background(if (searchYear == year) Rose else Panel)
                        .clickable { setSearchYear(year) }
                        .padding(horizontal = 13.dp, vertical = 8.dp)
                ) {
                    Text(
                        year,
                        color = if (searchYear == year) Ink else fg,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
        Text(
            "LANGUAGE",
            color = Muted,
            fontSize = 9.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.4.sp,
            modifier = Modifier.padding(start = 20.dp, top = 12.dp, bottom = 8.dp)
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = 18.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(listOf("All languages", "English", "Japanese", "Korean", "Other"), key = { it }) { language ->
                Box(
                    Modifier.clip(CircleShape)
                        .background(if (searchLanguage == language) Rose else Panel)
                        .clickable { setSearchLanguage(language) }
                        .padding(horizontal = 13.dp, vertical = 8.dp)
                ) {
                    Text(
                        language,
                        color = if (searchLanguage == language) Ink else fg,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}
