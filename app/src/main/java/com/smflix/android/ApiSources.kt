package com.smflix.android

import com.smflix.android.data.datasource.FilmPosterDataSource
import com.smflix.android.data.datasource.ExploreCollectionDataSource

import com.smflix.android.data.datasource.RestCatalogueDataSource

import com.smflix.android.data.datasource.HomeCatalogueDataSource
import com.smflix.android.data.datasource.MultiSourceSearchDataSource

import com.smflix.android.core.storage.CatalogCacheEntry
import com.smflix.android.core.storage.CatalogCacheStore

import android.content.Context
import androidx.compose.ui.graphics.Color


fun readCachedHomeCatalogue(context: Context, category: String): List<Film> =
    CatalogCacheStore.read(context, category).map { entry ->
        Film(
            entry.title,
            entry.type,
            entry.year,
            Color(0xFF394052),
            entry.description,
            entry.rating,
            entry.language,
            entry.source,
            entry.externalId,
            entry.posterUrl,
        )
    }

private fun saveHomeCatalogue(context: Context, category: String, films: List<Film>) {
    CatalogCacheStore.write(
        context,
        category,
        films.map { film ->
            CatalogCacheEntry(
                title = film.title,
                type = film.type,
                year = film.year,
                description = film.description,
                rating = film.contentRating,
                language = film.language,
                source = film.source,
                externalId = film.externalId,
                posterUrl = film.posterUrl,
            )
        },
    )
}

suspend fun loadHomeCatalogue(context: Context, category: String): List<Film> {
    val unique = HomeCatalogueDataSource.load(context, category)
    if (unique.isNotEmpty()) saveHomeCatalogue(context, category, unique)
    return unique
}
suspend fun searchRestCatalogue(context: Context, query: String): List<Film> =
    RestCatalogueDataSource.search(context, query)

suspend fun resolveFilmPoster(context: Context, film: Film): String? =
    FilmPosterDataSource.resolve(context, film)


suspend fun loadExploreCollection(context: Context, name: String, category: String): List<Film> =
    ExploreCollectionDataSource.load(context, name, category)

internal suspend fun searchMultiSource(context: Context, rawQuery: String): List<Film> =
    MultiSourceSearchDataSource.search(context, rawQuery)
