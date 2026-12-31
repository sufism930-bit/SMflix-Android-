package com.smflix.android.data.model

import com.smflix.android.Film

/**
 * UI-ready metadata returned by the film detail data source.
 *
 * Defaults preserve the existing empty-state behavior while the detail
 * screen loads or when a provider has no supplementary metadata.
 */
data class DetailPerson(val name: String, val role: String)

data class DetailEpisode(
    val title: String,
    val season: Int,
    val episode: Int,
    val airDate: String,
    val overview: String,
)

data class DetailTrailer(
    val name: String,
    val site: String,
    val key: String,
    val type: String,
)

data class FilmDetailData(
    val cast: List<DetailPerson> = emptyList(),
    val crew: List<DetailPerson> = emptyList(),
    val recommendations: List<Film> = emptyList(),
    val episodes: List<DetailEpisode> = emptyList(),
    val trailers: List<DetailTrailer> = emptyList(),
)
