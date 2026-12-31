package com.smflix.android.domain.model

/**
 * Stable domain representation of a catalogue title.
 *
 * Provider-specific IDs and metadata stay explicit so different catalogue
 * sources can be normalized without leaking API response models into UI.
 */
data class CatalogTitle(
    val id: String,
    val title: String,
    val mediaType: MediaType,
    val year: Int? = null,
    val overview: String = "",
    val posterUrl: String? = null,
    val backdropUrl: String? = null,
    val rating: Double? = null,
    val originalLanguage: String? = null,
    val providerId: String? = null,
    /** Original presentation label, retained while legacy screens are migrated. */
    val typeLabel: String? = null,
    /** Existing parental-rating label (for example PG-13 or 16+). */
    val contentRating: String? = null,
    /** Provider-native identifier used by detail and playback lookups. */
    val externalId: String? = null,
)

enum class MediaType {
    MOVIE,
    SERIES,
    ANIME,
}
