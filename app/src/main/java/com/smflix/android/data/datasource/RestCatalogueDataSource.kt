package com.smflix.android.data.datasource

import android.content.Context
import androidx.compose.ui.graphics.Color
import com.smflix.android.ExtensionRestRuntime
import com.smflix.android.Film
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Loads enabled profile-scoped declarative REST catalogues into the legacy Film model. */
object RestCatalogueDataSource {
    suspend fun search(context: Context, query: String): List<Film> = withContext(Dispatchers.IO) {
        if (query.trim().length < 2) return@withContext emptyList()
        val profile = context.getSharedPreferences("smflix_settings", Context.MODE_PRIVATE)
            .getString("active_profile", "Main Profile") ?: "Main Profile"
        ExtensionRestRuntime.configs(context, profile).filter { it.enabled }.flatMap { config ->
            runCatching {
                ExtensionRestRuntime.getCatalog(context, config, query, profile).map { item ->
                    Film(
                        item.title,
                        item.type?.uppercase()?.let {
                            if (it.contains("MOVIE")) "MOVIE • REST"
                            else if (it.contains("ANIME")) "ANIME • REST"
                            else "SERIES • REST"
                        } ?: "MOVIE • REST",
                        item.year?.toString() ?: "—",
                        Color(0xFF354A5C),
                        "",
                        item.rating?.toString() ?: "NR",
                        source = config.name,
                        externalId = item.id,
                        posterUrl = item.poster.orEmpty(),
                    )
                }
            }.getOrDefault(emptyList())
        }.distinctBy { it.title.lowercase().replace(Regex("[^a-z0-9]"), "") }.take(48)
    }
}
