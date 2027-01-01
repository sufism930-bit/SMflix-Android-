package com.smflix.android.presentation.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smflix.android.Burgundy
import com.smflix.android.Ink
import com.smflix.android.Muted
import com.smflix.android.Panel
import com.smflix.android.Rose

@Composable
internal fun HomeBrandHeader(fg: Color) {
    Row(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(28.dp).clip(RoundedCornerShape(9.dp))
                        .background(Brush.linearGradient(listOf(Burgundy, Rose))),
                    contentAlignment = Alignment.Center
                ) {
                    Text("S", color = Color.White, fontWeight = FontWeight.Black)
                }
                Spacer(Modifier.width(9.dp))
                Text("SMflix", color = fg, fontSize = 27.sp, fontWeight = FontWeight.Black)
            }
            Text("YOUR CINEMATIC UNIVERSE", color = Muted, fontSize = 8.sp, letterSpacing = 2.sp)
        }
        Icon(Icons.Default.Person, "Profile", tint = Rose, modifier = Modifier.size(25.dp))
    }
}

@Composable
internal fun HomeSearchBar(
    query: String,
    setQuery: (String) -> Unit,
    onSearchSubmit: (String) -> Unit,
    fg: Color
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 18.dp).clip(RoundedCornerShape(18.dp))
            .background(Panel).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Default.Search, null, tint = Muted)
        Spacer(Modifier.width(10.dp))
        BasicTextField(
            query,
            setQuery,
            Modifier.weight(1f),
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { onSearchSubmit(query) }),
            textStyle = androidx.compose.ui.text.TextStyle(color = fg, fontSize = 14.sp),
            decorationBox = { inner ->
                if (query.isEmpty()) Text("Search movies, series, anime…", color = Muted, fontSize = 14.sp)
                inner()
            }
        )
        if (query.isNotEmpty()) {
            Icon(Icons.Default.Close, "Clear", tint = Muted, modifier = Modifier.clickable { setQuery("") })
        }
        Icon(
            Icons.Default.Search,
            "Save search",
            tint = Rose,
            modifier = Modifier.padding(start = 10.dp).clickable { onSearchSubmit(query) }
        )
    }
}

@Composable
internal fun HomeRecentSearches(
    recentSearches: List<String>,
    setQuery: (String) -> Unit,
    clearRecentSearches: () -> Unit,
    fg: Color
) {
    Column(Modifier.fillMaxWidth().padding(top = 12.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("RECENT SEARCHES", color = Muted, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.4.sp)
            Text(
                "CLEAR",
                color = Rose,
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.clickable { clearRecentSearches() }
            )
        }
        LazyRow(
            contentPadding = PaddingValues(horizontal = 18.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(top = 8.dp)
        ) {
            items(recentSearches, key = { it }) { term ->
                Row(
                    Modifier.clip(CircleShape).background(Panel).clickable { setQuery(term) }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.History, null, tint = Muted, modifier = Modifier.size(13.dp))
                    Text("  $term", color = fg, fontSize = 11.sp)
                }
            }
        }
    }
}
