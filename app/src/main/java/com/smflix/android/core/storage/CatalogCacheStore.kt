package com.smflix.android.core.storage

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Persists the home catalogue cache using the legacy SharedPreferences contract.
 *
 * The preference file, category key prefix, JSON fields and seven-day expiry
 * are intentionally unchanged so existing installs keep their cached data.
 */
data class CatalogCacheEntry(
    val title: String,
    val type: String,
    val year: String,
    val description: String,
    val rating: String,
    val language: String,
    val source: String,
    val externalId: String,
    val posterUrl: String,
)

object CatalogCacheStore {
    private const val PREFERENCES_NAME = "smflix_home_catalogue_cache"
    private const val KEY_PREFIX = "catalogue_"
    private const val CACHE_TTL_MILLIS = 7L * 24L * 60L * 60L * 1000L

    fun read(
        context: Context,
        category: String,
        nowMillis: Long = System.currentTimeMillis(),
    ): List<CatalogCacheEntry> {
        return try {
            val raw = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
                .getString(KEY_PREFIX + category, null) ?: return emptyList()
            val root = JSONObject(raw)
            val savedAt = root.optLong("savedAt", 0L)
            if (!isFresh(savedAt, nowMillis)) return emptyList()
            val items = root.optJSONArray("items") ?: return emptyList()
            buildList {
                for (index in 0 until items.length()) {
                    val item = items.optJSONObject(index) ?: continue
                    val title = item.optString("title")
                    if (title.isBlank()) continue
                    add(
                        CatalogCacheEntry(
                            title = title,
                            type = item.optString("type"),
                            year = item.optString("year", "—"),
                            description = item.optString("description"),
                            rating = item.optString("rating", "NR"),
                            language = item.optString("language"),
                            source = item.optString("source"),
                            externalId = item.optString("externalId"),
                            posterUrl = item.optString("posterUrl"),
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun write(
        context: Context,
        category: String,
        entries: List<CatalogCacheEntry>,
        savedAtMillis: Long = System.currentTimeMillis(),
    ) {
        if (entries.isEmpty()) return
        try {
            val items = JSONArray()
            entries.forEach { entry ->
                items.put(
                    JSONObject()
                        .put("title", entry.title)
                        .put("type", entry.type)
                        .put("year", entry.year)
                        .put("description", entry.description)
                        .put("rating", entry.rating)
                        .put("language", entry.language)
                        .put("source", entry.source)
                        .put("externalId", entry.externalId)
                        .put("posterUrl", entry.posterUrl)
                )
            }
            val root = JSONObject()
                .put("savedAt", savedAtMillis)
                .put("items", items)
            context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE).edit()
                .putString(KEY_PREFIX + category, root.toString())
                .apply()
        } catch (_: Exception) {
            // Cache writes are best-effort, matching the legacy implementation.
        }
    }

    internal fun isFresh(savedAtMillis: Long, nowMillis: Long): Boolean =
        savedAtMillis > 0L && nowMillis - savedAtMillis <= CACHE_TTL_MILLIS
}
