package com.smflix.android

import androidx.compose.ui.graphics.Color

/**
 * Shared presentation model for catalogue and playback cards.
 * Kept in the existing package to preserve all current call sites.
 */
data class Film(
    val title: String,
    val type: String,
    val year: String,
    val tint: Color,
    val description: String,
    val contentRating: String = "NR",
    val language: String = "",
    val source: String = "",
    val externalId: String = "",
    val posterUrl: String = ""
)

/** Existing application palette tokens shared by Compose screens. */
val Ink = Color(0xFF050507)
val Panel = Color(0xFF151419)
val Muted = Color(0xFF9B969F)
val Rose = Color(0xFFF2A7B8)
val Burgundy = Color(0xFF7C1D34)
