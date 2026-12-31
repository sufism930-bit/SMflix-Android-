package com.smflix.android.data.repository

import android.content.Context
import com.smflix.android.Film
import com.smflix.android.domain.model.CatalogTitle
import com.smflix.android.domain.model.MediaType
import com.smflix.android.domain.repository.CatalogRepository
import com.smflix.android.loadHomeCatalogue
import com.smflix.android.searchMultiSource
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * Bridges the existing provider pipeline into the domain catalogue contract.
 *
 * The provider implementations and SharedPreferences cache remain the source
 * of truth during this migration; this adapter introduces no data reset,
 * schema change, or duplicate persistence format.
 */
class CatalogRepositoryImpl(context: Context) : CatalogRepository {
    private val appContext = context.applicationContext
    private val catalogues = MutableStateFlow<Map<MediaType, List<CatalogTitle>>>(emptyMap())

    override fun observeTitles(mediaType: MediaType): Flow<List<CatalogTitle>> =
        catalogues.map { it[mediaType].orEmpty() }.distinctUntilChanged()

    override suspend fun refresh(mediaType: MediaType): Result<Int> = runCatching {
        val category = when (mediaType) {
            MediaType.ANIME -> "Anime"
            MediaType.MOVIE -> "Movies"
            MediaType.SERIES -> "Series"
        }
        val titles = loadHomeCatalogue(appContext, category)
            .filter { it.matches(mediaType) }
            .map(Film::toCatalogTitle)
        catalogues.value = catalogues.value + (mediaType to titles)
        titles.size
    }

    override suspend fun search(
        query: String,
        mediaType: MediaType?,
    ): Result<List<CatalogTitle>> = runCatching {
        if (query.isBlank()) return@runCatching emptyList()
        searchMultiSource(appContext, query)
            .filter { mediaType == null || it.matches(mediaType) }
            .map(Film::toCatalogTitle)
    }
}

internal fun Film.toCatalogTitle(): CatalogTitle {
    val mediaType = when {
        type.startsWith("ANIME", ignoreCase = true) -> MediaType.ANIME
        type.startsWith("SERIES", ignoreCase = true) -> MediaType.SERIES
        else -> MediaType.MOVIE
    }
    val provider = source.ifBlank { "local" }
    val external = externalId.takeIf { it.isNotBlank() }
    val stableId = external?.let { "${provider.lowercase()}:$it" }
        ?: "${provider.lowercase()}:${title.trim().lowercase()}"
    return CatalogTitle(
        id = stableId,
        title = title,
        mediaType = mediaType,
        year = year.toIntOrNull(),
        overview = description,
        posterUrl = posterUrl.takeIf { it.isNotBlank() },
        originalLanguage = language.takeIf { it.isNotBlank() },
        providerId = source.takeIf { it.isNotBlank() },
        typeLabel = type,
        contentRating = contentRating,
        externalId = external,
    )
}

/** Compatibility mapper used only while existing Compose screens still render Film. */
internal fun CatalogTitle.toFilm(): Film = Film(
    title = title,
    type = typeLabel ?: mediaType.name,
    year = year?.toString() ?: "—",
    tint = androidx.compose.ui.graphics.Color(0xFF394052),
    description = overview,
    contentRating = contentRating ?: "NR",
    language = originalLanguage.orEmpty(),
    source = providerId.orEmpty(),
    externalId = externalId.orEmpty(),
    posterUrl = posterUrl.orEmpty(),
)

private fun Film.matches(mediaType: MediaType): Boolean = when (mediaType) {
    MediaType.MOVIE -> type.startsWith("MOVIE", ignoreCase = true)
    MediaType.SERIES -> type.startsWith("SERIES", ignoreCase = true)
    MediaType.ANIME -> type.startsWith("ANIME", ignoreCase = true)
}
